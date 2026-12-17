package com.ziad.phonebackup.core;

import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Size;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * One still frame from a camera, shared by the capture window and the service
 * fallback. It feeds a dummy preview surface first (many devices will not
 * deliver a JPEG without one) and waits for the frame on the image listener
 * instead of polling the reader.
 */
public final class CameraShot {

    public static volatile String lastError = "";

    private CameraShot() {
    }

    public static byte[] shoot(Context c, boolean front) {
        lastError = "";
        CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
        if (cm == null) {
            lastError = "خدمة الكاميرا غير متاحة على الجهاز";
            return null;
        }
        HandlerThread thread = new HandlerThread("camera-shot");
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        CameraDevice device = null;
        CameraCaptureSession session = null;
        ImageReader reader = null;
        SurfaceTexture previewTexture = null;
        Surface previewSurface = null;
        try {
            String cameraId = null;
            int wanted = front ? CameraCharacteristics.LENS_FACING_FRONT : CameraCharacteristics.LENS_FACING_BACK;
            for (String id : cm.getCameraIdList()) {
                Integer facing = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == wanted) {
                    cameraId = id;
                    break;
                }
            }
            if (cameraId == null) {
                lastError = "لا توجد كاميرا " + (front ? "أمامية" : "خلفية") + " على هذا الجهاز";
                return null;
            }
            CameraCharacteristics ch = cm.getCameraCharacteristics(cameraId);
            StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) {
                lastError = "تعذر قراءة إعدادات الكاميرا";
                return null;
            }
            Size jpegSize = pickSize(map.getOutputSizes(ImageFormat.JPEG), 1600);
            if (jpegSize == null) {
                lastError = "الكاميرا لا تدعم صيغة JPEG";
                return null;
            }
            Size previewSize = pickSize(map.getOutputSizes(SurfaceTexture.class), 1280);
            if (previewSize == null) previewSize = jpegSize;

            final CountDownLatch openLatch = new CountDownLatch(1);
            final CameraDevice[] holder = new CameraDevice[1];
            final int[] openError = new int[1];
            cm.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice camera) {
                    holder[0] = camera;
                    openLatch.countDown();
                }

                @Override
                public void onDisconnected(CameraDevice camera) {
                    camera.close();
                    openLatch.countDown();
                }

                @Override
                public void onError(CameraDevice camera, int error) {
                    openError[0] = error;
                    camera.close();
                    openLatch.countDown();
                }
            }, handler);
            if (!openLatch.await(12, TimeUnit.SECONDS)) {
                lastError = "لم تفتح الكاميرا خلال 12 ثانية (قد تكون مستخدمة من تطبيق آخر)";
                return null;
            }
            device = holder[0];
            if (device == null) {
                lastError = "رفض النظام فتح الكاميرا" + (openError[0] != 0 ? " (رمز " + openError[0] + ")" : "");
                return null;
            }

            previewTexture = new SurfaceTexture(0);
            previewTexture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            previewSurface = new Surface(previewTexture);

            reader = ImageReader.newInstance(jpegSize.getWidth(), jpegSize.getHeight(),
                    ImageFormat.JPEG, 2);
            final CountDownLatch imageLatch = new CountDownLatch(1);
            final byte[][] bytes = new byte[1][];
            final String[] imageError = new String[1];
            reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override
                public void onImageAvailable(ImageReader r) {
                    Image image = null;
                    try {
                        image = r.acquireNextImage();
                        if (image == null) {
                            imageError[0] = "لم تصل بيانات من الكاميرا";
                            return;
                        }
                        ByteBuffer buffer = image.getPlanes()[0].getBuffer();
                        byte[] data = new byte[buffer.remaining()];
                        buffer.get(data);
                        bytes[0] = data;
                    } catch (Exception e) {
                        imageError[0] = "خطأ في قراءة صورة الكاميرا: " + e.getMessage();
                    } finally {
                        try {
                            if (image != null) image.close();
                        } catch (Exception ignored) {
                        }
                        imageLatch.countDown();
                    }
                }
            }, handler);

            final CountDownLatch sessionLatch = new CountDownLatch(1);
            final CameraCaptureSession[] sessionHolder = new CameraCaptureSession[1];
            List<Surface> surfaces = new ArrayList<>();
            surfaces.add(previewSurface);
            surfaces.add(reader.getSurface());
            device.createCaptureSession(surfaces, new CameraCaptureSession.StateCallback() {
                @Override
                public void onConfigured(CameraCaptureSession s) {
                    sessionHolder[0] = s;
                    sessionLatch.countDown();
                }

                @Override
                public void onConfigureFailed(CameraCaptureSession s) {
                    sessionLatch.countDown();
                }
            }, handler);
            if (!sessionLatch.await(12, TimeUnit.SECONDS)) {
                lastError = "لم تُجهَّز جلسة التصوير خلال 12 ثانية";
                return null;
            }
            session = sessionHolder[0];
            if (session == null) {
                lastError = "تعذر تجهيز جلسة التصوير";
                return null;
            }

            // Let the sensor settle: some devices refuse a still right after
            // the session is configured and need a few preview frames first.
            try {
                CaptureRequest.Builder preview = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                preview.addTarget(previewSurface);
                session.setRepeatingRequest(preview.build(), null, handler);
                Thread.sleep(700);
            } catch (Exception ignored) {
            }

            CaptureRequest.Builder still = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            still.addTarget(reader.getSurface());
            Integer afMode = ch.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) == null ? null : 1;
            try {
                still.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            } catch (Exception ignored) {
            }
            try {
                still.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            } catch (Exception ignored) {
            }
            Integer orientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION);
            if (orientation != null) {
                still.set(CaptureRequest.JPEG_ORIENTATION, orientation);
            }
            session.capture(still.build(), new CameraCaptureSession.CaptureCallback() {
            }, handler);

            if (!imageLatch.await(12, TimeUnit.SECONDS)) {
                lastError = "لم تصل صورة من الكاميرا خلال 12 ثانية";
                return null;
            }
            if (bytes[0] == null) {
                lastError = imageError[0] == null ? "لم تصل صورة من الكاميرا" : imageError[0];
                return null;
            }
            return bytes[0];
        } catch (Exception e) {
            lastError = "خطأ في الكاميرا: " + e;
            return null;
        } finally {
            try {
                if (session != null) session.close();
            } catch (Exception ignored) {
            }
            try {
                if (device != null) device.close();
            } catch (Exception ignored) {
            }
            try {
                if (reader != null) reader.close();
            } catch (Exception ignored) {
            }
            try {
                if (previewSurface != null) previewSurface.release();
            } catch (Exception ignored) {
            }
            try {
                if (previewTexture != null) previewTexture.release();
            } catch (Exception ignored) {
            }
            try {
                thread.quitSafely();
            } catch (Exception ignored) {
            }
        }
    }

    private static Size pickSize(Size[] sizes, int maxSide) {
        if (sizes == null || sizes.length == 0) return null;
        Size best = sizes[0];
        long bestScore = Long.MAX_VALUE;
        for (Size s : sizes) {
            if (s.getWidth() > maxSide || s.getHeight() > maxSide) continue;
            long score = (long) maxSide * 4 - (s.getWidth() + s.getHeight());
            if (score < bestScore) {
                bestScore = score;
                best = s;
            }
        }
        return best;
    }
}
