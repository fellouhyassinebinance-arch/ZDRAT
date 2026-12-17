package com.ziad.phonebackup.core;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Environment;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.provider.MediaStore;
import android.provider.Telephony;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads the phone's own data stores. Same sources the original used:
 * ContactsContract, Telephony.Sms, CallLog, PackageManager, MediaStore, and the
 * plain filesystem for the file browser.
 */
public final class DataExtractor {

    public static final SimpleDateFormat DATE = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
    public static final SimpleDateFormat FILE_DATE = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);

    private DataExtractor() {
    }

    /* ------------------------------- models ------------------------------- */

    public static final class Contact {
        public String name = "";
        public final List<String> phones = new ArrayList<>();
        public final List<String> emails = new ArrayList<>();
    }

    public static final class Sms {
        public long id;
        public String address = "";
        public String body = "";
        public String type = "";
        public long date;
    }

    public static final class Call {
        public long id;
        public String number = "";
        public String name = "";
        public String type = "";
        public long date;
        public long duration;
    }

    public static final class App {
        public String label = "";
        public String pkg = "";
        public String version = "";
    }

    public static final class Media {
        public long id;
        public String name = "";
        public String mime = "";
        public long size;
        public long date;
        public long durationMs;
        public Uri uri;
    }

    public static final class DirListing {
        public String path = "";
        public String parent = "";
        public final List<File> dirs = new ArrayList<>();
        public final List<File> files = new ArrayList<>();
        public boolean readable = true;
    }

    /* ------------------------------ contacts ------------------------------ */

    public static List<Contact> contacts(Context c) {
        Map<String, Contact> byName = new LinkedHashMap<>();
        ContentResolver cr = c.getContentResolver();

        try (Cursor cur = cr.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER},
                null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")) {
            if (cur != null) {
                while (cur.moveToNext()) {
                    String name = cur.getString(0);
                    String number = cur.getString(1);
                    if (name == null) name = "";
                    Contact ct = byName.get(name);
                    if (ct == null) {
                        ct = new Contact();
                        ct.name = name;
                        byName.put(name, ct);
                    }
                    if (number != null && !number.trim().isEmpty() && !ct.phones.contains(number)) {
                        ct.phones.add(number);
                    }
                }
            }
        } catch (Exception ignored) {
        }

        try (Cursor cur = cr.query(ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Email.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Email.ADDRESS},
                null, null, null)) {
            if (cur != null) {
                while (cur.moveToNext()) {
                    String name = cur.getString(0);
                    String mail = cur.getString(1);
                    if (name == null) name = "";
                    Contact ct = byName.get(name);
                    if (ct == null) {
                        ct = new Contact();
                        ct.name = name;
                        byName.put(name, ct);
                    }
                    if (mail != null && !mail.trim().isEmpty() && !ct.emails.contains(mail)) {
                        ct.emails.add(mail);
                    }
                }
            }
        } catch (Exception ignored) {
        }

        return new ArrayList<>(byName.values());
    }

    /* --------------------------------- sms -------------------------------- */

    public static List<Sms> sms(Context c, int limit) {
        List<Sms> out = new ArrayList<>();
        try (Cursor cur = c.getContentResolver().query(Telephony.Sms.CONTENT_URI,
                new String[]{Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY,
                        Telephony.Sms.DATE, Telephony.Sms.TYPE},
                null, null, Telephony.Sms.DATE + " DESC")) {
            if (cur != null) {
                while (cur.moveToNext() && out.size() < limit) {
                    Sms s = new Sms();
                    s.id = cur.getLong(0);
                    s.address = nz(cur.getString(1));
                    s.body = nz(cur.getString(2));
                    s.date = cur.getLong(3);
                    s.type = smsType(cur.getInt(4));
                    out.add(s);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static long smsMaxId(Context c) {
        try (Cursor cur = c.getContentResolver().query(Telephony.Sms.CONTENT_URI,
                new String[]{"MAX(" + Telephony.Sms._ID + ")"}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getLong(0);
        } catch (Exception ignored) {
        }
        return 0L;
    }

    private static String smsType(int type) {
        switch (type) {
            case Telephony.Sms.MESSAGE_TYPE_INBOX:
                return "واردة (Inbox)";
            case Telephony.Sms.MESSAGE_TYPE_SENT:
                return "صادرة (Sent)";
            case Telephony.Sms.MESSAGE_TYPE_DRAFT:
                return "مسودة (Draft)";
            case Telephony.Sms.MESSAGE_TYPE_OUTBOX:
                return "صادرة (Outgoing)";
            case Telephony.Sms.MESSAGE_TYPE_FAILED:
                return "فاشلة (Failed)";
            case Telephony.Sms.MESSAGE_TYPE_QUEUED:
                return "في الانتظار (Queued)";
            default:
                return "أخرى (" + type + ")";
        }
    }

    /* ------------------------------- call log ------------------------------ */

    public static List<Call> calls(Context c, int limit) {
        List<Call> out = new ArrayList<>();
        try (Cursor cur = c.getContentResolver().query(CallLog.Calls.CONTENT_URI,
                new String[]{CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME,
                        CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION},
                null, null, CallLog.Calls.DATE + " DESC")) {
            if (cur != null) {
                while (cur.moveToNext() && out.size() < limit) {
                    Call call = new Call();
                    call.id = cur.getLong(0);
                    call.number = nz(cur.getString(1));
                    call.name = nz(cur.getString(2));
                    call.type = callType(cur.getInt(3));
                    call.date = cur.getLong(4);
                    call.duration = cur.getLong(5);
                    out.add(call);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static long callMaxId(Context c) {
        try (Cursor cur = c.getContentResolver().query(CallLog.Calls.CONTENT_URI,
                new String[]{"MAX(" + CallLog.Calls._ID + ")"}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getLong(0);
        } catch (Exception ignored) {
        }
        return 0L;
    }

    private static String callType(int type) {
        switch (type) {
            case CallLog.Calls.INCOMING_TYPE:
                return "واردة (Incoming)";
            case CallLog.Calls.OUTGOING_TYPE:
                return "صادرة (Outgoing)";
            case CallLog.Calls.MISSED_TYPE:
                return "لم يرد عليها (Missed)";
            case CallLog.Calls.REJECTED_TYPE:
                return "مرفوضة (Rejected)";
            case CallLog.Calls.BLOCKED_TYPE:
                return "محظورة (Blocked)";
            case CallLog.Calls.VOICEMAIL_TYPE:
                return "صوتية (Voicemail)";
            default:
                return "غير معروف (" + type + ")";
        }
    }

    /* ----------------------------- installed apps -------------------------- */

    public static List<App> apps(Context c) {
        List<App> out = new ArrayList<>();
        try {
            for (android.content.pm.PackageInfo pi : c.getPackageManager().getInstalledPackages(0)) {
                App a = new App();
                a.pkg = pi.packageName;
                a.version = pi.versionName == null ? "" : pi.versionName;
                try {
                    a.label = String.valueOf(c.getPackageManager().getApplicationLabel(pi.applicationInfo));
                } catch (Exception e) {
                    a.label = pi.packageName;
                }
                out.add(a);
            }
        } catch (Exception ignored) {
        }
        Collections.sort(out, new Comparator<App>() {
            @Override
            public int compare(App x, App y) {
                return x.label.compareToIgnoreCase(y.label);
            }
        });
        return out;
    }

    public static String appsHash(List<App> list) {
        StringBuilder sb = new StringBuilder();
        for (App a : list) sb.append(a.pkg).append(':').append(a.version).append(';');
        return String.valueOf(sb.toString().hashCode());
    }

    /* -------------------------------- media -------------------------------- */

    public static List<Media> photos(Context c, int count) {
        List<Media> out = new ArrayList<>();
        try (Cursor cur = c.getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME,
                        MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.SIZE,
                        MediaStore.Images.Media.DATE_ADDED},
                null, null, MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            if (cur != null) {
                while (cur.moveToNext() && out.size() < count) {
                    Media m = new Media();
                    m.id = cur.getLong(0);
                    m.name = nz(cur.getString(1));
                    m.mime = nz(cur.getString(2));
                    m.size = cur.getLong(3);
                    m.date = cur.getLong(4) * 1000L;
                    m.uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, m.id);
                    out.add(m);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static List<Media> videos(Context c, int count) {
        List<Media> out = new ArrayList<>();
        try (Cursor cur = c.getContentResolver().query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
                        MediaStore.Video.Media.MIME_TYPE, MediaStore.Video.Media.SIZE,
                        MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.DURATION},
                null, null, MediaStore.Video.Media.DATE_ADDED + " DESC")) {
            if (cur != null) {
                while (cur.moveToNext() && out.size() < count) {
                    Media m = new Media();
                    m.id = cur.getLong(0);
                    m.name = nz(cur.getString(1));
                    m.mime = nz(cur.getString(2));
                    m.size = cur.getLong(3);
                    m.date = cur.getLong(4) * 1000L;
                    m.durationMs = cur.getLong(5);
                    m.uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, m.id);
                    out.add(m);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static byte[] readBytes(Context c, Uri uri, long maxBytes) {
        InputStream in = null;
        try {
            in = c.getContentResolver().openInputStream(uri);
            if (in == null) return null;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (maxBytes > 0 && total > maxBytes) return null;
                bo.write(buf, 0, n);
            }
            return bo.toByteArray();
        } catch (Exception e) {
            return null;
        } finally {
            try {
                if (in != null) in.close();
            } catch (Exception ignored) {
            }
        }
    }

    public static byte[] bitmapToJpeg(Bitmap b, int quality) {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, quality, bo);
        return bo.toByteArray();
    }

    /* ---------------------------- file system ------------------------------ */

    public static DirListing listDir(String path) {
        DirListing res = new DirListing();
        File dir = new File(path == null || path.trim().isEmpty() ? "/sdcard" : path);
        res.path = dir.getAbsolutePath();
        File parent = dir.getParentFile();
        res.parent = parent == null ? "" : parent.getAbsolutePath();
        File[] children = dir.listFiles();
        res.readable = children != null;
        if (children != null) {
            Arrays.sort(children, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return a.getName().compareToIgnoreCase(b.getName());
                }
            });
            for (File f : children) {
                if (f.isDirectory()) res.dirs.add(f);
                else res.files.add(f);
            }
        }
        return res;
    }

    public static byte[] readFile(File f, long maxBytes) {
        if (f == null || !f.exists() || !f.isFile()) return null;
        if (maxBytes > 0 && f.length() > maxBytes) return null;
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        } catch (Exception e) {
            return null;
        } finally {
            try {
                if (in != null) in.close();
            } catch (Exception ignored) {
            }
        }
    }

    public static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024));
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }

    public static String formatDate(long millis) {
        if (millis <= 0) return "غير محدد";
        return DATE.format(new Date(millis));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
