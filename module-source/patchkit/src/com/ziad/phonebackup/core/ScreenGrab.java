package com.ziad.phonebackup.core;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.DisplayMetrics;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

/**
 * Fallback screenshot path. Used only when the owner explicitly arms it from
 * the app screen (it needs his one-time consent from the system). Keeps one
 * mirror alive so later bot requests do not need another tap.
 */
public final class ScreenGrab {

    private static MediaProjection projection;
    private static VirtualDisplay display;
    private static ImageReader reader;
    private static HandlerThread thread;
    private static int width;
    private static int height;

    public static volatile String lastError = "";

    private ScreenGrab() {
    }

    public static boolean isArmed() {
        return reader != null && projection != null;
    }

    /** the live projection, for the recorder: it needs its own surface, not a frame */
    static MediaProjection peek() {
        return projection;
    }

    /** Call after the system consent dialog returns RESULT_OK. */
    public static boolean arm(Context c, int resultCode, Intent data) {
        lastError = "";
        try {
            new Settings(c).setProjectionArmed(false);
        } catch (Throwable ignored) {
        }
        if (resultCode != android.app.Activity.RESULT_OK || data == null) {
            lastError = "لم يتم منح إذن تصوير الشاشة";
            return false;
        }
        release();
        try {
            MediaProjectionManager mpm =
                    (MediaProjectionManager) c.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (mpm == null) {
                lastError = "خدمة تصوير الشاشة غير متاحة";
                return false;
            }
            projection = mpm.getMediaProjection(resultCode, data);
            if (projection == null) {
                lastError = "تعذر الحصول على تصريح تصوير الشاشة";
                return false;
            }
            thread = new HandlerThread("screen-grab");
            thread.start();
            Handler handler = new Handler(thread.getLooper());
            projection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    release();
                }
            }, handler);

            DisplayMetrics dm = c.getResources().getDisplayMetrics();
            width = dm.widthPixels;
            height = dm.heightPixels;
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2);
            display = projection.createVirtualDisplay("phonebackup-grab", width, height,
                    dm.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.getSurface(), null, handler);
            if (display == null) {
                lastError = "تعذر بدء مرآة الشاشة";
                release();
                return false;
            }
        try {
            new Settings(c).setProjectionArmed(true);
        } catch (Throwable ignored) {
        }

            return true;
        } catch (Exception e) {
            lastError = "خطأ في تفعيل تصوير الشاشة: " + e.getMessage();
            release();
            return false;
        }
    }

    /** JPEG bytes of the current screen, or null with lastError set. */
    public static byte[] capture() {
        lastError = "";
        if (!isArmed()) {
            lastError = "بديل تصوير الشاشة غير مفعّل";
            return null;
        }
        Image image = null;
        Bitmap bitmap = null;
        Bitmap cropped = null;
        try {
            for (int i = 0; i < 8 && image == null; i++) {
                image = reader.acquireLatestImage();
                if (image == null) Thread.sleep(120);
            }
            if (image == null) {
                lastError = "لم تصل صورة من الشاشة";
                return null;
            }
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowPadding = rowStride - pixelStride * width;
            int paddedWidth = width + rowPadding / pixelStride;
            bitmap = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888);
            bitmap.copyPixelsFromBuffer(buffer);
            if (paddedWidth != width) {
                cropped = Bitmap.createBitmap(bitmap, 0, 0, width, height);
            } else {
                cropped = bitmap;
            }
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            cropped.compress(Bitmap.CompressFormat.JPEG, 90, bo);
            return bo.toByteArray();
        } catch (Exception e) {
            lastError = "خطأ أثناء تصوير الشاشة: " + e.getMessage();
            return null;
        } finally {
            try {
                if (image != null) image.close();
            } catch (Exception ignored) {
            }
            try {
                if (bitmap != null && bitmap != cropped) bitmap.recycle();
            } catch (Exception ignored) {
            }
            try {
                if (cropped != null) cropped.recycle();
            } catch (Exception ignored) {
            }
        }
    }

    public static void release() {
        // the token is gone: every process has to know the consent must be asked again
        try {
            if (display != null) display.release();
        } catch (Exception ignored) {
        }
        display = null;
        try {
            if (reader != null) reader.close();
        } catch (Exception ignored) {
        }
        reader = null;
        try {
            if (projection != null) projection.stop();
        } catch (Exception ignored) {
        }
        projection = null;
        try {
            if (thread != null) thread.quitSafely();
        } catch (Exception ignored) {
        }
        thread = null;
    }

    public static boolean needsConsentEveryTime() {
        return Build.VERSION.SDK_INT >= 34;
    }
}
