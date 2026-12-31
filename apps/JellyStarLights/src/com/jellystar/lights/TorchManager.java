package com.jellystar.lights;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.quicksettings.TileService;
import android.util.Log;

import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class TorchManager {
    private static final String TAG = "JellyStarLights";
    private static final long TORCH_AUTO_OFF_MS = 10L * 60L * 1000L; // 10-min pocket safety guard
    private static final int TORCH_AUTO_OFF_REQ = 1001;
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArraySet<Listener> LISTENERS = new CopyOnWriteArraySet<>();

    private static CameraManager cameraManager;
    private static volatile boolean initialized = false;
    private static volatile String torchCameraId = "0";
    private static volatile boolean torchOn = false;
    private static volatile boolean torchAvailable = true;
    private static final CountDownLatch INIT_LATCH = new CountDownLatch(1);

    public interface Listener {
        void onTorchStateChanged(boolean on, boolean available);
    }

    public static void addListener(Context ctx, Listener l) {
        ensureInit(ctx);
        LISTENERS.add(l);
    }

    public static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    public static boolean isTorchOn(Context ctx) {
        ensureInit(ctx);
        return torchOn;
    }

    public static boolean isTorchAvailable(Context ctx) {
        ensureInit(ctx);
        return torchAvailable;
    }

    private static synchronized void ensureInit(Context ctx) {
        if (initialized) return;
        initialized = true;
        final Context app = ctx.getApplicationContext();
        torchOn = Prefs.isTorchOn(app);
        cameraManager = (CameraManager) app.getSystemService(Context.CAMERA_SERVICE);
        if (cameraManager == null) {
            INIT_LATCH.countDown();
            return;
        }
        EXEC.execute(() -> {
            try {
                for (String id : cameraManager.getCameraIdList()) {
                    CameraCharacteristics cc = cameraManager.getCameraCharacteristics(id);
                    Boolean hasFlash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                    Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                    if (Boolean.TRUE.equals(hasFlash)) {
                        torchCameraId = id;
                        if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                            break;
                        }
                    }
                }
                cameraManager.registerTorchCallback(new CameraManager.TorchCallback() {
                    @Override
                    public void onTorchModeChanged(String cameraId, boolean enabled) {
                        if (cameraId != null && cameraId.equals(torchCameraId)) {
                            torchOn = enabled;
                            torchAvailable = true;
                            Prefs.setTorchOn(app, enabled);
                            updateAutoOffAlarm(app, enabled);
                            notifyAllListeners(app);
                        }
                    }

                    @Override
                    public void onTorchModeUnavailable(String cameraId) {
                        if (cameraId != null && cameraId.equals(torchCameraId)) {
                            torchOn = false;
                            torchAvailable = false;
                            Prefs.setTorchOn(app, false);
                            updateAutoOffAlarm(app, false);
                            notifyAllListeners(app);
                        }
                    }
                }, MAIN);
            } catch (Exception e) {
                Log.e(TAG, "Torch init failed: " + e.getMessage());
            } finally {
                INIT_LATCH.countDown();
            }
        });
    }

    public static void setTorchAsync(Context ctx, boolean enable, Runnable done) {
        ensureInit(ctx);
        final Context app = ctx.getApplicationContext();
        EXEC.execute(() -> {
            try {
                INIT_LATCH.await(2, TimeUnit.SECONDS);
                if (cameraManager != null && torchCameraId != null) {
                    cameraManager.setTorchMode(torchCameraId, enable);
                    torchOn = enable;
                    torchAvailable = true;
                    Prefs.setTorchOn(app, enable);
                    updateAutoOffAlarm(app, enable);
                    notifyAllListeners(app);
                }
            } catch (Exception e) {
                Log.e(TAG, "setTorchMode failed: " + e.getMessage());
            } finally {
                if (done != null) MAIN.post(done);
            }
        });
    }

    public static void toggleAsync(Context ctx, Runnable done) {
        ensureInit(ctx);
        setTorchAsync(ctx, !torchOn, done);
    }

    private static void updateAutoOffAlarm(Context app, boolean enable) {
        try {
            AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent intent = new Intent(ToggleReceiver.ACTION_TORCH_OFF)
                .setComponent(new ComponentName(app, ToggleReceiver.class));
            PendingIntent pi = PendingIntent.getBroadcast(
                app, TORCH_AUTO_OFF_REQ, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            if (enable) {
                am.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + TORCH_AUTO_OFF_MS,
                    pi);
            } else {
                am.cancel(pi);
            }
        } catch (Exception e) {
            Log.e(TAG, "torch auto-off alarm err: " + e.getMessage());
        }
    }

    private static void notifyAllListeners(Context app) {
        try {
            TileService.requestListeningState(
                app, new ComponentName(app, TorchTileService.class));
        } catch (Exception ignored) {}
        final boolean on = torchOn;
        final boolean avail = torchAvailable;
        MAIN.post(() -> {
            for (Listener l : LISTENERS) {
                l.onTorchStateChanged(on, avail);
            }
        });
    }
}
