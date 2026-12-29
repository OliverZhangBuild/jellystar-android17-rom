package com.jellystar.lights;

import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.TileService;
import android.util.Log;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class LedBeltClient {
    private static final String TAG = "JellyStarLights";
    private static final int PORT = 41927;
    private static final String TOKEN = "7c9e2b4a1f80d6359a4b7e2c10f58d3e";

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArraySet<Listener> LISTENERS = new CopyOnWriteArraySet<>();

    public interface Listener {
        void onLedStateChanged(boolean on, boolean daemonOk);
    }

    public interface Callback {
        void onDone(boolean ok);
    }

    public interface KeyStatusCallback {
        void onResult(SideKeyStatus status);
    }

    public static final class SideKeyStatus {
        public final boolean daemonOk;
        public final String shortAction;
        public final String doubleAction;
        public final String longAction;
        public final boolean wakeOnPress;
        public final String watchedDevices;
        public final String lastDevice;
        public final int lastScancode;
        public final String lastGesture;
        public final int pressCount;

        public SideKeyStatus(boolean daemonOk, String shortAction, String doubleAction, String longAction,
                             boolean wakeOnPress, String watchedDevices, String lastDevice,
                             int lastScancode, String lastGesture, int pressCount) {
            this.daemonOk = daemonOk;
            this.shortAction = shortAction;
            this.doubleAction = doubleAction;
            this.longAction = longAction;
            this.wakeOnPress = wakeOnPress;
            this.watchedDevices = watchedDevices;
            this.lastDevice = lastDevice;
            this.lastScancode = lastScancode;
            this.lastGesture = lastGesture;
            this.pressCount = pressCount;
        }
    }

    public static void addListener(Listener l) { LISTENERS.add(l); }
    public static void removeListener(Listener l) { LISTENERS.remove(l); }

    private static String sendCommandSync(String payload) {
        try (DatagramSocket ds = new DatagramSocket()) {
            ds.setSoTimeout(1500);
            InetAddress lo = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
            byte[] req = ("JSL1 " + TOKEN + " " + payload + "\n").getBytes(StandardCharsets.UTF_8);
            ds.send(new DatagramPacket(req, req.length, lo, PORT));
            byte[] buf = new byte[2048];
            DatagramPacket resp = new DatagramPacket(buf, buf.length);
            ds.receive(resp);
            return new String(resp.getData(), resp.getOffset(), resp.getLength(), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            Log.e(TAG, "ledbeltd error: " + e.getMessage());
            return null;
        }
    }

    public static void pingAsync(Callback cb) {
        EXEC.execute(() -> {
            String r = sendCommandSync("PING");
            boolean ok = "PONG".equals(r);
            if (cb != null) MAIN.post(() -> cb.onDone(ok));
        });
    }

    public static void applySavedAsync(Context ctx, boolean turnOn, Callback cb) {
        final Context app = ctx.getApplicationContext();
        Prefs.setLedOn(app, turnOn);
        requestTileRefresh(app);
        EXEC.execute(() -> {
            boolean ok;
            if (!turnOn) {
                ok = "OK".equals(sendCommandSync("CLEAR"));
            } else {
                String mask = Prefs.getMask(app);
                if ("00".equals(mask)) {
                    mask = "11";
                    Prefs.setMask(app, mask);
                }
                int br = Prefs.getBrightness(app);
                int mode = Prefs.getLedMode(app);
                String cmd = "SET_WHITE " + mask + " " + br + " " + mode;
                ok = "OK".equals(sendCommandSync(cmd));
            }
            if (!ok) {
                Prefs.setLedOn(app, !turnOn);
            }
            final boolean finalOn = Prefs.isLedOn(app);
            final boolean finalOk = ok;
            requestTileRefresh(app);
            MAIN.post(() -> {
                for (Listener l : LISTENERS) {
                    l.onLedStateChanged(finalOn, finalOk);
                }
                if (cb != null) cb.onDone(finalOk);
            });
        });
    }

    public static void toggleAsync(Context ctx, Callback cb) {
        boolean next = !Prefs.isLedOn(ctx);
        applySavedAsync(ctx, next, cb);
    }

    public static void getKeyStatusAsync(KeyStatusCallback cb) {
        EXEC.execute(() -> {
            String r = sendCommandSync("KEY_GET");
            SideKeyStatus st = null;
            if (r != null && r.startsWith("KEY ")) {
                String[] parts = r.substring(4).split("\\|", -1);
                if (parts.length >= 9) {
                    int code = 0, cnt = 0;
                    try { code = Integer.parseInt(parts[6]); } catch (Exception ignored) {}
                    try { cnt = Integer.parseInt(parts[8]); } catch (Exception ignored) {}
                    st = new SideKeyStatus(
                        true, parts[0], parts[1], parts[2], "1".equals(parts[3]),
                        parts[4], parts[5], code, parts[7], cnt
                    );
                }
            }
            if (st == null) {
                st = new SideKeyStatus(false, "APP:me.yetone.alma", "NONE", "NONE",
                    true, "none", "none", 0, "none", 0);
            }
            final SideKeyStatus result = st;
            if (cb != null) MAIN.post(() -> cb.onResult(result));
        });
    }

    public static void setKeyConfigAsync(String shortAct, String doubleAct, String longAct,
                                         boolean wake, Callback cb) {
        EXEC.execute(() -> {
            String cmd = "KEY_SET " + shortAct + " " + doubleAct + " " + longAct + " " + (wake ? "1" : "0");
            boolean ok = "OK".equals(sendCommandSync(cmd));
            if (cb != null) MAIN.post(() -> cb.onDone(ok));
        });
    }

    public static void testKeyGestureAsync(String gesture, Callback cb) {
        EXEC.execute(() -> {
            boolean ok = "OK".equals(sendCommandSync("KEY_TEST " + gesture));
            if (cb != null) MAIN.post(() -> cb.onDone(ok));
        });
    }

    public static void requestTileRefresh(Context ctx) {
        try {
            TileService.requestListeningState(
                ctx.getApplicationContext(),
                new ComponentName(ctx.getApplicationContext(), LedBeltTileService.class));
        } catch (Exception ignored) {}
    }
}
