package com.ziad.apkmerge;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A small reader/writer for Android's binary XML (AXML), enough to edit an
 * AndroidManifest.xml on a device: parse the tree, change it, write it back.
 * No resource table is touched.
 */
public final class Axml {

    /* chunk types */
    private static final int RES_STRING_POOL_TYPE = 0x0001;
    private static final int RES_XML_TYPE = 0x0003;
    private static final int RES_XML_RESOURCE_MAP_TYPE = 0x0180;
    private static final int RES_XML_START_NAMESPACE_TYPE = 0x0100;
    private static final int RES_XML_END_NAMESPACE_TYPE = 0x0101;
    private static final int RES_XML_START_ELEMENT_TYPE = 0x0102;
    private static final int RES_XML_END_ELEMENT_TYPE = 0x0103;
    private static final int RES_XML_CDATA_TYPE = 0x0104;

    /* typed value types */
    public static final int TYPE_REFERENCE = 0x01;
    public static final int TYPE_STRING = 0x03;
    public static final int TYPE_INT_DEC = 0x10;
    public static final int TYPE_INT_HEX = 0x11;
    public static final int TYPE_INT_BOOLEAN = 0x12;

    public static final class Attr {
        public String ns;          // namespace uri or null
        public String name;
        public int resourceId;     // android attribute id, 0 if none
        public int type = TYPE_STRING;
        public int data;
        public String raw;         // string value when type == TYPE_STRING

        public Attr(String ns, String name, String value) {
            this.ns = ns;
            this.name = name;
            this.raw = value;
            this.type = TYPE_STRING;
        }

        public Attr(String ns, String name, int type, int data) {
            this.ns = ns;
            this.name = name;
            this.type = type;
            this.data = data;
        }
    }

    public static final class Element {
        public String name;
        public final List<Attr> attrs = new ArrayList<>();
        public final List<Element> children = new ArrayList<>();
        public String text;
        public int line = 1;

        public Element(String name) {
            this.name = name;
        }

        public Element addChild(Element child) {
            children.add(child);
            return child;
        }

        public Element child(String childName) {
            for (Element e : children) {
                if (e.name.equals(childName)) return e;
            }
            return null;
        }

        public String attr(String name) {
            for (Attr a : attrs) {
                if (a.name.equals(name)) {
                    if (a.type == TYPE_STRING) return a.raw == null ? "" : a.raw;
                    if (a.type == TYPE_INT_BOOLEAN) return a.data != 0 ? "true" : "false";
                    return String.valueOf(a.data);
                }
            }
            return null;
        }

        public void setAttr(String ns, String name, String value) {
            for (Attr a : attrs) {
                if (a.name.equals(name)) {
                    a.raw = value;
                    a.type = TYPE_STRING;
                    return;
                }
            }
            attrs.add(new Attr(ns, name, value));
        }

        public void setAttrBool(String ns, String name, boolean value) {
            setAttrInt(ns, name, TYPE_INT_BOOLEAN, value ? -1 : 0);
        }

        public void setAttrInt(String ns, String name, int type, int data) {
            for (Attr a : attrs) {
                if (a.name.equals(name)) {
                    a.type = type;
                    a.data = data;
                    a.raw = null;
                    return;
                }
            }
            attrs.add(new Attr(ns, name, type, data));
        }
    }

    /* ------------------------------- parsing ------------------------------- */

    private final byte[] buf;
    private int pos;

    private int[] stringOffsets;
    private String[] strings;
    private boolean utf8;
    private final List<String> namespacePrefixes = new ArrayList<>();
    private final List<String> namespaceUris = new ArrayList<>();

    private Axml(byte[] data) {
        this.buf = data;
    }

    public static Element parse(byte[] data) throws IOException {
        return new Axml(data).parseDocument();
    }

    private Element parseDocument() throws IOException {
        int type = u16(0);
        if (type != RES_XML_TYPE) throw new IOException("not a binary XML file (type 0x" + Integer.toHexString(type) + ")");
        int total = i32(4);
        if (total <= 0 || total > buf.length) throw new IOException("bad XML chunk size");
        pos = u16(2);

        Element root = null;
        Element current = null;
        boolean inPool = false;
        while (pos + 8 <= total) {
            int chunkType = u16(pos);
            int headerSize = u16(pos + 2);
            int chunkSize = i32(pos + 4);
            if (chunkSize < 8 || pos + chunkSize > total) throw new IOException("bad chunk at " + pos);
            if (chunkType == RES_STRING_POOL_TYPE && !inPool) {
                readStringPool(pos);
                inPool = true;
            } else if (chunkType == RES_XML_RESOURCE_MAP_TYPE) {
                int count = (chunkSize - 8) / 4;
                for (int i = 0; i < count; i++) {
                    int id = i32(pos + 8 + i * 4);
                    if (id != 0 && i < strings.length && strings[i] != null) {
                        originalAttrIds.put(strings[i], id);
                    }
                }
            } else if (chunkType == RES_XML_START_NAMESPACE_TYPE) {
                String prefix = str(i32(pos + headerSize));
                String uri = str(i32(pos + headerSize + 4));
                if (!namespaceUris.contains(uri)) {
                    namespacePrefixes.add(prefix);
                    namespaceUris.add(uri);
                }
            } else if (chunkType == RES_XML_END_NAMESPACE_TYPE) {
                // ignore
            } else if (chunkType == RES_XML_START_ELEMENT_TYPE) {
                Element e = readElement(pos, headerSize);
                if (root == null) {
                    root = e;
                } else if (current != null) {
                    current.children.add(e);
                }
                current = e;
            } else if (chunkType == RES_XML_END_ELEMENT_TYPE) {
                if (current != null) {
                    Element parent = findParent(root, current);
                    current = parent;
                }
            } else if (chunkType == RES_XML_CDATA_TYPE) {
                if (current != null) {
                    int idx = i32(pos + headerSize);
                    current.text = str(idx);
                }
            }
            pos += chunkSize;
        }
        if (root == null) throw new IOException("no root element");
        originalAttrIdsStatic.putAll(originalAttrIds);
        return root;
    }

    private Element findParent(Element root, Element child) {
        if (root == null) return null;
        for (Element e : root.children) {
            if (e == child) return root;
            Element p = findParent(e, child);
            if (p != null) return p;
        }
        return null;
    }

    private Element readElement(int start, int headerSize) {
        int p = start + headerSize;
        int ns = i32(p);
        int name = i32(p + 4);
        int attributeStart = u16(p + 8);
        int attributeSize = u16(p + 10);
        int attributeCount = u16(p + 12);

        Element e = new Element(str(name));
        e.line = i32(start + 8);
        int ap = p + attributeStart;
        for (int i = 0; i < attributeCount; i++) {
            int base = ap + i * attributeSize;
            int ans = i32(base);
            int aname = i32(base + 4);
            int rawValue = i32(base + 8);
            int dataType = buf[base + 15] & 0xFF;
            int data = i32(base + 16);
            Attr a = new Attr(ans >= 0 ? str(ans) : null, str(aname), dataType, data);
            a.resourceId = resourceIdFor(aname);
            if (dataType == TYPE_STRING) a.raw = rawValue >= 0 ? str(rawValue) : null;
            e.attrs.add(a);
        }
        return e;
    }

    private final Map<String, Integer> originalAttrIds = new HashMap<>();
    private static final Map<String, Integer> originalAttrIdsStatic = new HashMap<>();

    private int resourceIdFor(int stringIndex) {
        String name = str(stringIndex);
        Integer id = originalAttrIds.get(name);
        return id == null ? 0 : id;
    }

    private void readStringPool(int start) throws IOException {
        int count = i32(start + 8);
        int flags = i32(start + 16);
        int stringsStart = i32(start + 20);
        utf8 = (flags & 0x100) != 0;
        stringOffsets = new int[count];
        strings = new String[count];
        for (int i = 0; i < count; i++) {
            stringOffsets[i] = i32(start + 28 + i * 4);
        }
        for (int i = 0; i < count; i++) {
            strings[i] = readString(start + stringsStart + stringOffsets[i]);
        }
    }

    private String readString(int p) {
        if (utf8) {
            int len = buf[p] & 0xFF;
            p++;
            if ((len & 0x80) != 0) {
                len = ((len & 0x7F) << 8) | (buf[p] & 0xFF);
                p++;
            }
            int byteLen = buf[p] & 0xFF;
            p++;
            if ((byteLen & 0x80) != 0) {
                byteLen = ((byteLen & 0x7F) << 8) | (buf[p] & 0xFF);
                p++;
            }
            return new String(buf, p, byteLen, StandardCharsets.UTF_8);
        }
        int len = u16(p);
        p += 2;
        if ((len & 0x8000) != 0) {
            len = ((len & 0x7FFF) << 16) | u16(p);
            p += 2;
        }
        return new String(buf, p, len * 2, StandardCharsets.UTF_16LE);
    }

    private String str(int index) {
        if (index < 0 || index >= strings.length) return "";
        return strings[index];
    }

    private int u16(int p) {
        return (buf[p] & 0xFF) | ((buf[p + 1] & 0xFF) << 8);
    }

    private int i32(int p) {
        return (buf[p] & 0xFF) | ((buf[p + 1] & 0xFF) << 8)
                | ((buf[p + 2] & 0xFF) << 16) | ((buf[p + 3] & 0xFF) << 24);
    }

    /* ----------------------------- serializing ----------------------------- */

    private static final Map<String, Integer> ANDROID_ATTR_IDS = new HashMap<>();

    static {
        ANDROID_ATTR_IDS.put("theme", 0x01010000);
        ANDROID_ATTR_IDS.put("label", 0x01010001);
        ANDROID_ATTR_IDS.put("name", 0x01010003);
        ANDROID_ATTR_IDS.put("permission", 0x01010006);
        ANDROID_ATTR_IDS.put("exported", 0x01010010);
        ANDROID_ATTR_IDS.put("authorities", 0x01010018);
        ANDROID_ATTR_IDS.put("initOrder", 0x0101001a);
        ANDROID_ATTR_IDS.put("priority", 0x0101001c);
        ANDROID_ATTR_IDS.put("value", 0x01010024);
        ANDROID_ATTR_IDS.put("resource", 0x01010025);
        ANDROID_ATTR_IDS.put("icon", 0x01010002);
        ANDROID_ATTR_IDS.put("foregroundServiceType", 0x01010599);
        ANDROID_ATTR_IDS.put("enableOnBackInvokedCallback", 0x0101056f);
        ANDROID_ATTR_IDS.put("taskAffinity", 0x01010012);
        ANDROID_ATTR_IDS.put("excludeFromRecents", 0x01010017);
        ANDROID_ATTR_IDS.put("noHistory", 0x0101022d);
        ANDROID_ATTR_IDS.put("launchMode", 0x0101001d);
        ANDROID_ATTR_IDS.put("hardwareAccelerated", 0x010102d3);
        ANDROID_ATTR_IDS.put("accessibilityEventTypes", 0x01010380);
        ANDROID_ATTR_IDS.put("accessibilityFeedbackType", 0x01010382);
        ANDROID_ATTR_IDS.put("notificationTimeout", 0x01010383);
        ANDROID_ATTR_IDS.put("accessibilityFlags", 0x01010384);
        ANDROID_ATTR_IDS.put("canRetrieveWindowContent", 0x01010385);
        ANDROID_ATTR_IDS.put("canTakeScreenshot", 0x0101060f);
        ANDROID_ATTR_IDS.put("isAccessibilityTool", 0x01010641);
        ANDROID_ATTR_IDS.put("description", 0x01010020);
        ANDROID_ATTR_IDS.put("process", 0x01010011);
        ANDROID_ATTR_IDS.put("stopWithTask", 0x0101036a);
        ANDROID_ATTR_IDS.put("maxSdkVersion", 0x01010271);
        ANDROID_ATTR_IDS.put("minSdkVersion", 0x0101020c);
    }

    public static byte[] serialize(Element root) throws IOException {
        return serialize(root, "android", "http://schemas.android.com/apk/res/android");
    }

    public static byte[] serialize(Element root, String androidPrefix, String androidUri) throws IOException {
        StringPool pool = new StringPool();

        // fixed order: namespace first, then element and attribute names
        int nsUri = pool.add(androidUri);
        int nsPrefix = pool.add(androidPrefix);
        int androidNsIndex = nsUri;

        collect(root, pool);

        int resMapCount = pool.size();
        int[] resIds = new int[resMapCount];
        for (int i = 0; i < resMapCount; i++) {
            String name = pool.get(i);
            Integer id = originalAttrIdsStatic.get(name);
            if (id == null) id = ANDROID_ATTR_IDS.get(name);
            resIds[i] = id == null ? 0 : id;
        }

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeNamespace(body, RES_XML_START_NAMESPACE_TYPE, nsPrefix, nsUri);
        writeElement(body, root, pool, androidNsIndex);
        writeNamespace(body, RES_XML_END_NAMESPACE_TYPE, nsPrefix, nsUri);

        byte[] poolBytes = pool.toBytes();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeShort(out, RES_XML_TYPE);
        writeShort(out, 8);
        int totalSize = 8 + poolBytes.length + 8 + resIds.length * 4 + body.size();
        writeInt(out, totalSize);
        out.write(poolBytes);
        writeShort(out, RES_XML_RESOURCE_MAP_TYPE);
        writeShort(out, 8);
        writeInt(out, 8 + resIds.length * 4);
        for (int id : resIds) writeInt(out, id);
        out.write(body.toByteArray());
        return out.toByteArray();
    }

    private static void collect(Element e, StringPool pool) {
        pool.add(e.name);
        for (Attr a : e.attrs) {
            pool.add(a.name);
            if (a.type == TYPE_STRING && a.raw != null) pool.add(a.raw);
        }
        if (e.text != null) pool.add(e.text);
        for (Element c : e.children) collect(c, pool);
    }

    private static int attrId(String name) {
        Integer id = originalAttrIdsStatic.get(name);
        if (id == null) id = ANDROID_ATTR_IDS.get(name);
        return id == null ? 0 : id;
    }

    private static void writeNamespace(ByteArrayOutputStream out, int type, int prefix, int uri) throws IOException {
        writeShort(out, type);
        writeShort(out, 16);
        writeInt(out, 24);
        writeInt(out, 1);
        writeInt(out, -1);
        writeInt(out, prefix);
        writeInt(out, uri);
    }

    private static void writeElement(ByteArrayOutputStream out, Element e, StringPool pool, int androidNsIndex) throws IOException {
        /* Android reads an attribute set in resource-id order; a hand-built xml
           with the attributes out of order is accepted by some ROMs and silently
           ignored by others, which is exactly how a service ends up "declared but
           never bound". Sorting here removes that whole class of failure. */
        java.util.Collections.sort(e.attrs, new java.util.Comparator<Attr>() {
            @Override
            public int compare(Attr a, Attr b) {
                return Integer.compare(attrId(a.name), attrId(b.name));
            }
        });
        int attrCount = e.attrs.size();
        int size = 16 + 20 + attrCount * 20;
        writeShort(out, RES_XML_START_ELEMENT_TYPE);
        writeShort(out, 16);
        writeInt(out, size);
        writeInt(out, e.line);
        writeInt(out, -1);
        writeInt(out, -1);
        writeInt(out, pool.add(e.name));
        writeShort(out, 20);
        writeShort(out, 20);
        writeShort(out, attrCount);
        writeShort(out, 0);
        writeShort(out, 0);
        writeShort(out, 0);
        for (Attr a : e.attrs) {
            writeInt(out, a.ns == null ? -1 : androidNsIndex);
            writeInt(out, pool.add(a.name));
            if (a.type == TYPE_STRING) {
                writeInt(out, a.raw == null ? -1 : pool.add(a.raw));
                writeShort(out, 8);
                out.write(0);
                out.write(a.type);
                writeInt(out, a.raw == null ? -1 : pool.add(a.raw));
            } else {
                writeInt(out, -1);
                writeShort(out, 8);
                out.write(0);
                out.write(a.type);
                writeInt(out, a.data);
            }
        }
        if (e.text != null) {
            writeShort(out, RES_XML_CDATA_TYPE);
            writeShort(out, 16);
            writeInt(out, 20);
            writeInt(out, 1);
            writeInt(out, -1);
            writeInt(out, pool.add(e.text));
        }
        for (Element c : e.children) writeElement(out, c, pool, androidNsIndex);
        writeShort(out, RES_XML_END_ELEMENT_TYPE);
        writeShort(out, 16);
        writeInt(out, 24);
        writeInt(out, e.line);
        writeInt(out, -1);
        writeInt(out, -1);
        writeInt(out, pool.add(e.name));
    }

    private static void writeInt(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >>> 8) & 0xFF);
        out.write((v >>> 16) & 0xFF);
        out.write((v >>> 24) & 0xFF);
    }

    private static void writeShort(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >>> 8) & 0xFF);
    }

    /* ------------------------------ string pool ---------------------------- */

    static final class StringPool {
        private final Map<String, Integer> index = new LinkedHashMap<>();
        private final List<String> values = new ArrayList<>();

        int add(String s) {
            if (s == null) s = "";
            Integer existing = index.get(s);
            if (existing != null) return existing;
            int i = values.size();
            index.put(s, i);
            values.add(s);
            return i;
        }

        int size() {
            return values.size();
        }

        String get(int i) {
            return values.get(i);
        }

        byte[] toBytes() throws IOException {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            int[] offsets = new int[values.size()];
            for (int i = 0; i < values.size(); i++) {
                offsets[i] = data.size();
                byte[] utf8 = values.get(i).getBytes(StandardCharsets.UTF_8);
                int chars = values.get(i).length();
                writeUtf8Len(data, chars);
                writeUtf8Len(data, utf8.length);
                data.write(utf8);
                data.write(0);
            }
            while (data.size() % 4 != 0) data.write(0);

            int headerSize = 28;
            int stringsStart = headerSize + values.size() * 4;
            int total = stringsStart + data.size();

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            writeShort(out, RES_STRING_POOL_TYPE);
            writeShort(out, headerSize);
            writeInt(out, total);
            writeInt(out, values.size());
            writeInt(out, 0);
            writeInt(out, 0x100);
            writeInt(out, stringsStart);
            writeInt(out, 0);
            for (int off : offsets) writeInt(out, off);
            out.write(data.toByteArray());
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
    }
}
