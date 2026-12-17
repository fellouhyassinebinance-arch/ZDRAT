package com.ziad.apkmerge;

/**
 * Which build is running, and which merge engine it actually loaded.
 *
 * The engine stamp comes from a constant that exists only in the current
 * writer, read back through reflection at runtime: if an older copy of the
 * writer ever ends up in an apk again, the stamp reads "missing" instead of
 * quietly pretending to be the new one.
 */
public final class Build {

    public static final String VERSION = "1.67";
    public static final String BUILD_ID = "1.67.gate02";

    private static String engine;

    public static synchronized String engine() {
        if (engine != null) return engine;
        try {
            Class<?> c = Class.forName("com.ziad.apkmerge.ZipBuilder");
            Object v = c.getField("IMPL").get(null);
            engine = String.valueOf(v);
        } catch (Throwable t) {
            engine = "missing(" + t.getClass().getSimpleName() + ")";
        }
        return engine;
    }

    /** one line that identifies this build and the writer behind it */
    public static String tag() {
        return "v" + VERSION + " build " + BUILD_ID + " engine " + engine();
    }

    private Build() {
    }
}
