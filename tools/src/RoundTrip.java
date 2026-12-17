import java.io.*;
import java.nio.file.*;
import java.util.zip.*;

public class RoundTrip {
    public static void main(String[] a) throws Exception {
        String apk = a[0], out = a[1];
        byte[] manifest = null;
        try (ZipFile z = new ZipFile(apk)) {
            ZipEntry e = z.getEntry("AndroidManifest.xml");
            try (InputStream in = z.getInputStream(e)) {
                manifest = in.readAllBytes();
            }
        }
        Axml.Element root = Axml.parse(manifest);
        byte[] rebuilt = Axml.serialize(root);
        // copy the apk, replacing the manifest
        try (ZipFile zin = new ZipFile(apk);
             ZipOutputStream zout = new ZipOutputStream(new FileOutputStream(out))) {
            java.util.Enumeration<? extends ZipEntry> en = zin.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                byte[] data;
                try (InputStream in = zin.getInputStream(e)) { data = in.readAllBytes(); }
                if (e.getName().equals("AndroidManifest.xml")) data = rebuilt;
                ZipEntry n = new ZipEntry(e.getName());
                zout.putNextEntry(n);
                zout.write(data);
                zout.closeEntry();
            }
        }
        System.out.println("round trip written: " + out + " (manifest " + manifest.length + " -> " + rebuilt.length + " bytes)");
    }
}
