package com.ziad.phonebackup.core;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * The phone's own storage, listed for the website's file manager.
 *
 * The bot's file browser answers with a text list and inline buttons; a website needs
 * data it can draw as rows, so this returns the same folder as JSON: folders first,
 * then files, each with its size and time. Reading a file back is the other half, so
 * any file can be previewed or downloaded from the page.
 *
 * Plain Java: no Android imports, so the ordering and the guards are proven on a JVM.
 */
public final class FsBrowser {

    /** Where a browser with no path starts. */
    public static final String ROOT = "/storage/emulated/0";

    /** More than this in one folder is noise; the page says how many were cut. */
    public static final int MAX_ENTRIES = 400;

    /** One row of a listing. */
    public static final class Entry {
        public final String name;
        public final boolean dir;
        public final long size;
        public final long time;

        Entry(String name, boolean dir, long size, long time) {
            this.name = name;
            this.dir = dir;
            this.size = size;
            this.time = time;
        }
    }

    public static final class Listing {
        public String path = ROOT;
        public String parent = "";
        public String error = "";
        public int total = 0;
        public final List<Entry> entries = new ArrayList<Entry>();
    }

    private FsBrowser() {
    }

    /** A path from the page, kept inside the shared storage tree. */
    public static String clean(String path) {
        String p = path == null ? "" : path.trim();
        if (p.isEmpty()) return ROOT;
        p = p.replace("\\", "/");
        if (!p.startsWith("/")) p = ROOT + "/" + p;
        while (p.contains("//")) p = p.replace("//", "/");
        while (p.length() > 1 && p.endsWith("/")) p = p.substring(0, p.length() - 1);
        /* never let a page walk above shared storage */
        if (!p.equals(ROOT) && !p.startsWith(ROOT + "/")) return ROOT;
        return p;
    }

    /** The parent folder, or empty at the root. */
    public static String parentOf(String path) {
        String p = clean(path);
        if (p.equals(ROOT) || p.length() <= ROOT.length()) return "";
        int cut = p.lastIndexOf('/');
        if (cut <= 0) return "";
        String parent = p.substring(0, cut);
        if (parent.length() < ROOT.length()) return ROOT;
        return parent;
    }

    /** Folders first, then files, each group by name, case-insensitive. */
    public static Listing list(String rawPath) {
        Listing out = new Listing();
        String path = clean(rawPath);
        out.path = path;
        out.parent = parentOf(path);
        File dir = new File(path);
        if (!dir.isDirectory()) {
            out.error = dir.exists() ? "المسار مش مجلد" : "المجلد غير موجود";
            return out;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            out.error = "مفيش إذن لقراءة المجلد ده";
            return out;
        }
        List<Entry> entries = new ArrayList<Entry>();
        for (File child : children) {
            String name = child.getName();
            if (name == null || name.isEmpty()) continue;
            entries.add(new Entry(name, child.isDirectory(),
                    child.isDirectory() ? 0L : child.length(), child.lastModified()));
        }
        out.total = entries.size();
        Collections.sort(entries, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                if (a.dir != b.dir) return a.dir ? -1 : 1;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        for (Entry entry : entries) {
            if (out.entries.size() >= MAX_ENTRIES) break;
            out.entries.add(entry);
        }
        return out;
    }

    /** The listing as the JSON the page reads, with everything the rows need. */
    public static String toJson(Listing listing) {
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        sb.append("\"path\":").append(MiniJson.quote(listing.path));
        sb.append(",\"parent\":").append(MiniJson.quote(listing.parent));
        sb.append(",\"error\":").append(MiniJson.quote(listing.error));
        sb.append(",\"total\":").append(listing.total);
        sb.append(",\"shown\":").append(listing.entries.size());
        sb.append(",\"entries\":[");
        boolean first = true;
        for (Entry entry : listing.entries) {
            if (!first) sb.append(',');
            first = false;
            sb.append('{')
                    .append("\"name\":").append(MiniJson.quote(entry.name))
                    .append(",\"dir\":").append(entry.dir)
                    .append(",\"size\":").append(entry.size)
                    .append(",\"time\":").append(entry.time)
                    .append('}');
        }
        sb.append("]}");
        return sb.toString();
    }

    /** Files that are safe and useful to hand back in one piece. */
    public static boolean readable(String path, long maxBytes) {
        File file = new File(clean(path));
        return file.isFile() && file.canRead() && file.length() > 0
                && (maxBytes <= 0 || file.length() <= maxBytes);
    }

    /** The extension, lower case, without the dot. */
    public static String ext(String name) {
        int dot = name == null ? -1 : name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase();
    }

    /** The MIME type the site uses to decide how to show the file. */
    public static String mime(String name) {
        String e = ext(name);
        if (Arrays.asList("jpg", "jpeg", "png", "webp", "gif", "bmp").contains(e)) return "image/" + ("jpg".equals(e) ? "jpeg" : e);
        if ("mp4".equals(e)) return "video/mp4";
        if ("webm".equals(e)) return "video/webm";
        if ("3gp".equals(e)) return "video/3gpp";
        if ("mkv".equals(e)) return "video/x-matroska";
        if ("mp3".equals(e)) return "audio/mpeg";
        if ("m4a".equals(e)) return "audio/mp4";
        if ("aac".equals(e)) return "audio/aac";
        if ("ogg".equals(e) || "opus".equals(e)) return "audio/ogg";
        if ("wav".equals(e)) return "audio/wav";
        if ("pdf".equals(e)) return "application/pdf";
        if ("txt".equals(e) || "log".equals(e) || "json".equals(e) || "xml".equals(e)) return "text/plain";
        return "application/octet-stream";
    }
}
