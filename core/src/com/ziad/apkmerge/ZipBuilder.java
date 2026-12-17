package com.ziad.apkmerge;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * Zip writer that never holds an entry in memory.
 *
 * Two things java.util.zip cannot do for us: align stored entries to 4 bytes
 * (Android requires it for targetSdk 30+) and keep the headers predictable. On
 * top of that, every entry is streamed from its source in 64 KB pieces, and the
 * compressed size is patched into the header afterwards, so a 100 MB host costs
 * the same memory as a 1 MB one.
 */
final class ZipBuilder implements Closeable {

    /** proves at runtime which writer this apk actually carries */
    public static final String IMPL = "align4096-v3";

    private static final int ALIGN = 4;
    private boolean compressLibs;
    private static final int PAGE_ALIGN = 4096;
    private static final int EXTRA_ID = 0xd935; // the id zipalign uses for padding
    private static final int BUF = 1 << 16;

    private static final class Item {
        byte[] name;
        int method;
        long crc;
        long csize;
        long usize;
        long offset;
    }

    private final RandomAccessFile raf;
    private final byte[] buf = new byte[BUF];
    private int bufLen;
    private long offset;
    private boolean finished;
    private final List<Item> items = new ArrayList<>();

    ZipBuilder(File file) throws IOException {
        this.raf = new RandomAccessFile(file, "rw");
        this.raf.setLength(0);
    }

    /** last-resort: write native libraries compressed, which needs no alignment at all */
    void compressLibs(boolean on) {
        this.compressLibs = on;
    }

    private static boolean isLib(String name) {
        return name.startsWith("lib/") || name.endsWith(".so");
    }

    /** small entries (manifest, module dex, data.json, the config file) */
    void add(String name, byte[] data, boolean store) throws IOException {
        CRC32 crc = new CRC32();
        crc.update(data, 0, data.length);
        addStream(name, data.length, crc.getValue(), store, new ByteArrayInputStream(data));
    }

    /**
     * one entry, streamed. size and crc come from the source zip's central
     * directory, so nothing is read twice and nothing is buffered whole.
     */
    void addStream(String name, long size, long crc, boolean store, InputStream in) throws IOException {
        Item it = new Item();
        it.name = name.getBytes(StandardCharsets.UTF_8);
        it.usize = size;
        it.crc = crc;
        if (store && compressLibs && isLib(name)) store = false;
        it.method = store ? 0 : 8;

        int nameLen = it.name.length;
        int extraLen = 0;
        long dataStart = 0;
        if (store) {
            int align = isLib(name) ? PAGE_ALIGN : ALIGN;
            extraLen = (align - (int) ((offset + 30 + nameLen) % align)) % align;
            if (extraLen != 0 && extraLen < 4) extraLen += align;
            dataStart = offset + 30 + nameLen + extraLen;
            if (dataStart % align != 0) {
                throw new IOException("cannot align " + name + " to " + align);
            }
        }

        it.offset = offset;
        long headerPos = offset;
        w32(0x04034b50);
        w16(20);
        w16(0x0800);
        w16(it.method);
        w16(0);
        w16(0x0021);
        w32(0);
        w32(0);
        w32(0);
        w16(nameLen);
        w16(extraLen);
        write(it.name);
        if (extraLen > 0) {
            w16(EXTRA_ID);
            w16(extraLen - 4);
            for (int i = 4; i < extraLen; i++) w8(0);
        }
        if (store && offset != dataStart) {
            throw new IOException("header drift on " + name + ": at " + offset + ", wanted " + dataStart);
        }

        Counting counter = new Counting(this);
        if (store) {
            copy(in, counter);
        } else {
            Deflater d = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
            try {
                DeflaterOutputStream dos = new DeflaterOutputStream(counter, d, BUF);
                copy(in, dos);
                dos.finish();
            } finally {
                d.end();
            }
        }
        it.csize = counter.count;
        long endPos = offset;

        /* patch crc and sizes into the local header we already wrote */
        seek(headerPos + 14);
        w32((int) it.crc);
        w32((int) it.csize);
        w32((int) it.usize);
        seek(endPos);

        items.add(it);
    }

    void finish() throws IOException {
        if (finished) return;
        finished = true;
        long cdStart = offset;
        for (Item it : items) {
            w32(0x02014b50);
            w16(20);
            w16(20);
            w16(0x0800);
            w16(it.method);
            w16(0);
            w16(0x0021);
            w32((int) it.crc);
            w32((int) it.csize);
            w32((int) it.usize);
            w16(it.name.length);
            w16(0);
            w16(0);
            w16(0);
            w16(0);
            w32(0);
            w32((int) it.offset);
            write(it.name);
        }
        long cdSize = offset - cdStart;
        w32(0x06054b50);
        w16(0);
        w16(0);
        w16(items.size());
        w16(items.size());
        w32((int) cdSize);
        w32((int) cdStart);
        w16(0);
        flush();
    }

    @Override
    public void close() throws IOException {
        try {
            finish();
        } finally {
            raf.close();
        }
    }

    /* ------------------------------ the stream ------------------------------ */

    private static final class Counting extends OutputStream {
        final ZipBuilder z;
        long count;

        Counting(ZipBuilder z) {
            this.z = z;
        }

        @Override
        public void write(int b) throws IOException {
            z.w8(b);
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            z.write(b, off, len);
            count += len;
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] b = new byte[BUF];
        int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
    }

    private void w8(int v) throws IOException {
        if (bufLen == buf.length) flush();
        buf[bufLen++] = (byte) v;
        offset++;
    }

    private void w16(int v) throws IOException {
        w8(v & 0xFF);
        w8((v >>> 8) & 0xFF);
    }

    private void w32(int v) throws IOException {
        w8(v & 0xFF);
        w8((v >>> 8) & 0xFF);
        w8((v >>> 16) & 0xFF);
        w8((v >>> 24) & 0xFF);
    }

    private void write(byte[] b) throws IOException {
        write(b, 0, b.length);
    }

    private void write(byte[] b, int off, int len) throws IOException {
        while (len > 0) {
            if (bufLen == buf.length) flush();
            int n = Math.min(len, buf.length - bufLen);
            System.arraycopy(b, off, buf, bufLen, n);
            bufLen += n;
            offset += n;
            off += n;
            len -= n;
        }
    }

    private void flush() throws IOException {
        if (bufLen > 0) {
            raf.write(buf, 0, bufLen);
            bufLen = 0;
        }
    }

    private void seek(long pos) throws IOException {
        flush();
        raf.seek(pos);
        offset = pos;
    }
}
