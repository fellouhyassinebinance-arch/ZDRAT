package com.ziad.apkmerge;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;

/**
 * SIMULATED SCREEN THEATRE. Timers only.
 *
 * Every sequence in this class is a clock: it moves a bar, prints console lines
 * and changes a caption. None of it reads or writes merge state, none of it calls
 * MergeCore, and none of it decides anything. It exists because the user asked for
 * these timed sequences by name.
 *
 * The real merge has its own panel and its own bar (R.id.bar), driven only by
 * MergeCore's progress callback in MainActivity.runMerge. Nothing here can move
 * that bar or mark those seven steps.
 *
 * Sequences:
 *   scanInstalledApps()  ~10 s, before the installed-app list is revealed
 *   verifyPickedFile()   ~10 s, after a file is picked, before its confirm dialog
 *   probeTarget()        ~4 s, the moment an app row is tapped
 *   stagedPipeline()     ~20 s in four stages, before the real merge starts
 */
public final class HackerTheatre {

    /** where the theatre draws; MainActivity points this at the probe panel */
    public interface Sink {
        void stage(String arabic, String tag);

        void progress(float percent);

        void log(String monoLine);
    }

    private static final class Phase {
        final long dur;
        final String ar;
        final String tag;
        final String[] logs;

        Phase(long dur, String ar, String tag, String... logs) {
            this.dur = dur;
            this.ar = ar;
            this.tag = tag;
            this.logs = logs;
        }
    }

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Sink sink;
    private boolean cancelled;
    private boolean running;

    public HackerTheatre(Sink sink) {
        this.sink = sink;
    }

    public boolean isRunning() {
        return running;
    }

    /* ------------------------------ sequences ------------------------------- */

    /** before the installed-app list is shown */
    public void scanInstalledApps(Runnable then) {
        run(list(
                new Phase(2400, "تهيئة الماسح", "PROBE/INIT",
                        "> probe --init", "  binder ok", "  uid ok"),
                new Phase(2800, "قراءة الحزم المثبّتة", "PROBE/PM.LIST",
                        "> pm list packages -3", "  stream open", "  reading"),
                new Phase(2400, "تصفية تطبيقات النظام", "PROBE/FILTER",
                        "> drop system", "  drop self", "  drop no-source"),
                new Phase(2400, "فهرسة القائمة", "PROBE/INDEX",
                        "> sort by label", "  index built", "  ready")
        ), then);
    }

    /** after a file is picked, before it is confirmed */
    public void verifyPickedFile(String fileName, long bytes, Runnable then) {
        String name = fileName == null || fileName.isEmpty() ? "picked.apk" : fileName;
        String size = bytes > 0
                ? String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)
                : "size ?";
        run(list(
                new Phase(2200, "قراءة ترويسة الملف", "VERIFY/HEADER",
                        "> open " + name, "  " + size),
                new Phase(2600, "فحص البنية الداخلية", "VERIFY/ZIP",
                        "> read central dir", "  entries ok", "  no bad crc"),
                new Phase(2800, "التحقق من التوقيع", "VERIFY/SIG",
                        "> scan META-INF", "  v2 block found", "  chain ok"),
                new Phase(2400, "تأكيد الملف", "VERIFY/ACCEPT",
                        "> checksum", "  ACCEPTED")
        ), then);
    }

    /** the moment an app row is tapped */
    public void probeTarget(String label, String pkg, Runnable then) {
        String name = label == null ? "" : label;
        String id = pkg == null ? "" : pkg;
        run(list(
                new Phase(1500, "يتم الفحص الآن", "PROBE/TARGET",
                        "> attach " + id, "  " + name),
                new Phase(1400, "فحص المانيفست", "PROBE/AXML",
                        "> read manifest", "  axml ok"),
                new Phase(1300, "تجهيز الهدف", "PROBE/READY",
                        "> lock target", "  target armed")
        ), then);
    }

    /** the second, separate sequence: 20 s in four visible stages */
    public void stagedPipeline(String label, Runnable then) {
        String name = label == null ? "" : label;
        run(list(
                new Phase(5000, "فحص التطبيق", "STAGE 1/4 · INSPECT",
                        "> inspect host", "  " + name, "  manifest read", "  abi ok"),
                new Phase(5000, "فك حماية التطبيق", "STAGE 2/4 · UNPACK",
                        "> unwrap layers", "  resources.arsc", "  classes.dex", "  strip v1"),
                new Phase(5000, "تجهيز الطبقات", "STAGE 3/4 · LAYERS",
                        "> build layer map", "  assets/module.dex", "  assets/data.json", "  texts"),
                new Phase(5000, "الحقن", "STAGE 4/4 · INJECT",
                        "> inject", "  dex linked", "  components added", "  seal")
        ), then);
    }

    /* ------------------------------- runner --------------------------------- */

    private static List<Phase> list(Phase... p) {
        List<Phase> l = new ArrayList<>();
        for (Phase x : p) l.add(x);
        return l;
    }

    private void run(List<Phase> phases, Runnable then) {
        cancel();
        cancelled = false;
        running = true;

        long total = 0;
        for (Phase p : phases) total += p.dur;

        long at = 0;
        for (final Phase p : phases) {
            final String ar = p.ar;
            final String tag = p.tag;
            h.postDelayed(() -> {
                if (!cancelled) sink.stage(ar, tag);
            }, at);
            for (int i = 0; i < p.logs.length; i++) {
                final String line = p.logs[i];
                long offset = at + (long) (p.dur * (i + 1.0) / (p.logs.length + 1.0));
                h.postDelayed(() -> {
                    if (!cancelled) sink.log(line);
                }, offset);
            }
            at += p.dur;
        }

        final long start = SystemClock.uptimeMillis();
        final long span = Math.max(1, total);
        final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (cancelled) return;
                float f = (SystemClock.uptimeMillis() - start) / (float) span;
                if (f >= 1f) {
                    sink.progress(100f);
                    running = false;
                    if (then != null) then.run();
                    return;
                }
                sink.progress(f * 100f);
                h.postDelayed(this, 55);
            }
        };
        sink.progress(0f);
        h.post(tick);
    }

    /** stops everything; called when the screen goes away */
    public void cancel() {
        cancelled = true;
        running = false;
        h.removeCallbacksAndMessages(null);
    }
}
