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

    private static final ExecutorService EXEC = new java.util.concurrent.ThreadPoolExecutor(
        0, 1, 30L, java.util.concurrent.TimeUnit.SECONDS,
        new java.util.concurrent.LinkedBlockingQueue<>(),
        r -> {
            Thread t = new Thread(r, "jslights-ipc");
            t.setDaemon(true);
            return t;
        });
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

    public interface NfcStatusCallback {
        void onResult(NfcStatus status);
    }

    public interface UsbStatusCallback {
        void onResult(UsbStatus status);
    }

    public interface UsbToggleCallback {
        void onDone(boolean ok, boolean isMtp);
    }

    public interface FreezeCallback {
        void onResult(FreezeResult result);
    }

    public static final class FreezeResult {
        public final boolean daemonOk;
        public final int reclaimedMb;
        public final int stoppedCount;
        public final int availMb;

        public FreezeResult(boolean daemonOk, int reclaimedMb, int stoppedCount, int availMb) {
            this.daemonOk = daemonOk;
            this.reclaimedMb = reclaimedMb;
            this.stoppedCount = stoppedCount;
            this.availMb = availMb;
        }
    }

    public static final class UsbStatus {
        public final boolean daemonOk;
        public final boolean isMtp;
        public final long functions;

        public UsbStatus(boolean daemonOk, boolean isMtp, long functions) {
            this.daemonOk = daemonOk;
            this.isMtp = isMtp;
            this.functions = functions;
        }
    }

    public static final class NfcStatus {
        public final boolean daemonOk;
        public final int state; // 1=OFF, 2=TURNING_ON, 3=ON, 4=TURNING_OFF
        public final boolean readerOn;
        public final boolean rfGuard;
        public final boolean pausedReader;
        public final boolean emulateActive;
        public final String activeUid;
        public final String activeAtqa;
        public final String activeSak;
        public final String preferredPayPkg;

        public NfcStatus(boolean daemonOk, int state, boolean readerOn, boolean rfGuard,
                         boolean pausedReader, boolean emulateActive, String activeUid,
                         String activeAtqa, String activeSak, String preferredPayPkg) {
            this.daemonOk = daemonOk;
            this.state = state;
            this.readerOn = readerOn;
            this.rfGuard = rfGuard;
            this.pausedReader = pausedReader;
            this.emulateActive = emulateActive;
            this.activeUid = activeUid;
            this.activeAtqa = activeAtqa;
            this.activeSak = activeSak;
            this.preferredPayPkg = preferredPayPkg;
        }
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
        public final int capHapticMs;
        public final boolean ledBatteryGuard;
        public final boolean ledActive;
        public final String ledThrottleState;

        public SideKeyStatus(boolean daemonOk, String shortAction, String doubleAction, String longAction,
                             boolean wakeOnPress, String watchedDevices, String lastDevice,
                             int lastScancode, String lastGesture, int pressCount,
                             int capHapticMs, boolean ledBatteryGuard,
                             boolean ledActive, String ledThrottleState) {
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
            this.capHapticMs = capHapticMs;
            this.ledBatteryGuard = ledBatteryGuard;
            this.ledActive = ledActive;
            this.ledThrottleState = ledThrottleState;
        }
    }

    public static void addListener(Listener l) { LISTENERS.add(l); }
    public static void removeListener(Listener l) { LISTENERS.remove(l); }

    private static String sendCommandSync(String payload) {
        return sendCommandSync(payload, 1500);
    }

    private static String sendCommandSync(String payload, int timeoutMs) {
        try (DatagramSocket ds = new DatagramSocket()) {
            ds.setSoTimeout(timeoutMs);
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
        getKeyStatusAsync(null, cb);
    }

    public static void getKeyStatusAsync(Context ctx, KeyStatusCallback cb) {
        final Context app = (ctx != null) ? ctx.getApplicationContext() : null;
        EXEC.execute(() -> {
            String r = sendCommandSync("KEY_GET");
            SideKeyStatus st = null;
            if (r != null && r.startsWith("KEY ")) {
                String[] parts = r.substring(4).split("\\|", -1);
                if (parts.length >= 9) {
                    int code = 0, cnt = 0;
                    int hapticMs = (app != null) ? Prefs.getCapHapticMs(app) : Prefs.HAPTIC_CRISP;
                    boolean guard = (app == null) || Prefs.isLedBatteryGuard(app);
                    boolean active = (app != null) && Prefs.isLedOn(app);
                    String throttle = "NONE";
                    try { code = Integer.parseInt(parts[6]); } catch (Exception ignored) {}
                    try { cnt = Integer.parseInt(parts[8]); } catch (Exception ignored) {}
                    if (parts.length >= 10) {
                        try { hapticMs = Integer.parseInt(parts[9]); } catch (Exception ignored) {}
                    }
                    if (parts.length >= 11) {
                        guard = !"0".equals(parts[10]);
                    }
                    if (parts.length >= 12) {
                        active = "1".equals(parts[11]);
                    }
                    if (parts.length >= 13 && !parts[12].isEmpty()) {
                        throttle = parts[12];
                    }
                    if (app != null && parts.length >= 12) {
                        Prefs.setCapHapticMs(app, hapticMs);
                        Prefs.setLedBatteryGuard(app, guard);
                        if ("LOW_OFF".equals(throttle) && !active && Prefs.isLedOn(app)) {
                            Prefs.setLedOn(app, false);
                            requestTileRefresh(app);
                            MAIN.post(() -> {
                                for (Listener l : LISTENERS) {
                                    l.onLedStateChanged(false, true);
                                }
                            });
                        }
                    }
                    st = new SideKeyStatus(
                        true, parts[0], parts[1], parts[2], "1".equals(parts[3]),
                        parts[4], parts[5], code, parts[7], cnt,
                        hapticMs, guard, active, throttle
                    );
                }
            }
            if (st == null) {
                int fallbackHaptic = (app != null) ? Prefs.getCapHapticMs(app) : Prefs.HAPTIC_CRISP;
                boolean fallbackGuard = (app == null) || Prefs.isLedBatteryGuard(app);
                boolean fallbackOn = (app != null) && Prefs.isLedOn(app);
                st = new SideKeyStatus(false, "APP:me.yetone.alma", "NONE", "NONE",
                    true, "none", "none", 0, "none", 0,
                    fallbackHaptic, fallbackGuard, fallbackOn, "NONE");
            }
            final SideKeyStatus result = st;
            if (cb != null) MAIN.post(() -> cb.onResult(result));
        });
    }

    public static void setCapHapticAsync(Context ctx, int durationMs, boolean preview, Callback cb) {
        final Context app = (ctx != null) ? ctx.getApplicationContext() : null;
        if (app != null) {
            Prefs.setCapHapticMs(app, durationMs);
        }
        EXEC.execute(() -> {
            String cmd = "HAPTIC_SET " + durationMs + (preview ? " 1" : " 0");
            boolean ok = "OK".equals(sendCommandSync(cmd));
            if (cb != null) MAIN.post(() -> cb.onDone(ok));
        });
    }

    public static void setLedBatteryGuardAsync(Context ctx, boolean enabled, Callback cb) {
        final Context app = (ctx != null) ? ctx.getApplicationContext() : null;
        if (app != null) {
            Prefs.setLedBatteryGuard(app, enabled);
        }
        EXEC.execute(() -> {
            String cmd = "LED_GUARD_SET " + (enabled ? "1" : "0");
            boolean ok = "OK".equals(sendCommandSync(cmd));
            if (cb != null) MAIN.post(() -> cb.onDone(ok));
        });
    }

    public static void getNfcStatusAsync(Context ctx, NfcStatusCallback cb) {
        final Context app = (ctx != null) ? ctx.getApplicationContext() : null;
        EXEC.execute(() -> {
            String r = sendCommandSync("NFC_GET");
            NfcStatus st = null;
            if (r != null && r.startsWith("NFC ")) {
                String[] parts = r.substring(4).split("\\|", -1);
                if (parts.length >= 9) {
                    int state = 0;
                    try { state = Integer.parseInt(parts[0]); } catch (Exception ignored) {}
                    boolean rOn = "1".equals(parts[1]);
                    boolean rfGuard = "1".equals(parts[2]);
                    boolean paused = "1".equals(parts[3]);
                    boolean emu = "1".equals(parts[4]);
                    String uid = "none".equals(parts[5]) ? "" : parts[5];
                    if (app != null) {
                        Prefs.setNfcRfGuard(app, rfGuard);
                    }
                    st = new NfcStatus(true, state, rOn, rfGuard, paused, emu, uid, parts[6], parts[7], parts[8]);
                }
            }
            if (st == null) {
                boolean fallbackGuard = (app == null) || Prefs.isNfcRfGuard(app);
                st = new NfcStatus(false, 0, false, fallbackGuard, false, false, "", "0400", "08", "none");
            }
            final NfcStatus res = st;
            if (cb != null) MAIN.post(() -> cb.onResult(res));
        });
    }

    public static void setNfcEnabledAsync(Context ctx, boolean enable, Callback cb) {
        final Context app = (ctx != null) ? ctx.getApplicationContext() : null;
        EXEC.execute(() -> {
            boolean ok = "OK".equals(sendCommandSync("NFC_SET " + (enable ? "1" : "0")));
            if (app != null) requestNfcTileRefresh(app);
            if (cb != null) MAIN.post(() -> cb.onDone(ok));
        });
    }

    public static void toggleNfcAsync(Context ctx, Callback cb) {
        final Context app = (ctx != null) ? ctx.getApplicationContext() : null;
        EXEC.execute(() -> {
            String r = sendCommandSync("NFC_GET");
            boolean curOn = false;
            if (r != null && r.startsWith("NFC ")) {
                String[] parts = r.substring(4).split("\\|", -1);
                if (parts.length >= 1) {
                    curOn = "3".equals(parts[0]) || "2".equals(parts[0]);
                }
            }
            boolean ok = "OK".equals(sendCommandSync("NFC_SET " + (curOn ? "0" : "1")));
            if (app != null) requestNfcTileRefresh(app);
            if (cb != null) MAIN.post(() -> cb.onDone(ok));
        });
    }

    public static void setNfcRfGuardAsync(Context ctx, boolean enabled, Callback cb) {
        final Context app = (ctx != null) ? ctx.getApplicationContext() : null;
        if (app != null) Prefs.setNfcRfGuard(app, enabled);
        EXEC.execute(() -> {
            boolean ok = "OK".equals(sendCommandSync("NFC_RF_GUARD_SET " + (enabled ? "1" : "0")));
            if (app != null) requestNfcTileRefresh(app);
            if (cb != null) MAIN.post(() -> cb.onDone(ok));
        });
    }

    public static void setNfcEmulateAsync(Context ctx, boolean enable, String uidHex, String atqaHex, String sakHex,
                                          Callback cb) {
        final Context app = (ctx != null) ? ctx.getApplicationContext() : null;
        EXEC.execute(() -> {
            String cmd = enable
                ? ("NFC_EMULATE 1 " + uidHex + " " + atqaHex + " " + sakHex)
                : "NFC_EMULATE 0";
            boolean ok = "OK".equals(sendCommandSync(cmd));
            if (app != null) requestNfcTileRefresh(app);
            if (cb != null) MAIN.post(() -> cb.onDone(ok));
        });
    }

    public static void requestNfcTileRefresh(Context ctx) {
        try {
            TileService.requestListeningState(
                ctx.getApplicationContext(),
                new ComponentName(ctx.getApplicationContext(), NfcTileService.class));
        } catch (Exception ignored) {}
    }

    public static void getUsbStatusAsync(UsbStatusCallback cb) {
        EXEC.execute(() -> {
            String r = sendCommandSync("USB_GET");
            UsbStatus st = null;
            if (r != null && r.startsWith("USB ")) {
                String[] parts = r.substring(4).split("\\|", -1);
                boolean isMtp = parts.length >= 1 && "mtp".equals(parts[0]);
                long fn = 0L;
                if (parts.length >= 2 && parts[1].startsWith("functions=")) {
                    try { fn = Long.parseLong(parts[1].substring(10)); } catch (Exception ignored) {}
                }
                st = new UsbStatus(true, isMtp, fn);
            }
            if (st == null) {
                st = new UsbStatus(false, false, 0L);
            }
            final UsbStatus res = st;
            if (cb != null) MAIN.post(() -> cb.onResult(res));
        });
    }

    public static void setUsbModeAsync(Context ctx, boolean mtp, Callback cb) {
        final Context app = (ctx != null) ? ctx.getApplicationContext() : null;
        EXEC.execute(() -> {
            boolean ok = "OK".equals(sendCommandSync("USB_SET " + (mtp ? "mtp" : "charging")));
            if (app != null) requestUsbTileRefresh(app);
            if (cb != null) MAIN.post(() -> cb.onDone(ok));
        });
    }

    public static void toggleUsbModeAsync(Context ctx, UsbToggleCallback cb) {
        final Context app = (ctx != null) ? ctx.getApplicationContext() : null;
        EXEC.execute(() -> {
            String r = sendCommandSync("USB_GET");
            boolean curMtp = (r != null && r.startsWith("USB mtp"));
            boolean nextMtp = !curMtp;
            boolean ok = "OK".equals(sendCommandSync("USB_SET " + (nextMtp ? "mtp" : "charging")));
            if (app != null) requestUsbTileRefresh(app);
            if (cb != null) MAIN.post(() -> cb.onDone(ok, ok ? nextMtp : curMtp));
        });
    }

    public static void requestUsbTileRefresh(Context ctx) {
        try {
            TileService.requestListeningState(
                ctx.getApplicationContext(),
                new ComponentName(ctx.getApplicationContext(), UsbModeTileService.class));
        } catch (Exception ignored) {}
    }

    public static void toggleEdnovasAsync(Context ctx, boolean disconnect, Callback cb) {
        final Context app = (ctx != null) ? ctx.getApplicationContext() : null;
        EXEC.execute(() -> {
            String cmd = disconnect ? "EDNOVAS_STOP" : "EDNOVAS_START";
            boolean ok = "OK".equals(sendCommandSync(cmd, 3000));
            if (app != null) requestEdnovasTileRefresh(app);
            if (cb != null) MAIN.post(() -> cb.onDone(ok));
        });
    }

    public static void requestEdnovasTileRefresh(Context ctx) {
        try {
            TileService.requestListeningState(
                ctx.getApplicationContext(),
                new ComponentName(ctx.getApplicationContext(), EdnovasTileService.class));
        } catch (Exception ignored) {}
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

    public static void freezeBackgroundAsync(FreezeCallback cb) {
        EXEC.execute(() -> {
            String r = sendCommandSync("BG_FREEZE", 6000);
            FreezeResult res = null;
            if (r != null && r.startsWith("FREEZE ")) {
                String[] parts = r.substring(7).split("\\|", -1);
                if (parts.length >= 3) {
                    try {
                        res = new FreezeResult(
                            true,
                            Integer.parseInt(parts[0]),
                            Integer.parseInt(parts[1]),
                            Integer.parseInt(parts[2]));
                    } catch (NumberFormatException ignored) {}
                }
            }
            if (res == null) {
                res = new FreezeResult(false, 0, 0, 0);
            }
            final FreezeResult out = res;
            if (cb != null) MAIN.post(() -> cb.onResult(out));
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
