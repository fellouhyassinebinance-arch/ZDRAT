package com.ziad.apkmerge;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Host harness: inject the accessibility config into a real APK's resource table. */
public final class ResTest {
    public static void main(String[] a) throws Exception {
        File in = new File(a[0]);
        File out = new File(a[1]);
        byte[] arsc = null;
        byte[] config = accessibilityConfig();
        try (ZipFile zip = new ZipFile(in)) {
            ZipEntry e = zip.getEntry("resources.arsc");
            if (e == null) throw new IllegalStateException("no resources.arsc");
            try (InputStream is = zip.getInputStream(e)) { arsc = MergeCore.readAll(is); }
        }
        System.out.println("arsc before: " + arsc.length + " bytes");
        ResTable.Injected injected = ResTable.addXml(arsc, "pb_accessibility_service_config",
                "res/xml/pb_accessibility_service_config.xml");
        System.out.println("arsc after : " + injected.arsc.length + " bytes, resource id 0x"
                + Integer.toHexString(injected.resourceId)
                + " (type " + injected.typeId + ", entry " + injected.entryIndex + ")");

        try (ZipFile zip = new ZipFile(in); ZipBuilder zb = new ZipBuilder(out)) {
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                byte[] data;
                try (InputStream is = zip.getInputStream(e)) { data = MergeCore.readAll(is); }
                if (e.getName().equals("resources.arsc")) data = injected.arsc;
                zb.add(e.getName(), data, e.getMethod() == ZipEntry.STORED);
            }
            zb.add("res/xml/pb_accessibility_service_config.xml", config, false);
            zb.finish();
        }
        System.out.println("written: " + out + " (" + out.length() + " bytes)");
    }

    /** The <accessibility-service> config, as compiled binary XML. */
    static byte[] accessibilityConfig() throws Exception {
        String ns = ManifestPatcher.NS;
        Axml.Element root = new Axml.Element("accessibility-service");
        root.setAttrInt(ns, "accessibilityEventTypes", Axml.TYPE_INT_HEX, 0xFFFFFFFF);
        root.setAttrInt(ns, "accessibilityFeedbackType", Axml.TYPE_INT_HEX, 0xFFFFFFFF);
        root.setAttrInt(ns, "notificationTimeout", Axml.TYPE_INT_DEC, 100);
        root.setAttrBool(ns, "canRetrieveWindowContent", true);
        root.setAttrInt(ns, "accessibilityFlags", Axml.TYPE_INT_HEX, 0x11); // default | reportViewIds
        return Axml.serialize(root);
    }
}
