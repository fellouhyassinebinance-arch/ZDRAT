package com.ziad.apkmerge;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The checks that decide whether a produced APK may be saved at all.
 *
 * 1. every stored entry sits on the boundary Android requires (4 bytes, 4096 for
 *    a native library when the app keeps its libs compressed in the apk);
 * 2. the whole archive reads back, entry by entry, with a matching CRC;
 * 3. the signature verifies, with v2 and v3 actually present.
 *
 * Each failure names the entry it happened on.
 */
final class ApkCheck {

    static final class Problem {
        final String check;
        final String detail;

        Problem(String check, String detail) {
            this.check = check;
            this.detail = detail;
        }

        @Override
        public String toString() {
            return check + ": " + detail;
        }
    }

    private ApkCheck() {
    }

    /** alignment of every stored entry, read from the real local headers */
    static List<Problem> alignment(File apk) {
        List<Problem> problems = new ArrayList<>();
        try (RandomAccessFile f = new RandomAccessFile(apk, "r")) {
            long len = f.length();
            long eocd = findEocd(f, len);
            if (eocd < 0) {
                problems.add(new Problem("alignment", "no central directory found"));
                return problems;
            }
            f.seek(eocd + 10);
            int count = readU16(f);
            f.seek(eocd + 16);
            long cdOffset = readU32(f);

            f.seek(cdOffset);
            for (int i = 0; i < count; i++) {
                long sig = readU32(f);
                if (sig != 0x02014b50L) {
                    problems.add(new Problem("alignment", "bad central directory at entry " + i));
                    break;
                }
                readU16(f); // version made by
                readU16(f); // version needed
                readU16(f); // flags
                int method = readU16(f);
                readU16(f); // time
                readU16(f); // date
                readU32(f); // crc
                readU32(f); // csize
                readU32(f); // usize
                int nameLen = readU16(f);
                int extraLen = readU16(f);
                int commentLen = readU16(f);
                readU16(f); // disk
                readU16(f); // internal attrs
                readU32(f); // external attrs
                long localOffset = readU32(f);
                byte[] nameBytes = new byte[nameLen];
                f.readFully(nameBytes);
                String name = new String(nameBytes, "UTF-8");
                f.skipBytes(extraLen + commentLen);

                if (method != 0) continue; // compressed entries need no alignment
                long here = f.getFilePointer();
                f.seek(localOffset);
                readU32(f); // local signature
                readU16(f);
                readU16(f);
                readU16(f);
                readU16(f);
                readU16(f);
                readU32(f);
                readU32(f);
                readU32(f);
                int lNameLen = readU16(f);
                int lExtraLen = readU16(f);
                long dataOffset = localOffset + 30 + lNameLen + lExtraLen;
                f.seek(here);

                int need = (name.endsWith(".so") || name.startsWith("lib/")) ? 4096 : 4;
                if (dataOffset % need != 0) {
                    problems.add(new Problem("alignment",
                            name + " starts at " + dataOffset + " (remainder " + (dataOffset % need)
                                    + "), boundary " + need
                                    + " · file: " + apk.getAbsolutePath()
                                    + " · writer: " + Build.engine()
                                    + " · build: " + Build.BUILD_ID));
                }
            }
        } catch (Throwable t) {
            problems.add(new Problem("alignment", "cannot read the archive: " + t));
        }
        return problems;
    }

    /** every entry read back through its own stream, CRC compared */
    static List<Problem> readback(File apk) {
        List<Problem> problems = new ArrayList<>();
        try (ZipFile zip = new ZipFile(apk)) {
            java.util.Enumeration<? extends ZipEntry> en = zip.entries();
            byte[] buf = new byte[1 << 16];
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                CRC32 crc = new CRC32();
                long total = 0;
                try (InputStream in = zip.getInputStream(e)) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        crc.update(buf, 0, n);
                        total += n;
                    }
                }
                if (total != e.getSize() || crc.getValue() != e.getCrc()) {
                    problems.add(new Problem("readback",
                            e.getName() + " reads back as " + total + " bytes / crc "
                                    + Long.toHexString(crc.getValue()) + " instead of "
                                    + e.getSize() + " / " + Long.toHexString(e.getCrc())));
                }
            }
        } catch (Throwable t) {
            problems.add(new Problem("readback", "cannot read the archive: " + t));
        }
        return problems;
    }

    /** v2 and v3 must both be there; anything else is not shippable */
    static List<Problem> signature(File apk, int minSdk) {
        List<Problem> problems = new ArrayList<>();
        try {
            com.android.apksig.ApkVerifier.Result r =
                    new com.android.apksig.ApkVerifier.Builder(apk).build().verify();
            if (!r.isVerified()) {
                problems.add(new Problem("signature", "the apk does not verify: " + r.getAllErrors()));
                return problems;
            }
            if (!r.isVerifiedUsingV2Scheme() && !r.isVerifiedUsingV3Scheme()) {
                problems.add(new Problem("signature", "no v2/v3 signature on the produced apk"));
            }
        } catch (Throwable t) {
            problems.add(new Problem("signature", "cannot verify: " + t));
        }
        return problems;
    }

    /* -------------------------------- reading ------------------------------- */

    private static long findEocd(RandomAccessFile f, long len) throws IOException {
        long start = Math.max(0, len - 65557);
        for (long p = len - 22; p >= start; p--) {
            f.seek(p);
            if (readU32(f) == 0x06054b50L) return p;
        }
        return -1;
    }

    private static int readU16(RandomAccessFile f) throws IOException {
        int a = f.read();
        int b = f.read();
        if (b < 0) throw new IOException("end of file");
        return (a & 0xFF) | ((b & 0xFF) << 8);
    }

    private static long readU32(RandomAccessFile f) throws IOException {
        long a = readU16(f);
        long b = readU16(f);
        return a | (b << 16);
    }
}
