package com.ziad.apkmerge;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The APK browser, drawn inside the main window instead of a second screen.
 *
 * It used to be its own activity, opened with startActivityForResult. On some
 * phones that launch did not resolve, the caller fell back to the system file
 * picker, and the app left itself. Here there is no intent and no activity
 * result at all: the browser is a view in this window, so choosing the target
 * APK cannot open anything outside ZDRAT.
 *
 * It only chooses. The copy into the work folder, the checks, the merge and the
 * signing are the same code as before.
 */
final class ApkBrowser {

    interface Listener {
        void onPick(File file);

        void onClose();
    }

    private static final int REQ_STORAGE = 7101;

    private static final int SORT_NAME = 0;
    private static final int SORT_DATE = 1;
    private static final int SORT_SIZE = 2;

    private final Activity act;
    private final ViewGroup host;
    private final View root;
    private final ListView list;
    private final TextView crumb;
    private final TextView status;
    private final TextView grant;
    private final View statusCard;
    private final BaseAdapter adapter;

    private final List<File> items = new ArrayList<>();
    private final SimpleDateFormat dateFormat =
            new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);

    private File dir;
    private int sort = SORT_NAME;
    private boolean askedStorage;
    private Listener listener;

    ApkBrowser(Activity act, ViewGroup host) {
        this.act = act;
        this.host = host;
        root = LayoutInflater.from(act).inflate(R.layout.activity_browser, host, false);
        host.addView(root);

        list = root.findViewById(R.id.browser_list);
        crumb = root.findViewById(R.id.browser_crumb);
        status = root.findViewById(R.id.browser_status);
        grant = root.findViewById(R.id.browser_grant);
        statusCard = root.findViewById(R.id.browser_status_card);

        root.findViewById(R.id.browser_back).setOnClickListener(v -> close());
        root.findViewById(R.id.browser_up).setOnClickListener(v -> up());
        root.findViewById(R.id.sort_name).setOnClickListener(v -> setSort(SORT_NAME));
        root.findViewById(R.id.sort_date).setOnClickListener(v -> setSort(SORT_DATE));
        root.findViewById(R.id.sort_size).setOnClickListener(v -> setSort(SORT_SIZE));
        grant.setOnClickListener(v -> askAccess());

        adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return items.size();
            }

            @Override
            public Object getItem(int position) {
                return items.get(position);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convert, ViewGroup parent) {
                return rowView(items.get(position), convert);
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> onItem(position));

        host.setVisibility(View.GONE);
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    boolean isOpen() {
        return host.getVisibility() == View.VISIBLE;
    }

    void open() {
        try {
            dir = startDir();
            setSort(sort);
            host.setVisibility(View.VISIBLE);
            load();
        } catch (Throwable t) {
            MainActivity.say(act, "تعذّر فتح المتصفح: " + MainActivity.describe(t));
        }
    }

    void close() {
        host.setVisibility(View.GONE);
        if (listener != null) listener.onClose();
    }

    /** the system back key while the browser is on screen */
    boolean onBack() {
        if (!isOpen()) return false;
        File parent = dir == null ? null : dir.getParentFile();
        if (parent != null) {
            dir = parent;
            load();
        } else {
            close();
        }
        return true;
    }

    /** coming back from the system settings page that grants storage */
    void onResume() {
        if (!isOpen()) return;
        if (dir == null) dir = startDir();
        load();
    }

    void onPermissionsResult(int code) {
        if (code != REQ_STORAGE) return;
        if (dir == null) dir = startDir();
        load();
    }

    /* ------------------------------ storage -------------------------------- */

    private boolean hasAccess() {
        try {
            if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
            return act.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** internal storage first, then Downloads, then whatever exists */
    private File startDir() {
        File ext = Environment.getExternalStorageDirectory();
        if (hasAccess() && ext != null && ext.isDirectory()) return ext;
        File downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        if (hasAccess() && downloads != null && downloads.isDirectory()) return downloads;
        return ext;
    }

    private void askAccess() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + act.getPackageName()));
                act.startActivity(i);
                return;
            }
            /* Android 8-9: a permission the user denied for good cannot be asked again,
               so the button goes to the app's own settings page instead of doing nothing */
            if (askedStorage
                    && !act.shouldShowRequestPermissionRationale(Manifest.permission.READ_EXTERNAL_STORAGE)) {
                act.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + act.getPackageName())));
                return;
            }
            askedStorage = true;
            act.requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_STORAGE);
        } catch (Throwable t) {
            try {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + act.getPackageName()));
                act.startActivity(i);
            } catch (Throwable t2) {
                Toast.makeText(act, "تعذّر فتح إعدادات الصلاحيات", Toast.LENGTH_LONG).show();
            }
        }
    }

    /* ------------------------------- listing ------------------------------- */

    private void load() {
        items.clear();
        if (dir == null) {
            crumb.setText("");
            showStatus("لا يوجد تخزين قابل للقراءة على هذا الجهاز.", false);
            adapter.notifyDataSetChanged();
            return;
        }
        crumb.setText(crumbText());
        if (!hasAccess()) {
            showStatus("لم يُمنح إذن التخزين بعد، ولا يمكن قراءة المجلدات أو عرض الملفات بدونه. "
                    + "اضغط الزر أدناه لمنحه من شاشة النظام.", true);
            adapter.notifyDataSetChanged();
            return;
        }
        File[] all;
        try {
            all = dir.listFiles();
        } catch (Throwable t) {
            all = null;
        }
        if (all == null) {
            showStatus("هذا المجلد غير قابل للقراءة الآن: النظام لم يسمح بقراءته. "
                    + "اختر مجلداً آخر من زر الأعلى.", true);
            adapter.notifyDataSetChanged();
            return;
        }
        for (File f : all) {
            if (f == null) continue;
            String name = f.getName();
            if (name.startsWith(".")) continue;
            if (f.isDirectory()) {
                items.add(f);
            } else if (f.isFile() && (isApk(name) || BundleConverter.isBundle(name))) {
                items.add(f);
            }
        }
        sortItems();
        adapter.notifyDataSetChanged();
        if (items.isEmpty()) {
            showStatus("لا توجد مجلدات أو ملفات APK في هذا المجلد.", false);
        } else {
            hideStatus();
        }
    }

    private static boolean isApk(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(".apk");
    }

    private void sortItems() {
        Comparator<File> by;
        if (sort == SORT_DATE) {
            by = (a, b) -> Long.compare(b.lastModified(), a.lastModified());
        } else if (sort == SORT_SIZE) {
            by = (a, b) -> Long.compare(b.length(), a.length());
        } else {
            by = (a, b) -> a.getName().compareToIgnoreCase(b.getName());
        }
        /* folders always first, then the chosen order */
        Collections.sort(items, (a, b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            return by.compare(a, b);
        });
    }

    private void setSort(int mode) {
        sort = mode;
        sortItems();
        if (adapter != null) adapter.notifyDataSetChanged();
        chip(R.id.sort_name, mode == SORT_NAME);
        chip(R.id.sort_date, mode == SORT_DATE);
        chip(R.id.sort_size, mode == SORT_SIZE);
    }

    private void chip(int id, boolean on) {
        View v = root.findViewById(id);
        if (v != null) v.setAlpha(on ? 1f : 0.55f);
    }

    private String crumbText() {
        String base = "التخزين الداخلي";
        try {
            String ext = Environment.getExternalStorageDirectory().getAbsolutePath();
            String here = dir.getAbsolutePath();
            if (here.equals(ext)) return base;
            if (here.startsWith(ext)) {
                String rel = here.substring(ext.length());
                return base + (rel.startsWith("/") ? rel : "/" + rel);
            }
        } catch (Throwable ignored) {
        }
        return dir.getAbsolutePath();
    }

    private void up() {
        File parent = dir == null ? null : dir.getParentFile();
        if (parent == null) {
            close();
            return;
        }
        dir = parent;
        load();
    }

    private void onItem(int position) {
        if (position < 0 || position >= items.size()) return;
        File f = items.get(position);
        if (f.isDirectory()) {
            if (!hasAccess()) {
                load();
                return;
            }
            dir = f;
            load();
            return;
        }
        host.setVisibility(View.GONE);
        if (listener != null) listener.onPick(f);
    }

    /* -------------------------------- views -------------------------------- */

    private View rowView(File f, View convert) {
        LinearLayout row;
        TextView name;
        TextView meta;
        if (convert instanceof LinearLayout) {
            row = (LinearLayout) convert;
            name = (TextView) row.getChildAt(0);
            meta = (TextView) row.getChildAt(1);
        } else {
            row = new LinearLayout(act);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(10), dp(11), dp(10), dp(11));

            name = new TextView(act);
            name.setTypeface(android.graphics.Typeface.MONOSPACE);
            name.setTextSize(12.5f);
            name.setTextDirection(View.TEXT_DIRECTION_LTR);
            row.addView(name);

            meta = new TextView(act);
            meta.setTypeface(android.graphics.Typeface.MONOSPACE);
            meta.setTextSize(10f);
            meta.setPadding(0, dp(3), 0, 0);
            meta.setTextDirection(View.TEXT_DIRECTION_LTR);
            row.addView(meta);
        }

        if (f.isDirectory()) {
            name.setText("▸  " + f.getName());
            name.setTextColor(act.getColor(R.color.cyan));
            meta.setText("مجلد");
            meta.setTextColor(act.getColor(R.color.text_faint));
        } else if (BundleConverter.isBundle(f.getName())) {
            name.setText("▣  " + f.getName());
            name.setTextColor(act.getColor(R.color.amber));
            meta.setText("حزمة · " + humanSize(f.length()) + "  ·  "
                    + dateFormat.format(new Date(f.lastModified())));
            meta.setTextColor(act.getColor(R.color.text_dim));
            return row;
        } else {
            name.setText("◆  " + f.getName());
            name.setTextColor(act.getColor(R.color.text));
            meta.setText(humanSize(f.length()) + "  ·  " + dateFormat.format(new Date(f.lastModified())));
            meta.setTextColor(act.getColor(R.color.text_dim));
        }
        return row;
    }

    private void showStatus(String message, boolean withButton) {
        statusCard.setVisibility(View.VISIBLE);
        list.setVisibility(View.GONE);
        status.setText(message);
        grant.setVisibility(withButton ? View.VISIBLE : View.GONE);
    }

    private void hideStatus() {
        statusCard.setVisibility(View.GONE);
        list.setVisibility(View.VISIBLE);
    }

    private int dp(int v) {
        return (int) (v * act.getResources().getDisplayMetrics().density + 0.5f);
    }

    static String humanSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }
}
