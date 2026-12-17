package com.ziad.apkmerge;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Adds one XML resource to a compiled resource table (resources.arsc) without a
 * compiler.
 *
 * Everything that exists is copied through unchanged: the global string pool
 * keeps its bytes and only gains one string at the end, the type and key pools
 * keep their order, and every existing entry keeps its id, config and value.
 * Only three chunk sizes grow: the string pool that gains the path, the key
 * pool that gains the name, and the type that gains one entry.
 *
 * It refuses rather than guessing when the package has no "xml" type, when there
 * is more than one package, or when a chunk does not look the way it should.
 */
final class ResTable {

    private static final int RES_STRING_POOL = 0x0001;
    private static final int RES_TABLE = 0x0002;
    private static final int RES_TABLE_PACKAGE = 0x0200;
    private static final int RES_TABLE_TYPE = 0x0201;
    private static final int RES_TABLE_TYPE_SPEC = 0x0202;

    private static final int TYPE_STRING = 0x03;
    private static final int NO_ENTRY = 0xFFFFFFFF;

    static final class Injected {
        byte[] arsc;
        int resourceId;
        int typeId;
        int entryIndex;
    }

    private ResTable() {
    }

    /** a plain string resource, so the host launcher name has a second home */
    static Injected addString(byte[] arsc, String key, String value) throws MergeCore.Refused {
        try {
            return inject(arsc, key, value, "string");
        } catch (MergeCore.Refused r) {
            throw r;
        } catch (Throwable t) {
            throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED,
                    "resource table not understood: " + t);
        }
    }

    /* ------------------------------- the work ------------------------------- */

    static Injected addXml(byte[] arsc, String key, String path) throws MergeCore.Refused {
        try {
            return inject(arsc, key, path, "xml");
        } catch (MergeCore.Refused r) {
            throw r;
        } catch (Throwable t) {
            throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED,
                    "resource table not understood: " + t);
        }
    }

    private static Injected inject(byte[] a, String key, String path, String typeName)
            throws Exception {
        int tableHeaderSize = u16(a, 2);
        int tableSize = i32(a, 4);
        if (u16(a, 0) != RES_TABLE) throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED,
                "not a resource table");
        if (tableSize > a.length) throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED,
                "table size beyond the file");

        int pos = tableHeaderSize;
        int poolStart = -1;
        int poolEnd = -1;
        int pkgStart = -1;
        int pkgEnd = -1;
        int pkgCount = 0;

        while (pos + 8 <= tableSize) {
            int type = u16(a, pos);
            int size = i32(a, pos + 4);
            if (size < 8 || pos + size > tableSize) {
                throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED,
                        "bad chunk at " + pos);
            }
            if (type == RES_STRING_POOL && poolStart < 0) {
                poolStart = pos;
                poolEnd = pos + size;
            } else if (type == RES_TABLE_PACKAGE) {
                pkgCount++;
                if (pkgStart < 0) {
                    pkgStart = pos;
                    pkgEnd = pos + size;
                }
            }
            pos += size;
        }
        if (poolStart < 0) throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED, "no string pool");
        if (pkgStart < 0) throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED, "no package");
        if (pkgCount > 1) throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED,
                "the app has " + pkgCount + " resource packages; not supported");

        /* ---- global string pool: append the file path ---- */
        StringPool global = StringPool.read(a, poolStart);
        int pathIndex = global.add(path);
        byte[] globalChunk = global.write();

        /* ---- package header ---- */
        int typeStringsOff = i32(a, pkgStart + 268);
        int keyStringsOff = i32(a, pkgStart + 276);
        int typeIdOffset = 0;
        int pkgHeaderSize = u16(a, pkgStart + 2);
        if (pkgHeaderSize >= 288) typeIdOffset = i32(a, pkgStart + 284);

        int typeStringsStart = pkgStart + typeStringsOff;
        StringPool typePool = StringPool.read(a, typeStringsStart);
        int typeStringsSize = i32(a, typeStringsStart + 4);

        int xmlTypeIndex = -1;
        for (int i = 0; i < typePool.strings.size(); i++) {
            if (typeName.equals(typePool.strings.get(i))) {
                xmlTypeIndex = i;
                break;
            }
        }
        /* a host with no res/xml type at all: append the type name and build the
           type-spec + type chunks ourselves, so the config still has a real id */
        boolean createType = xmlTypeIndex < 0;
        int typeId;
        byte[] grownTypePool = null;
        if (createType) {
            int xmlIndex = typePool.add(typeName);
            /* an appended name breaks any sort order the pool declared */
            typePool.flags = typePool.flags & ~0x1;
            typeId = xmlIndex + 1 + typeIdOffset;
            grownTypePool = typePool.write();
        } else {
            typeId = xmlTypeIndex + 1 + typeIdOffset;
        }

        int keyStringsStart = pkgStart + keyStringsOff;
        StringPool keyPool = StringPool.read(a, keyStringsStart);
        int keyIndex = keyPool.add(key);
        byte[] keyChunk = keyPool.write();

        /* ---- walk the package children, rebuild with the new entry ---- */
        int childStart = keyStringsStart + i32(a, keyStringsStart + 4);
        ByteArrayOutputStream children = new ByteArrayOutputStream();
        if (createType) {
            for (int i = childStart; i < pkgEnd; i++) children.write(a[i]);
            children.write(typeSpecChunk(typeId));
            children.write(typeChunk(typeId, keyIndex, pathIndex));
            return finish(a, tableHeaderSize, tableSize, poolStart, globalChunk,
                    pkgStart, pkgEnd, pkgHeaderSize, typeStringsOff, keyStringsOff,
                    grownTypePool, keyChunk, children.toByteArray(), typeId, 0);
        }
        boolean typeSpecDone = false;
        boolean typeDone = false;
        int entryCount = -1;
        int pos2 = childStart;
        while (pos2 + 8 <= pkgEnd) {
            int type = u16(a, pos2);
            int headerSize = u16(a, pos2 + 2);
            int size = i32(a, pos2 + 4);
            if (size < 8 || pos2 + size > pkgEnd) {
                throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED, "bad package chunk");
            }
            if (type == RES_TABLE_TYPE_SPEC && u8(a, pos2 + 8) == typeId) {
                int count = i32(a, pos2 + 12);
                byte[] rebuilt = new byte[size + 4];
                System.arraycopy(a, pos2, rebuilt, 0, size);
                putInt(rebuilt, 4, size + 4);
                putInt(rebuilt, 12, count + 1);
                children.write(rebuilt);
                typeSpecDone = true;
            } else if (type == RES_TABLE_TYPE && u8(a, pos2 + 8) == typeId && isDefaultConfig(a, pos2, headerSize)) {
                entryCount = i32(a, pos2 + 12);
                int entriesStart = i32(a, pos2 + 16);
                int oldDataLen = size - entriesStart;
                int newEntriesStart = headerSize + 4 * (entryCount + 1);
                // offsets are relative to entriesStart, so the existing ones do
                // not change when the data slides four bytes further in
                int newEntryOffset = oldDataLen;
                int newSize = size + 4 + 16;

                ByteArrayOutputStream t = new ByteArrayOutputStream();
                byte[] header = new byte[headerSize];
                System.arraycopy(a, pos2, header, 0, headerSize);
                putInt(header, 4, newSize);
                putInt(header, 12, entryCount + 1);
                putInt(header, 16, newEntriesStart);
                t.write(header);
                for (int i = 0; i < entryCount; i++) {
                    putInt(t, i32(a, pos2 + headerSize + 4 * i));
                }
                putInt(t, newEntryOffset);
                // existing entry data, byte for byte
                for (int i = entriesStart; i < size; i++) t.write(a[pos2 + i]);
                // the new entry: ResTable_entry + Res_value
                putShort(t, 8);
                putShort(t, 0);
                putInt(t, keyIndex);
                putShort(t, 8);
                t.write(0);
                t.write(TYPE_STRING);
                putInt(t, pathIndex);
                byte[] chunk = t.toByteArray();
                if (chunk.length != newSize) {
                    throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED,
                            "internal size mismatch while adding the entry");
                }
                children.write(chunk);
                typeDone = true;
            } else {
                for (int i = 0; i < size; i++) children.write(a[pos2 + i]);
            }
            pos2 += size;
        }
        if (!typeSpecDone || !typeDone) {
            throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED,
                    "the xml type has no default configuration to extend");
        }

        byte[] typePoolBytes = new byte[typeStringsSize];
        System.arraycopy(a, typeStringsStart, typePoolBytes, 0, typeStringsSize);
        return finish(a, tableHeaderSize, tableSize, poolStart, globalChunk,
                pkgStart, pkgEnd, pkgHeaderSize, typeStringsOff, keyStringsOff,
                typePoolBytes, keyChunk, children.toByteArray(), typeId, entryCount);
    }

    /** rebuilds the package and the table around the new (or extended) type */
    private static Injected finish(byte[] a, int tableHeaderSize, int tableSize, int poolStart,
                                   byte[] globalChunk, int pkgStart, int pkgEnd, int pkgHeaderSize,
                                   int typeStringsOff, int keyStringsOff, byte[] typePoolBytes,
                                   byte[] keyChunk, byte[] children, int typeId, int entryIndex)
            throws MergeCore.Refused, java.io.IOException {
        byte[] pkgHeader = new byte[pkgHeaderSize];
        System.arraycopy(a, pkgStart, pkgHeader, 0, pkgHeaderSize);
        int newKeyStringsOff = pkgHeaderSize + typePoolBytes.length;
        putInt(pkgHeader, 268, pkgHeaderSize);          /* typeStrings */
        putInt(pkgHeader, 276, newKeyStringsOff);       /* keyStrings */
        ByteArrayOutputStream pkg = new ByteArrayOutputStream();
        pkg.write(pkgHeader);
        pkg.write(typePoolBytes);
        pkg.write(keyChunk);
        pkg.write(children);
        byte[] pkgBytes = pkg.toByteArray();
        putInt(pkgBytes, 4, pkgBytes.length);

        byte[] tableHeader = new byte[tableHeaderSize];
        System.arraycopy(a, 0, tableHeader, 0, tableHeaderSize);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tableHeader);
        out.write(globalChunk);
        out.write(pkgBytes);
        for (int i = pkgEnd; i < tableSize; i++) out.write(a[i]);
        byte[] result = out.toByteArray();
        putInt(result, 4, result.length);

        check(result, typeId, entryIndex);

        Injected injected = new Injected();
        injected.arsc = result;
        injected.typeId = typeId;
        injected.entryIndex = entryIndex;
        injected.resourceId = 0x7f000000 | (typeId << 16) | entryIndex;
        return injected;
    }

    /** a structural round trip: every chunk must add up, and the new type must be readable */
    private static void check(byte[] t, int typeId, int entryIndex) throws MergeCore.Refused {
        int total = i32(t, 4);
        if (total != t.length) {
            throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED, "table size mismatch");
        }
        int headerSize = u16(t, 2);
        int pos = headerSize;
        boolean found = false;
        while (pos + 8 <= total) {
            int type = u16(t, pos);
            int size = i32(t, pos + 4);
            if (size < 8 || pos + size > total) {
                throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED,
                        "chunk overruns the table at " + pos);
            }
            if (type == RES_TABLE_PACKAGE) {
                int pkgEnd = pos + size;
                int keyOff = i32(t, pos + 276);
                int childStart = pos + keyOff + i32(t, pos + keyOff + 4);
                int p = childStart;
                while (p + 8 <= pkgEnd) {
                    int ct = u16(t, p);
                    int cs = i32(t, p + 4);
                    if (cs < 8 || p + cs > pkgEnd) {
                        throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED,
                                "package chunk overruns at " + p);
                    }
                    if (ct == RES_TABLE_TYPE && u8(t, p + 8) == typeId) {
                        int count = i32(t, p + 12);
                        int start = i32(t, p + 16);
                        if (count <= entryIndex || start < 20) {
                            throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED,
                                    "the new type chunk does not read back");
                        }
                        int chunkHeaderSize = u16(t, p + 2);
                        int entryOff = i32(t, p + chunkHeaderSize + 4 * entryIndex);
                        if (start + entryOff + 16 > cs) {
                            throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED,
                                    "the new entry overruns its type chunk");
                        }
                        found = true;
                    }
                    p += cs;
                }
                if (p != pkgEnd) {
                    throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED,
                            "package chunks do not add up");
                }
            }
            pos += size;
        }
        if (pos != total) {
            throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED,
                    "table chunks do not add up");
        }
        if (!found) {
            throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED,
                    "the new xml type is not in the rebuilt table");
        }
    }

    /** ResTable_typeSpec for a brand-new type: one entry, no change flags */
    private static byte[] typeSpecChunk(int typeId) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        putShort(b, RES_TABLE_TYPE_SPEC);
        putShort(b, 16);
        putInt(b, 20);
        b.write(typeId);
        b.write(0);
        putShort(b, 0);
        putInt(b, 1);
        putInt(b, 0);
        return b.toByteArray();
    }

    /** ResTable_type with one default-config entry pointing at the config file */
    private static byte[] typeChunk(int typeId, int keyIndex, int pathIndex) {
        int configSize = 28;
        int headerSize = 20 + configSize;
        int entriesStart = headerSize + 4;
        int size = entriesStart + 16;
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        putShort(b, RES_TABLE_TYPE);
        putShort(b, headerSize);
        putInt(b, size);
        b.write(typeId);
        b.write(0);
        putShort(b, 0);
        putInt(b, 1);
        putInt(b, entriesStart);
        putInt(b, configSize);
        for (int i = 4; i < configSize; i++) b.write(0);
        putInt(b, 0);
        putShort(b, 8);
        putShort(b, 0);
        putInt(b, keyIndex);
        putShort(b, 8);
        b.write(0);
        b.write(TYPE_STRING);
        putInt(b, pathIndex);
        return b.toByteArray();
    }

    private static boolean isDefaultConfig(byte[] a, int pos, int headerSize) {
        int configStart = pos + 20; // id, flags, reserved, entryCount, entriesStart
        int configSize = i32(a, configStart);
        if (configSize < 4 || 20 + configSize > headerSize) return false;
        for (int i = configStart + 4; i < pos + headerSize; i++) {
            if (a[i] != 0) return false;
        }
        return true;
    }

    /* ------------------------------- string pool ----------------------------- */

    static final class StringPool {
        int headerSize;
        int flags;
        int styleCount;
        int[] offsets;
        int[] styleOffsets;
        byte[] data = new byte[0];
        byte[] styles = new byte[0];
        final List<String> strings = new ArrayList<>();
        private final List<byte[]> added = new ArrayList<>();

        static StringPool read(byte[] a, int start) throws MergeCore.Refused {
            if (u16(a, start) != RES_STRING_POOL) {
                throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED, "expected a string pool");
            }
            StringPool p = new StringPool();
            p.headerSize = u16(a, start + 2);
            int size = i32(a, start + 4);
            int count = i32(a, start + 8);
            p.styleCount = i32(a, start + 12);
            p.flags = i32(a, start + 16);
            int stringsStart = i32(a, start + 20);
            int stylesStart = i32(a, start + 24);
            boolean utf8 = (p.flags & 0x100) != 0;

            p.offsets = new int[count];
            for (int i = 0; i < count; i++) p.offsets[i] = i32(a, start + p.headerSize + 4 * i);

            p.styleOffsets = new int[p.styleCount];
            for (int i = 0; i < p.styleCount; i++) {
                p.styleOffsets[i] = i32(a, start + p.headerSize + 4 * count + 4 * i);
            }

            // the string data is kept byte for byte: Android stores UTF-8 pools
            // with surrogate pairs encoded per code unit, which a standard UTF-8
            // round trip would mangle
            int dataEnd = p.styleCount > 0 && stylesStart > 0 ? stylesStart : size;
            int dataLen = dataEnd - stringsStart;
            if (dataLen < 0) throw new MergeCore.Refused(MergeCore.RESOURCE_INJECT_FAILED, "bad string pool data");
            p.data = new byte[dataLen];
            System.arraycopy(a, start + stringsStart, p.data, 0, dataLen);
            if (p.styleCount > 0 && stylesStart > 0 && stylesStart < size) {
                int styleLen = size - stylesStart;
                p.styles = new byte[styleLen];
                System.arraycopy(a, start + stylesStart, p.styles, 0, styleLen);
            }

            for (int i = 0; i < count; i++) {
                p.strings.add(decode(p.data, p.offsets[i], utf8));
            }
            return p;
        }

        int add(String value) {
            added.add(encode(value, (flags & 0x100) != 0));
            return offsets.length + added.size() - 1;
        }

        byte[] write() {
            boolean utf8 = (flags & 0x100) != 0;
            int count = offsets.length + added.size();
            ByteArrayOutputStream block = new ByteArrayOutputStream();
            block.write(data, 0, data.length);
            int[] newOffsets = new int[count];
            System.arraycopy(offsets, 0, newOffsets, 0, offsets.length);
            for (int i = 0; i < added.size(); i++) {
                newOffsets[offsets.length + i] = block.size();
                byte[] b = added.get(i);
                block.write(b, 0, b.length);
            }
            while (block.size() % 4 != 0) block.write(0);

            int stringsStart = headerSize + 4 * count + 4 * styleCount;
            int total = stringsStart + block.size() + styles.length;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            putShort(out, RES_STRING_POOL);
            putShort(out, headerSize);
            putInt(out, total);
            putInt(out, count);
            putInt(out, styleCount);
            putInt(out, flags);
            putInt(out, stringsStart);
            putInt(out, styleCount > 0 ? stringsStart + block.size() : 0);
            for (int off : newOffsets) putInt(out, off);
            for (int off : styleOffsets) putInt(out, off);
            out.write(block.toByteArray(), 0, block.size());
            if (styles.length > 0) out.write(styles, 0, styles.length);
            return out.toByteArray();
        }
    }

    /** Decodes a pool string, accepting the surrogate-per-code-unit encoding Android uses. */
    private static String decode(byte[] d, int p, boolean utf8) {
        StringBuilder sb = new StringBuilder();
        if (utf8) {
            int len = d[p] & 0xFF;
            p++;
            if ((len & 0x80) != 0) {
                len = ((len & 0x7F) << 8) | (d[p] & 0xFF);
                p++;
            }
            int byteLen = d[p] & 0xFF;
            p++;
            if ((byteLen & 0x80) != 0) {
                byteLen = ((byteLen & 0x7F) << 8) | (d[p] & 0xFF);
                p++;
            }
            int end = p + byteLen;
            while (p < end) {
                int c = d[p] & 0xFF;
                if (c < 0x80) {
                    sb.append((char) c);
                    p += 1;
                } else if ((c & 0xE0) == 0xC0) {
                    sb.append((char) (((c & 0x1F) << 6) | (d[p + 1] & 0x3F)));
                    p += 2;
                } else if ((c & 0xF0) == 0xE0) {
                    sb.append((char) (((c & 0x0F) << 12)
                            | ((d[p + 1] & 0x3F) << 6) | (d[p + 2] & 0x3F)));
                    p += 3;
                } else {
                    sb.appendCodePoint(((c & 0x07) << 18)
                            | ((d[p + 1] & 0x3F) << 12)
                            | ((d[p + 2] & 0x3F) << 6) | (d[p + 3] & 0x3F));
                    p += 4;
                }
            }
        } else {
            int len = u16(d, p);
            p += 2;
            if ((len & 0x8000) != 0) {
                len = ((len & 0x7FFF) << 16) | u16(d, p);
                p += 2;
            }
            sb.append(new String(d, p, len * 2, java.nio.charset.StandardCharsets.UTF_16LE));
        }
        return sb.toString();
    }

    /** Encodes a pool string the way Android does: surrogate pairs as two 3-byte units. */
    private static byte[] encode(String s, boolean utf8) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (utf8) {
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c < 0x80) {
                    body.write(c);
                } else if (c < 0x800) {
                    body.write(0xC0 | (c >> 6));
                    body.write(0x80 | (c & 0x3F));
                } else {
                    body.write(0xE0 | (c >> 12));
                    body.write(0x80 | ((c >> 6) & 0x3F));
                    body.write(0x80 | (c & 0x3F));
                }
            }
            writeUtf8Len(out, s.length());
            writeUtf8Len(out, body.size());
            byte[] bytes = body.toByteArray();
            out.write(bytes, 0, bytes.length);
            out.write(0);
        } else {
            out.write(s.length() & 0xFF);
            out.write((s.length() >> 8) & 0xFF);
            byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
            out.write(bytes, 0, bytes.length);
            out.write(0);
            out.write(0);
        }
        return out.toByteArray();
    }

    private static void writeUtf8Len(ByteArrayOutputStream out, int len) {
        if (len > 0x7FFF) {
            out.write(((len >> 16) & 0x7F) | 0x80);
            out.write(((len >> 8) & 0xFF) | 0x80);
            out.write(len & 0xFF);
        } else if (len > 0x7F) {
            out.write(((len >> 8) & 0x7F) | 0x80);
            out.write(len & 0xFF);
        } else {
            out.write(len);
        }
    }

    /* --------------------------------- bytes -------------------------------- */

    private static int u8(byte[] a, int p) {
        return a[p] & 0xFF;
    }

    private static int u16(byte[] a, int p) {
        return (a[p] & 0xFF) | ((a[p + 1] & 0xFF) << 8);
    }

    private static int i32(byte[] a, int p) {
        return (a[p] & 0xFF) | ((a[p + 1] & 0xFF) << 8)
                | ((a[p + 2] & 0xFF) << 16) | ((a[p + 3] & 0xFF) << 24);
    }

    private static void putShort(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
    }

    private static void putInt(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 24) & 0xFF);
    }

    private static void putInt(byte[] a, int p, int v) {
        a[p] = (byte) (v & 0xFF);
        a[p + 1] = (byte) ((v >> 8) & 0xFF);
        a[p + 2] = (byte) ((v >> 16) & 0xFF);
        a[p + 3] = (byte) ((v >> 24) & 0xFF);
    }

    private static void putShort(byte[] a, int p, int v) {
        a[p] = (byte) (v & 0xFF);
        a[p + 1] = (byte) ((v >> 8) & 0xFF);
    }

    private static void putInt(byte[] a, int p, long v) {
        putInt(a, p, (int) v);
    }
}
