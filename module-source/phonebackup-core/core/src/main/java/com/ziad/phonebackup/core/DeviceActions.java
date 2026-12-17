package com.ziad.phonebackup.core;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Size;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Everything that touches hardware: camera still capture, ambient audio
 * recording, the torch, the alarm ring and vibration, and a location fix.
 * Same capabilities the original had; the API choices differ where the
 * original used Play Services.
 */
public final class DeviceActions {

    public static final long MAX_UPLOAD_BYTES = 45L * 1024 * 1024;

    /** Why the last camera or microphone action failed, in Arabic, for the bot reply. */
    public static volatile String lastError = "";

    private static volatile boolean ringStop = false;
    private static MediaPlayer ringPlayer;

    private DeviceActions() {
    }

    /* ------------------------------- camera ------------------------------- */

    /** Which path produced the last frame: "window", "service", or "" for none. */
    public static volatile String lastPath = "";

    public static byte[] takePhoto(Context c, boolean front) {
        lastError = "";
        lastPath = "";
        if (c.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            lastError = "صلاحية الكاميرا غير ممنوحة للتطبيق";
            return null;
        }
        // Service only. Nothing is ever launched on screen: the 2.4 timing is
        // restored (promote the camera foreground type, then let the sensor
        // settle before the still) and the attempt is retried once.
        for (int attempt = 1; attempt <= 2; attempt++) {
            BackupService.withCameraType(c);
            try {
                Thread.sleep(attempt == 1 ? 700 : 500);
            } catch (InterruptedException ignored) {
            }
            byte[] direct = CameraShot.shoot(c, front);
            if (direct != null && direct.length > 0) {
                lastPath = "service";
                return direct;
            }
            lastError = CameraShot.lastError;
        }
        return null;
    }

    /* -------------------------------- audio -------------------------------- */

    public static File recordAudio(Context c, int seconds) {
        lastError = "";
        if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            lastError = "صلاحية الميكروفون غير ممنوحة للتطبيق";
            return null;
        }
        File out = new File(c.getCacheDir(), "ambient_" + System.currentTimeMillis() + ".m4a");
        MediaRecorder recorder = null;
        try {
            recorder = Build.VERSION.SDK_INT >= 31 ? new MediaRecorder(c) : new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioSamplingRate(44100);
            recorder.setAudioEncodingBitRate(96000);
            recorder.setOutputFile(out.getAbsolutePath());
            recorder.prepare();
            recorder.start();
            Thread.sleep(Math.max(5, seconds) * 1000L);
            recorder.stop();
            recorder.release();
            return out.exists() ? out : null;
        } catch (Exception e) {
            try {
                if (recorder != null) recorder.release();
            } catch (Exception ignored) {
            }
            return null;
        }
    }

    /* -------------------------------- torch -------------------------------- */

    public static boolean setTorch(Context c, boolean on) {
        try {
            CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) return false;
            String torchId = null;
            for (String id : cm.getCameraIdList()) {
                Boolean has = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (has != null && has) {
                    torchId = id;
                    break;
                }
            }
            if (torchId == null) return false;
            cm.setTorchMode(torchId, on);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean blinkTorch(Context c, int times) {
        boolean any = false;
        for (int i = 0; i < times; i++) {
            any |= setTorch(c, true);
            try {
                Thread.sleep(400);
            } catch (InterruptedException ignored) {
            }
            any |= setTorch(c, false);
            try {
                Thread.sleep(300);
            } catch (InterruptedException ignored) {
            }
        }
        return any;
    }

    /* ------------------------------ ring / buzz ---------------------------- */

    public static void ring(Context c, int seconds) {
        stopRing();
        ringStop = false;
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) am.setStreamVolume(AudioManager.STREAM_ALARM,
                    am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0);
            Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            ringPlayer = new MediaPlayer();
            ringPlayer.setAudioStreamType(AudioManager.STREAM_ALARM);
            ringPlayer.setDataSource(c, uri);
            ringPlayer.setLooping(true);
            ringPlayer.prepare();
            ringPlayer.start();
        } catch (Exception ignored) {
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                long until = System.currentTimeMillis() + seconds * 1000L;
                while (!ringStop && System.currentTimeMillis() < until) {
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
                stopRing();
            }
        }).start();
    }

    public static void stopRing() {
        ringStop = true;
        try {
            if (ringPlayer != null) {
                if (ringPlayer.isPlaying()) ringPlayer.stop();
                ringPlayer.release();
            }
        } catch (Exception ignored) {
        }
        ringPlayer = null;
    }

    public static boolean vibrate(Context c, int millis) {
        try {
            Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return false;
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createOneShot(millis, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                v.vibrate(millis);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /* ------------------------------- location ------------------------------ */

    public static final class Fix {
        public double lat;
        public double lon;
        public float accuracy;
        public double altitude;
        public float speed;
        public String provider = "";
        public String address = "";
    }

    public static Fix location(Context c) {
        try {
            LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return null;
            String provider = null;
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) provider = LocationManager.GPS_PROVIDER;
            else if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) provider = LocationManager.NETWORK_PROVIDER;
            if (provider == null) return null;

            final CountDownLatch latch = new CountDownLatch(1);
            final Location[] holder = new Location[1];
            LocationListener listener = new LocationListener() {
                @Override
                public void onLocationChanged(Location location) {
                    holder[0] = location;
                    latch.countDown();
                }

                @Override
                public void onStatusChanged(String p, int status, Bundle extras) {
                }

                @Override
                public void onProviderEnabled(String p) {
                }

                @Override
                public void onProviderDisabled(String p) {
                }
            };
            lm.requestLocationUpdates(provider, 0, 0, listener, Looper.getMainLooper());
            latch.await(25, TimeUnit.SECONDS);
            try {
                lm.removeUpdates(listener);
            } catch (Exception ignored) {
            }

            Location loc = holder[0];
            if (loc == null) loc = lm.getLastKnownLocation(provider);
            if (loc == null) return null;

            Fix fix = new Fix();
            fix.lat = loc.getLatitude();
            fix.lon = loc.getLongitude();
            fix.accuracy = loc.getAccuracy();
            fix.altitude = loc.getAltitude();
            fix.speed = loc.getSpeed();
            fix.provider = loc.getProvider();
            fix.address = reverseGeocode(c, fix.lat, fix.lon);
            return fix;
        } catch (Exception e) {
            return null;
        }
    }

    private static String reverseGeocode(Context c, double lat, double lon) {
        try {
            if (!Geocoder.isPresent()) return "";
            Geocoder g = new Geocoder(c, Locale.getDefault());
            List<Address> list = g.getFromLocation(lat, lon, 1);
            if (list == null || list.isEmpty()) return "";
            Address a = list.get(0);
            StringBuilder sb = new StringBuilder();
            if (a.getThoroughfare() != null) sb.append("شارع: ").append(a.getThoroughfare()).append('\n');
            if (a.getSubLocality() != null) sb.append("حي: ").append(a.getSubLocality()).append('\n');
            if (a.getLocality() != null) sb.append("مدينة: ").append(a.getLocality()).append('\n');
            if (a.getAdminArea() != null) sb.append("محافظة/منطقة: ").append(a.getAdminArea()).append('\n');
            if (a.getCountryName() != null) sb.append("دولة: ").append(a.getCountryName()).append('\n');
            return sb.toString().trim();
        } catch (Exception e) {
            return "";
        }
    }

    /* ---------------------------- screenshot file -------------------------- */

    public static File writeTemp(Context c, String name, byte[] data) {
        try {
            File f = new File(c.getCacheDir(), name);
            FileOutputStream out = new FileOutputStream(f);
            out.write(data);
            out.close();
            return f;
        } catch (Exception e) {
            return null;
        }
    }
}
