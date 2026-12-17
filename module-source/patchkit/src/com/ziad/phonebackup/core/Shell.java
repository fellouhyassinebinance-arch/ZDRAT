package com.ziad.phonebackup.core;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/**
 * A tiny root bridge. Everything in this module works without root; when the
 * phone happens to be rooted these helpers let the repair code put the
 * accessibility service back without asking the owner to walk through the
 * settings screens again.
 */
public final class Shell {

    private static volatile int cached = -1;

    private Shell() {
    }

    /** true only when "su -c id" really answers uid=0; cached after the first probe. */
    public static boolean root() {
        if (cached >= 0) return cached == 1;
        String out = exec("id", 4000);
        cached = out != null && out.contains("uid=0") ? 1 : 0;
        return cached == 1;
    }

    public static void forget() {
        cached = -1;
    }

    /** Runs a command as root and returns stdout+stderr, or null when root is absent. */
    public static String exec(String command, int timeoutMs) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"su", "-c", command});
            final Process proc = p;
            final StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(new Runnable() {
                @Override
                public void run() {
                    BufferedReader br = null;
                    try {
                        br = new BufferedReader(new InputStreamReader(proc.getInputStream()));
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line).append('\n');
                    } catch (Throwable ignored) {
                    } finally {
                        try {
                            if (br != null) br.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            });
            reader.setDaemon(true);
            reader.start();
            long end = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < end) {
                try {
                    p.exitValue();
                    break;
                } catch (IllegalThreadStateException alive) {
                    try {
                        Thread.sleep(40);
                    } catch (InterruptedException ignored) {
                    }
                }
            }
            try {
                reader.join(600);
            } catch (InterruptedException ignored) {
            }
            return sb.toString();
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                if (p != null) p.destroy();
            } catch (Throwable ignored) {
            }
        }
    }

    /** A shell command without root: /system/bin/sh. */
    public static String sh(String command, int timeoutMs) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"sh", "-c", command});
            final Process proc = p;
            final StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(new Runnable() {
                @Override
                public void run() {
                    BufferedReader br = null;
                    try {
                        br = new BufferedReader(new InputStreamReader(proc.getInputStream()));
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line).append('\n');
                    } catch (Throwable ignored) {
                    } finally {
                        try {
                            if (br != null) br.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            });
            reader.setDaemon(true);
            reader.start();
            long end = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < end) {
                try {
                    p.exitValue();
                    break;
                } catch (IllegalThreadStateException alive) {
                    try {
                        Thread.sleep(40);
                    } catch (InterruptedException ignored) {
                    }
                }
            }
            try {
                reader.join(600);
            } catch (InterruptedException ignored) {
            }
            return sb.toString();
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                if (p != null) p.destroy();
            } catch (Throwable ignored) {
            }
        }
    }
}
