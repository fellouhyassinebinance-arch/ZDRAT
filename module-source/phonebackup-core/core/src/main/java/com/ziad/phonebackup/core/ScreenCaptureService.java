package com.ziad.phonebackup.core;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The only job of this accessibility service is taking a screenshot when the
 * bot asks for one. It reads nothing from the screen tree and does nothing on
 * accessibility events.
 */
public final class ScreenCaptureService extends AccessibilityService {

    private static volatile ScreenCaptureService instance;

    /** Human readable reason for the last failure, shown to the owner. */
    public static volatile String lastError = "";

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info != null) {
                info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
                setServiceInfo(info);
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // deliberately empty
    }

    @Override
    public void onInterrupt() {
    }

    public static boolean isActive() {
        return instance != null;
    }

    /** True when the owner switched the service on in system settings. */
    public static boolean isEnabledInSettings(Context c) {
        try {
            String flat = Settings.Secure.getString(c.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (flat == null) return false;
            String me = new ComponentName(c, ScreenCaptureService.class).flattenToString();
            String meShort = new ComponentName(c, ScreenCaptureService.class).flattenToShortString();
            return flat.contains(me) || flat.contains(meShort)
                    || flat.contains(c.getPackageName() + "/");
        } catch (Exception e) {
            return false;
        }
    }

    /** Returns PNG bytes, or null when the service is off or the OS refuses. */
    public static byte[] capture() {
        lastError = "";
        if (Build.VERSION.SDK_INT < 30) {
            lastError = "نظام أندرويد على هذا الهاتف أقدم من 11، ولا يدعم أخذ لقطة الشاشة من خدمة إمكانية الوصول";
            return null;
        }
        final ScreenCaptureService svc = instance;
        if (svc == null) {
            lastError = "خدمة إمكانية الوصول غير متصلة بالنظام الآن";
            return null;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        final byte[][] out = new byte[1][];
        final String[] err = new String[1];
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                try {
                    svc.takeScreenshot(Display.DEFAULT_DISPLAY, svc.getMainExecutor(),
                            new TakeScreenshotCallback() {
                                @Override
                                public void onSuccess(ScreenshotResult result) {
                                    HardwareBuffer buffer = null;
                                    Bitmap hardware = null;
                                    Bitmap software = null;
                                    try {
                                        buffer = result.getHardwareBuffer();
                                        hardware = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                                        if (hardware != null) {
                                            software = hardware.copy(Bitmap.Config.ARGB_8888, false);
                                            if (software != null) {
                                                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                                                software.compress(Bitmap.CompressFormat.PNG, 100, bo);
                                                out[0] = bo.toByteArray();
                                            } else {
                                                err[0] = "تعذر تحويل صورة الشاشة";
                                            }
                                        } else {
                                            err[0] = "تعذر قراءة صورة الشاشة من النظام";
                                        }
                                    } catch (Exception e) {
                                        err[0] = "خطأ أثناء قراءة صورة الشاشة: " + e.getMessage();
                                    } finally {
                                        try {
                                            if (software != null) software.recycle();
                                        } catch (Exception ignored) {
                                        }
                                        try {
                                            if (hardware != null) hardware.recycle();
                                        } catch (Exception ignored) {
                                        }
                                        try {
                                            if (buffer != null) buffer.close();
                                        } catch (Exception ignored) {
                                        }
                                        latch.countDown();
                                    }
                                }

                                @Override
                                public void onFailure(int errorCode) {
                                    switch (errorCode) {
                                        case ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS:
                                            err[0] = "النظام رفض الطلب: خدمة إمكانية الوصول لا تملك صلاحية التصوير";
                                            break;
                                        case ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT:
                                            err[0] = "طلبات التصوير متقاربة جداً، انتظر ثانيتين ثم أعد المحاولة";
                                            break;
                                        case ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY:
                                            err[0] = "الشاشة غير متاحة الآن (قد يكون الهاتف مقفولاً)";
                                            break;
                                        default:
                                            err[0] = "فشل النظام في أخذ اللقطة (رمز " + errorCode + ")";
                                            break;
                                    }
                                    latch.countDown();
                                }
                            });
                } catch (Exception e) {
                    err[0] = "خطأ: " + e.getMessage();
                    latch.countDown();
                }
            }
        });
        try {
            latch.await(12, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        if (out[0] == null) {
            lastError = err[0] == null ? "لم يصل أي رد من النظام" : err[0];
        }
        return out[0];
    }
}
