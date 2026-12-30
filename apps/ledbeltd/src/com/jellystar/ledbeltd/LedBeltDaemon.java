package com.jellystar.ledbeltd;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import android.speech.RecognizerIntent;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public final class LedBeltDaemon {
    private static final int PORT = 41927;
    private static final String TOKEN = "7c9e2b4a1f80d6359a4b7e2c10f58d3e";
    private static final String SVC_NAME =
        "vendor.mediatek.hardware.aguiledbelt.IAguiLedBeltLight/default";
    private static final String DESCRIPTOR =
        "vendor.mediatek.hardware.aguiledbelt.IAguiLedBeltLight";
    private static final int TX_SET_ALWAYS_ON = 2;
    private static final int TX_SET_CHARGING_BREATH = 4;

    private static final String CONFIG_PATH = "/data/misc/jellystar_sidekey.conf";
    private static final int EV_KEY = 1;
    private static final int SCANCODE_FUNC1 = 249; // 0xF9 (mtk-kpd)
    private static final int SCANCODE_FUNC2 = 250; // 0xFA (mtk-pmic-keys func2)
    private static final long LONG_PRESS_MS = 520;
    private static final long DOUBLE_PRESS_MS = 300;

    private static IBinder cachedBinder;
    private static Method getServiceMethod;

    // Cached Android framework Binder proxies (direct IPC, zero subprocess / pipe FD SELinux issues)
    private static volatile Object cachedAtm;
    private static volatile Method atmStartActivityAsUser;
    private static volatile Method atmGetTasks;

    private static volatile Object cachedAm;
    private static volatile Method amBroadcastIntentWithFeature;

    private static volatile Object cachedPm;
    private static volatile Method pmResolveIntent;
    private static volatile Method pmQueryIntentActivities;
    private static volatile Method pmSetComponentEnabledSetting;

    private static volatile Object cachedPower;
    private static volatile Method powerIsInteractive;
    private static volatile Method powerWakeUp;

    private static volatile Object cachedInputMgr;
    private static volatile Method inputInjectEvent;

    private static final ConcurrentHashMap<String, ComponentName> LAUNCHER_CACHE = new ConcurrentHashMap<>();

    // Side-key mapping state
    private static final Object KEY_LOCK = new Object();
    private static String shortAction = "APP:me.yetone.alma";
    private static String doubleAction = "NONE";
    private static String longAction = "NONE";
    private static boolean wakeOnPress = true;

    private static volatile String watchedDevices = "none";
    private static volatile String lastDevice = "none";
    private static volatile int lastScancode = 0;
    private static volatile String lastGesture = "none";
    private static volatile int pressCount = 0;

    private static boolean isKeyDown = false;
    private static boolean longPressFired = false;
    private static int pendingClicks = 0;
    private static ScheduledFuture<?> longPressFuture;
    private static ScheduledFuture<?> singleClickFuture;

    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor();
    private static final ExecutorService ACTION_EXEC = Executors.newSingleThreadExecutor();

    private static synchronized IBinder rawGetService(String name) throws Exception {
        if (getServiceMethod == null) {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            getServiceMethod = sm.getMethod("getService", String.class);
        }
        return (IBinder) getServiceMethod.invoke(null, name);
    }

    private static synchronized IBinder getBinder(boolean forceRefresh) throws Exception {
        if (forceRefresh || cachedBinder == null || !cachedBinder.isBinderAlive()) {
            cachedBinder = rawGetService(SVC_NAME);
        }
        return cachedBinder;
    }

    private static synchronized Object getAtm(boolean refresh) throws Exception {
        if (refresh || cachedAtm == null) {
            IBinder b = rawGetService("activity_task");
            if (b == null) return null;
            Class<?> stub = Class.forName("android.app.IActivityTaskManager$Stub");
            Object atm = stub.getMethod("asInterface", IBinder.class).invoke(null, b);
            for (Method m : atm.getClass().getMethods()) {
                if ("startActivityAsUser".equals(m.getName()) && m.getParameterCount() == 12) {
                    atmStartActivityAsUser = m;
                } else if ("getTasks".equals(m.getName()) && m.getParameterCount() == 4) {
                    atmGetTasks = m;
                }
            }
            cachedAtm = atm;
        }
        return cachedAtm;
    }

    private static synchronized Object getAm(boolean refresh) throws Exception {
        if (refresh || cachedAm == null) {
            IBinder b = rawGetService("activity");
            if (b == null) return null;
            Class<?> stub = Class.forName("android.app.IActivityManager$Stub");
            Object am = stub.getMethod("asInterface", IBinder.class).invoke(null, b);
            for (Method m : am.getClass().getMethods()) {
                if ("broadcastIntentWithFeature".equals(m.getName()) && m.getParameterCount() == 16) {
                    amBroadcastIntentWithFeature = m;
                    break;
                }
            }
            cachedAm = am;
        }
        return cachedAm;
    }

    private static synchronized Object getPm(boolean refresh) throws Exception {
        if (refresh || cachedPm == null) {
            IBinder b = rawGetService("package");
            if (b == null) return null;
            Class<?> stub = Class.forName("android.content.pm.IPackageManager$Stub");
            Object pm = stub.getMethod("asInterface", IBinder.class).invoke(null, b);
            pmResolveIntent = pm.getClass().getMethod(
                "resolveIntent", Intent.class, String.class, long.class, int.class);
            pmQueryIntentActivities = pm.getClass().getMethod(
                "queryIntentActivities", Intent.class, String.class, long.class, int.class);
            pmSetComponentEnabledSetting = pm.getClass().getMethod(
                "setComponentEnabledSetting", ComponentName.class, int.class, int.class, int.class, String.class);
            cachedPm = pm;
        }
        return cachedPm;
    }

    private static synchronized Object getPower(boolean refresh) throws Exception {
        if (refresh || cachedPower == null) {
            IBinder b = rawGetService("power");
            if (b == null) return null;
            Class<?> stub = Class.forName("android.os.IPowerManager$Stub");
            Object pwr = stub.getMethod("asInterface", IBinder.class).invoke(null, b);
            powerIsInteractive = pwr.getClass().getMethod("isInteractive");
            powerWakeUp = pwr.getClass().getMethod(
                "wakeUp", long.class, int.class, String.class, String.class);
            cachedPower = pwr;
        }
        return cachedPower;
    }

    private static synchronized Object getInputMgr(boolean refresh) throws Exception {
        if (refresh || cachedInputMgr == null) {
            Class<?> cls = Class.forName("android.hardware.input.InputManagerGlobal");
            Object mgr = cls.getMethod("getInstance").invoke(null);
            inputInjectEvent = cls.getMethod("injectInputEvent", InputEvent.class, int.class);
            cachedInputMgr = mgr;
        }
        return cachedInputMgr;
    }

    private static int startActivityDirect(Intent intent) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object atm = getAtm(attempt > 0);
                if (atm == null || atmStartActivityAsUser == null) return -99;
                Object res = atmStartActivityAsUser.invoke(
                    atm, null, null, null, intent, intent.getType(),
                    null, null, 0, 0, null, null, 0);
                return (res instanceof Integer) ? (Integer) res : 0;
            } catch (Exception e) {
                System.err.println("ledbeltd: startActivity err (attempt " + attempt + "): " + e);
                cachedAtm = null;
            }
        }
        return -99;
    }

    private static boolean sendBroadcastDirect(Intent intent) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object am = getAm(attempt > 0);
                if (am == null || amBroadcastIntentWithFeature == null) return false;
                amBroadcastIntentWithFeature.invoke(
                    am, null, null, intent, intent.getType(),
                    null, 0, null, null, null, null, null, -1, null, false, false, 0);
                return true;
            } catch (Exception e) {
                System.err.println("ledbeltd: broadcast err (attempt " + attempt + "): " + e);
                cachedAm = null;
            }
        }
        return false;
    }

    private static boolean injectKeyDirect(int keyCode) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object mgr = getInputMgr(attempt > 0);
                if (mgr == null || inputInjectEvent == null) return false;
                long now = SystemClock.uptimeMillis();
                KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM,
                    InputDevice.SOURCE_KEYBOARD);
                KeyEvent up = new KeyEvent(now, now + 10, KeyEvent.ACTION_UP, keyCode, 0, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM,
                    InputDevice.SOURCE_KEYBOARD);
                inputInjectEvent.invoke(mgr, down, 0);
                inputInjectEvent.invoke(mgr, up, 0);
                return true;
            } catch (Exception e) {
                System.err.println("ledbeltd: injectKey err (attempt " + attempt + "): " + e);
                cachedInputMgr = null;
            }
        }
        return false;
    }

    private static boolean isScreenOff() {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object pwr = getPower(attempt > 0);
                if (pwr != null && powerIsInteractive != null) {
                    boolean interactive = (Boolean) powerIsInteractive.invoke(pwr);
                    return !interactive;
                }
            } catch (Exception e) {
                cachedPower = null;
            }
        }
        String br = readSmallFile("/sys/class/leds/lcd-backlight/brightness");
        return "0".equals(br);
    }

    private static void wakeIfNeeded(boolean wake) throws InterruptedException {
        if (wake && isScreenOff()) {
            boolean woke = false;
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    Object pwr = getPower(attempt > 0);
                    if (pwr != null && powerWakeUp != null) {
                        powerWakeUp.invoke(pwr, SystemClock.uptimeMillis(), 0, "sidekey", "android");
                        woke = true;
                        break;
                    }
                } catch (Exception e) {
                    cachedPower = null;
                }
            }
            if (!woke) {
                injectKeyDirect(KeyEvent.KEYCODE_WAKEUP);
            }
            Thread.sleep(90);
        }
    }

    private static boolean isCameraInForeground() {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object atm = getAtm(attempt > 0);
                if (atm == null || atmGetTasks == null) return false;
                Object listObj = atmGetTasks.invoke(atm, 1, false, false, 0);
                if (listObj instanceof List) {
                    List<?> list = (List<?>) listObj;
                    if (!list.isEmpty() && list.get(0) instanceof ActivityManager.RunningTaskInfo) {
                        ActivityManager.RunningTaskInfo ti = (ActivityManager.RunningTaskInfo) list.get(0);
                        if (ti.topActivity != null) {
                            String flat = ti.topActivity.flattenToString().toLowerCase(Locale.ROOT);
                            return flat.contains("camera");
                        }
                    }
                }
                return false;
            } catch (Exception e) {
                cachedAtm = null;
            }
        }
        return false;
    }

    private static ComponentName resolveLauncherComponent(String pkg, boolean forceRefresh) {
        if (!forceRefresh) {
            ComponentName hit = LAUNCHER_CACHE.get(pkg);
            if (hit != null) return hit;
        }
        String[] cats = {Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_INFO};
        for (String cat : cats) {
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    Object pm = getPm(attempt > 0);
                    if (pm == null || pmResolveIntent == null) break;
                    Intent q = new Intent(Intent.ACTION_MAIN).addCategory(cat).setPackage(pkg);
                    Object riObj = pmResolveIntent.invoke(pm, q, null, 0L, 0);
                    if (riObj instanceof ResolveInfo) {
                        ResolveInfo ri = (ResolveInfo) riObj;
                        if (ri.activityInfo != null && pkg.equals(ri.activityInfo.packageName)) {
                            ComponentName cn = new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
                            LAUNCHER_CACHE.put(pkg, cn);
                            return cn;
                        }
                    }
                    if (pmQueryIntentActivities != null) {
                        Object slice = pmQueryIntentActivities.invoke(pm, q, null, 0L, 0);
                        if (slice != null) {
                            Method getList = slice.getClass().getMethod("getList");
                            Object listObj = getList.invoke(slice);
                            if (listObj instanceof List) {
                                for (Object item : (List<?>) listObj) {
                                    if (item instanceof ResolveInfo) {
                                        ActivityInfo ai = ((ResolveInfo) item).activityInfo;
                                        if (ai != null && pkg.equals(ai.packageName)) {
                                            ComponentName cn = new ComponentName(ai.packageName, ai.name);
                                            LAUNCHER_CACHE.put(pkg, cn);
                                            return cn;
                                        }
                                    }
                                }
                            }
                        }
                    }
                    break;
                } catch (Exception e) {
                    System.err.println("ledbeltd: resolveIntent err: " + e);
                    cachedPm = null;
                }
            }
        }
        return null;
    }

    private static synchronized boolean callAlwaysOnWhite(int mask, int bright255) {
        for (int attempt = 0; attempt < 2; attempt++) {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                IBinder b = getBinder(attempt > 0);
                if (b == null) {
                    System.err.println("ledbeltd: service not found");
                    return false;
                }
                data.writeInterfaceToken(DESCRIPTOR);
                data.writeInt(mask);
                data.writeInt(mask == 0 || bright255 == 0 ? 0 : 0xFFFFFF);
                data.writeInt(bright255);
                data.writeInt(1); // white_mode = true (monochrome white rear LED hardware)
                boolean ok = b.transact(TX_SET_ALWAYS_ON, data, reply, 0);
                if (ok) {
                    reply.readException();
                    return true;
                }
            } catch (Exception e) {
                System.err.println("ledbeltd: binder err (attempt " + attempt + "): " + e);
                cachedBinder = null;
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
        return false;
    }

    private static synchronized boolean callBreathWhite(int mask, int bright255) {
        if (mask == 0 || bright255 == 0) {
            return callAlwaysOnWhite(0, 0);
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                IBinder b = getBinder(attempt > 0);
                if (b == null) {
                    System.err.println("ledbeltd: service not found");
                    return false;
                }
                data.writeInterfaceToken(DESCRIPTOR);
                data.writeInt(mask);
                data.writeInt(0xFFFFFF);
                data.writeInt(bright255);
                boolean ok = b.transact(TX_SET_CHARGING_BREATH, data, reply, 0);
                if (ok) {
                    reply.readException();
                    return true;
                }
            } catch (Exception e) {
                System.err.println("ledbeltd: breath err (attempt " + attempt + "): " + e);
                cachedBinder = null;
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
        return false;
    }

    private static boolean isValidAction(String action) {
        if (action == null || action.isEmpty() || action.length() > 380) return false;
        if (action.indexOf('|') >= 0 || action.indexOf(' ') >= 0
                || action.indexOf('\n') >= 0 || action.indexOf('\r') >= 0
                || action.indexOf('\t') >= 0) {
            return false;
        }
        switch (action) {
            case "NONE":
            case "ASSIST":
            case "VOICE_CMD":
            case "ALMA_VOICE":
            case "ALMA_NEW":
            case "ALMA_AGENTS":
            case "CAM_PHOTO":
            case "CAM_VIDEO":
            case "CAM_CAPTURE":
            case "TORCH":
            case "LEDBELT":
            case "SCREENSHOT":
            case "MEDIA_PLAY_PAUSE":
            case "MEDIA_NEXT":
            case "RINGER_CYCLE":
            case "WECHAT_SCAN":
                return true;
        }
        if (action.startsWith("APP:")) {
            String pkg = action.substring(4);
            return pkg.matches("[a-zA-Z0-9._]+");
        }
        if (action.startsWith("ACT:")) {
            String comp = action.substring(4);
            return comp.matches("[a-zA-Z0-9._$]+/[a-zA-Z0-9._$]+");
        }
        if (action.startsWith("ACTA:")) {
            String rest = action.substring(5);
            int semi = rest.indexOf(';');
            if (semi <= 0 || semi >= rest.length() - 1) return false;
            String comp = rest.substring(0, semi);
            String act = rest.substring(semi + 1);
            return comp.matches("[a-zA-Z0-9._$]+/[a-zA-Z0-9._$]+")
                && act.matches("[a-zA-Z0-9._$-]+");
        }
        if (action.startsWith("URI:")) {
            String uri = action.substring(4);
            return uri.length() >= 4 && uri.contains("://");
        }
        return false;
    }

    private static void loadKeyConfig() {
        File f = new File(CONFIG_PATH);
        if (!f.exists()) {
            saveKeyConfig();
            return;
        }
        Properties props = new Properties();
        try (FileInputStream fis = new FileInputStream(f)) {
            props.load(fis);
            synchronized (KEY_LOCK) {
                String s = props.getProperty("short", "APP:me.yetone.alma").trim();
                String d = props.getProperty("double", "NONE").trim();
                String l = props.getProperty("long", "NONE").trim();
                String w = props.getProperty("wake", "1").trim();
                shortAction = isValidAction(s) ? s : "APP:me.yetone.alma";
                doubleAction = isValidAction(d) ? d : "NONE";
                longAction = isValidAction(l) ? l : "NONE";
                wakeOnPress = !"0".equals(w);
            }
        } catch (Exception e) {
            System.err.println("ledbeltd: loadKeyConfig err: " + e.getMessage());
        }
    }

    private static void saveKeyConfig() {
        String content;
        synchronized (KEY_LOCK) {
            content = "short=" + shortAction + "\n"
                + "double=" + doubleAction + "\n"
                + "long=" + longAction + "\n"
                + "wake=" + (wakeOnPress ? "1" : "0") + "\n";
        }
        try {
            File tmp = new File(CONFIG_PATH + ".tmp");
            File dst = new File(CONFIG_PATH);
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(content.getBytes(StandardCharsets.UTF_8));
                fos.getFD().sync();
            }
            if (!tmp.renameTo(dst)) {
                try (FileOutputStream fos = new FileOutputStream(dst)) {
                    fos.write(content.getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Exception e) {
            System.err.println("ledbeltd: saveKeyConfig err: " + e.getMessage());
        }
    }

    private static String readSmallFile(String path) {
        try (FileInputStream fis = new FileInputStream(path)) {
            byte[] b = new byte[256];
            int n = fis.read(b);
            if (n <= 0) return "";
            return new String(b, 0, n, StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean launchPackage(String pkg) {
        if (!pkg.matches("[a-zA-Z0-9._]+")) return false;
        ComponentName comp = resolveLauncherComponent(pkg, false);
        if (comp != null) {
            Intent intent = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(comp)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            int rc = startActivityDirect(intent);
            if (rc >= 0) return true;
            // Component might have changed after an app update (e.g. Alma icon alias toggle); refresh cache
            comp = resolveLauncherComponent(pkg, true);
            if (comp != null) {
                intent.setComponent(comp);
                if (startActivityDirect(intent) >= 0) return true;
            }
        }
        Intent fallback = new Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setPackage(pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        return startActivityDirect(fallback) >= 0;
    }

    private static void dispatchAction(final String action) {
        if (action == null || "NONE".equals(action)) return;
        final boolean wake;
        synchronized (KEY_LOCK) {
            wake = wakeOnPress;
        }
        ACTION_EXEC.execute(() -> {
            try {
                // Screen-off capable direct actions
                if ("TORCH".equals(action)) {
                    sendBroadcastDirect(new Intent("com.jellystar.lights.ACTION_TOGGLE_TORCH")
                        .setComponent(new ComponentName("com.jellystar.lights", "com.jellystar.lights.ToggleReceiver"))
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND));
                    return;
                }
                if ("LEDBELT".equals(action)) {
                    sendBroadcastDirect(new Intent("com.jellystar.lights.ACTION_TOGGLE_LEDBELT")
                        .setComponent(new ComponentName("com.jellystar.lights", "com.jellystar.lights.ToggleReceiver"))
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND));
                    return;
                }
                if ("MEDIA_PLAY_PAUSE".equals(action)) {
                    injectKeyDirect(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                    return;
                }
                if ("MEDIA_NEXT".equals(action)) {
                    injectKeyDirect(KeyEvent.KEYCODE_MEDIA_NEXT);
                    return;
                }
                if ("RINGER_CYCLE".equals(action)) {
                    sendBroadcastDirect(new Intent("com.jellystar.lights.ACTION_CYCLE_RINGER")
                        .setComponent(new ComponentName("com.jellystar.lights", "com.jellystar.lights.ToggleReceiver"))
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND));
                    return;
                }
                if ("SCREENSHOT".equals(action)) {
                    if (!isScreenOff()) {
                        injectKeyDirect(KeyEvent.KEYCODE_SYSRQ);
                    }
                    return;
                }

                boolean wasOff = isScreenOff();
                if ("CAM_CAPTURE".equals(action) && !wasOff && isCameraInForeground()) {
                    injectKeyDirect(KeyEvent.KEYCODE_CAMERA);
                    return;
                }

                wakeIfNeeded(wake);

                final int NEW_CLEAR_TOP = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP;

                if ("CAM_PHOTO".equals(action) || "CAM_CAPTURE".equals(action)) {
                    String camAct = wasOff
                        ? "android.media.action.STILL_IMAGE_CAMERA_SECURE"
                        : "android.media.action.STILL_IMAGE_CAMERA";
                    if (startActivityDirect(new Intent(camAct).addFlags(NEW_CLEAR_TOP)) < 0) {
                        if (startActivityDirect(new Intent("android.media.action.STILL_IMAGE_CAMERA").addFlags(NEW_CLEAR_TOP)) < 0) {
                            launchPackage("com.google.android.apps.cameralite");
                        }
                    }
                    return;
                }
                if ("CAM_VIDEO".equals(action)) {
                    if (startActivityDirect(new Intent("android.media.action.VIDEO_CAMERA").addFlags(NEW_CLEAR_TOP)) < 0) {
                        launchPackage("com.google.android.apps.cameralite");
                    }
                    return;
                }
                if ("ALMA_VOICE".equals(action)) {
                    Intent i1 = new Intent("me.yetone.alma.action.VOICE_CHAT")
                        .setComponent(new ComponentName("me.yetone.alma", "me.yetone.alma.app.AlmaActivity"))
                        .addFlags(NEW_CLEAR_TOP);
                    if (startActivityDirect(i1) < 0) {
                        Intent i2 = new Intent(Intent.ACTION_VIEW, Uri.parse("alma://widget/voice"))
                            .setComponent(new ComponentName("me.yetone.alma", "me.yetone.alma.app.AlmaActivity"))
                            .addFlags(NEW_CLEAR_TOP);
                        if (startActivityDirect(i2) < 0) {
                            launchPackage("me.yetone.alma");
                        }
                    }
                    return;
                }
                if ("ALMA_NEW".equals(action)) {
                    Intent i1 = new Intent("me.yetone.alma.action.NEW_CHAT")
                        .setComponent(new ComponentName("me.yetone.alma", "me.yetone.alma.app.AlmaActivity"))
                        .addFlags(NEW_CLEAR_TOP);
                    if (startActivityDirect(i1) < 0) {
                        Intent i2 = new Intent(Intent.ACTION_VIEW, Uri.parse("alma://widget/new-chat"))
                            .setComponent(new ComponentName("me.yetone.alma", "me.yetone.alma.app.AlmaActivity"))
                            .addFlags(NEW_CLEAR_TOP);
                        if (startActivityDirect(i2) < 0) {
                            launchPackage("me.yetone.alma");
                        }
                    }
                    return;
                }
                if ("ALMA_AGENTS".equals(action)) {
                    Intent i1 = new Intent(Intent.ACTION_VIEW, Uri.parse("alma://widget/agents"))
                        .setComponent(new ComponentName("me.yetone.alma", "me.yetone.alma.app.AlmaActivity"))
                        .addFlags(NEW_CLEAR_TOP);
                    if (startActivityDirect(i1) < 0) {
                        launchPackage("me.yetone.alma");
                    }
                    return;
                }
                if ("ASSIST".equals(action)) {
                    if (startActivityDirect(new Intent(Intent.ACTION_ASSIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) < 0) {
                        injectKeyDirect(KeyEvent.KEYCODE_ASSIST);
                    }
                    return;
                }
                if ("VOICE_CMD".equals(action)) {
                    if (startActivityDirect(new Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) < 0) {
                        if (startActivityDirect(new Intent(RecognizerIntent.ACTION_WEB_SEARCH).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) < 0) {
                            Intent almaVoice = new Intent("me.yetone.alma.action.VOICE_CHAT")
                                .setComponent(new ComponentName("me.yetone.alma", "me.yetone.alma.app.AlmaActivity"))
                                .addFlags(NEW_CLEAR_TOP);
                            if (startActivityDirect(almaVoice) < 0) {
                                launchPackage("me.yetone.alma");
                            }
                        }
                    }
                    return;
                }
                if ("WECHAT_SCAN".equals(action)) {
                    Intent wc = new Intent()
                        .setComponent(new ComponentName("com.tencent.mm", "com.tencent.mm.ui.LauncherUI"))
                        .putExtra("LauncherUI.From.Scaner.Shortcut", true)
                        .addFlags(NEW_CLEAR_TOP);
                    if (startActivityDirect(wc) < 0) {
                        startActivityDirect(new Intent(Intent.ACTION_VIEW, Uri.parse("weixin://dl/scan")).addFlags(NEW_CLEAR_TOP));
                    }
                    return;
                }
                if (action.startsWith("APP:")) {
                    launchPackage(action.substring(4));
                    return;
                }
                if (action.startsWith("ACT:")) {
                    String comp = action.substring(4);
                    ComponentName cn = ComponentName.unflattenFromString(comp);
                    if (cn != null) {
                        startActivityDirect(new Intent().setComponent(cn).addFlags(NEW_CLEAR_TOP));
                    }
                    return;
                }
                if (action.startsWith("ACTA:")) {
                    String rest = action.substring(5);
                    int semi = rest.indexOf(';');
                    if (semi > 0 && semi < rest.length() - 1) {
                        ComponentName cn = ComponentName.unflattenFromString(rest.substring(0, semi));
                        String act = rest.substring(semi + 1);
                        if (cn != null) {
                            startActivityDirect(new Intent(act).setComponent(cn).addFlags(NEW_CLEAR_TOP));
                        }
                    }
                    return;
                }
                if (action.startsWith("URI:")) {
                    String uri = action.substring(4);
                    startActivityDirect(new Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(NEW_CLEAR_TOP));
                }
            } catch (Exception e) {
                System.err.println("ledbeltd: dispatch err: " + e.getMessage());
            }
        });
    }

    private static void onSideKeyEvent(String devLabel, int code, int value) {
        synchronized (KEY_LOCK) {
            if (value == 1) {
                if (isKeyDown) return;
                isKeyDown = true;
                longPressFired = false;
                lastDevice = devLabel;
                lastScancode = code;
                pressCount++;
                if (singleClickFuture != null) {
                    singleClickFuture.cancel(false);
                    singleClickFuture = null;
                }
                if (!"NONE".equals(longAction)) {
                    final String act = longAction;
                    longPressFuture = TIMER.schedule(() -> {
                        synchronized (KEY_LOCK) {
                            if (isKeyDown && !longPressFired) {
                                longPressFired = true;
                                pendingClicks = 0;
                                lastGesture = "LONG";
                                dispatchAction(act);
                            }
                        }
                    }, LONG_PRESS_MS, TimeUnit.MILLISECONDS);
                }
            } else if (value == 0) {
                if (!isKeyDown) return;
                isKeyDown = false;
                if (longPressFuture != null) {
                    longPressFuture.cancel(false);
                    longPressFuture = null;
                }
                if (longPressFired) {
                    longPressFired = false;
                    return;
                }
                if ("NONE".equals(doubleAction)) {
                    pendingClicks = 0;
                    lastGesture = "SHORT";
                    dispatchAction(shortAction);
                } else {
                    pendingClicks++;
                    if (pendingClicks >= 2) {
                        pendingClicks = 0;
                        lastGesture = "DOUBLE";
                        dispatchAction(doubleAction);
                    } else {
                        final String act = shortAction;
                        singleClickFuture = TIMER.schedule(() -> {
                            synchronized (KEY_LOCK) {
                                if (pendingClicks == 1) {
                                    pendingClicks = 0;
                                    lastGesture = "SHORT";
                                    dispatchAction(act);
                                }
                            }
                        }, DOUBLE_PRESS_MS, TimeUnit.MILLISECONDS);
                    }
                }
            }
        }
    }

    private static void startInputWatcher(final String devPath, final String devName) {
        final String label = devName + "(" + new File(devPath).getName() + ")";
        Thread t = new Thread(() -> {
            byte[] ev = new byte[24]; // aarch64 struct input_event = 24 bytes
            while (true) {
                try (FileInputStream fis = new FileInputStream(devPath)) {
                    while (true) {
                        int got = 0;
                        while (got < 24) {
                            int n = fis.read(ev, got, 24 - got);
                            if (n < 0) throw new java.io.EOFException("eof");
                            got += n;
                        }
                        int type = (ev[16] & 0xff) | ((ev[17] & 0xff) << 8);
                        int code = (ev[18] & 0xff) | ((ev[19] & 0xff) << 8);
                        int val = (ev[20] & 0xff) | ((ev[21] & 0xff) << 8)
                                | ((ev[22] & 0xff) << 16) | ((ev[23] & 0xff) << 24);
                        if (type == EV_KEY && (code == SCANCODE_FUNC1 || code == SCANCODE_FUNC2)) {
                            if (val == 0 || val == 1) {
                                onSideKeyEvent(label, code, val);
                            }
                        }
                    }
                } catch (Exception e) {
                    System.err.println("ledbeltd: input watcher " + devPath + " err: " + e.getMessage());
                    try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
                }
            }
        }, "sidekey-" + devName);
        t.setDaemon(true);
        t.start();
    }

    private static void initSideKeyWatchers() {
        Thread initThread = new Thread(() -> {
            for (int attempt = 0; attempt < 15; attempt++) {
                List<String> found = new ArrayList<>();
                for (int i = 0; i < 16; i++) {
                    String name = readSmallFile("/sys/class/input/event" + i + "/device/name");
                    if (name.isEmpty()) continue;
                    String lower = name.toLowerCase(Locale.ROOT);
                    if (lower.contains("mtk-kpd") || lower.contains("mtk-pmic-keys")) {
                        String devPath = "/dev/input/event" + i;
                        if (new File(devPath).exists()) {
                            startInputWatcher(devPath, name);
                            found.add(name + ":event" + i);
                        }
                    }
                }
                if (!found.isEmpty()) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < found.size(); i++) {
                        if (i > 0) sb.append(",");
                        sb.append(found.get(i));
                    }
                    watchedDevices = sb.toString();
                    return;
                }
                try { Thread.sleep(1000); } catch (InterruptedException ignored) {}
            }
        }, "sidekey-init");
        initThread.setDaemon(true);
        initThread.start();
    }

    private static String handleLine(String line) {
        if (line == null) return "ERR_EMPTY";
        String[] p = line.trim().split("\\s+");
        if (p.length < 3 || !"JSL1".equals(p[0]) || !TOKEN.equals(p[1])) {
            return "ERR_AUTH";
        }
        String cmd = p[2];
        if ("PING".equals(cmd)) {
            return "PONG";
        }
        if ("CLEAR".equals(cmd)) {
            return callAlwaysOnWhite(0, 0) ? "OK" : "ERR_HAL";
        }
        if ("SET_WHITE".equals(cmd) && p.length == 6) {
            String bits = p[3];
            if (!bits.matches("[01]{1,5}")) return "ERR_MASK";
            int mask = Integer.parseInt(bits, 2);
            try {
                int br = Integer.parseInt(p[4]);
                int mode = Integer.parseInt(p[5]);
                if (br < 0 || br > 100 || (mode != 0 && mode != 1)) return "ERR_RANGE";
                int b255 = (br * 255 + 50) / 100;
                if (mask == 0 || b255 == 0) {
                    return callAlwaysOnWhite(0, 0) ? "OK" : "ERR_HAL";
                }
                if (mode == 1) {
                    return callBreathWhite(mask, b255) ? "OK" : "ERR_HAL";
                }
                return callAlwaysOnWhite(mask, b255) ? "OK" : "ERR_HAL";
            } catch (NumberFormatException e) {
                return "ERR_NUM";
            }
        }
        if ("SET".equals(cmd) && p.length == 8) {
            String bits = p[3];
            if (!bits.matches("[01]{1,5}")) return "ERR_MASK";
            int mask = Integer.parseInt(bits, 2);
            try {
                int br = Integer.parseInt(p[7]);
                if (br < 0 || br > 100) return "ERR_RANGE";
                int b255 = (br * 255 + 50) / 100;
                return callAlwaysOnWhite(mask, b255) ? "OK" : "ERR_HAL";
            } catch (NumberFormatException e) {
                return "ERR_NUM";
            }
        }
        if ("KEY_GET".equals(cmd)) {
            synchronized (KEY_LOCK) {
                return "KEY " + shortAction + "|" + doubleAction + "|" + longAction + "|"
                    + (wakeOnPress ? "1" : "0") + "|" + watchedDevices + "|"
                    + lastDevice + "|" + lastScancode + "|" + lastGesture + "|" + pressCount;
            }
        }
        if ("KEY_SET".equals(cmd) && p.length == 7) {
            String s = p[3], d = p[4], l = p[5], w = p[6];
            if (!isValidAction(s) || !isValidAction(d) || !isValidAction(l)
                    || (!"0".equals(w) && !"1".equals(w))) {
                return "ERR_ARG";
            }
            synchronized (KEY_LOCK) {
                shortAction = s;
                doubleAction = d;
                longAction = l;
                wakeOnPress = "1".equals(w);
            }
            saveKeyConfig();
            return "OK";
        }
        if ("KEY_TEST".equals(cmd) && p.length == 4) {
            String g = p[3];
            String act;
            synchronized (KEY_LOCK) {
                if ("SHORT".equals(g)) act = shortAction;
                else if ("DOUBLE".equals(g)) act = doubleAction;
                else if ("LONG".equals(g)) act = longAction;
                else return "ERR_ARG";
            }
            dispatchAction(act);
            return "OK";
        }
        return "ERR_CMD";
    }

    private static void ensureMakoAndHeadlessQuickstep() {
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(3000);
                Object pm = getPm(false);
                if (pm != null && pmSetComponentEnabledSetting != null) {
                    String[] comps = {
                        "com.android.launcher3.uioverrides.QuickstepLauncher",
                        "com.android.launcher3.SecondaryDisplayLauncher",
                        "com.android.launcher3.settings.SettingsActivity"
                    };
                    for (String cls : comps) {
                        try {
                            pmSetComponentEnabledSetting.invoke(pm,
                                new ComponentName("com.android.launcher3", cls),
                                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                                PackageManager.DONT_KILL_APP, 0, "android");
                        } catch (Exception ignored) {}
                    }
                }
            } catch (Exception e) {
                System.err.println("ledbeltd: launcher init err: " + e.getMessage());
            }
        }, "mako-default");
        t.setDaemon(true);
        t.start();
    }

    public static void main(String[] args) throws Exception {
        loadKeyConfig();
        initSideKeyWatchers();
        ensureMakoAndHeadlessQuickstep();
        XiaoyuzhouRssServer.startAsync();

        InetAddress lo = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
        try (DatagramSocket ds = new DatagramSocket(null)) {
            ds.setReuseAddress(true);
            ds.bind(new InetSocketAddress(lo, PORT));
            byte[] buf = new byte[2048];
            while (true) {
                try {
                    DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                    ds.receive(pkt);
                    String line = new String(pkt.getData(), pkt.getOffset(), pkt.getLength(), StandardCharsets.UTF_8);
                    String resp = handleLine(line);
                    byte[] out = (resp + "\n").getBytes(StandardCharsets.UTF_8);
                    ds.send(new DatagramPacket(out, out.length, pkt.getSocketAddress()));
                } catch (Exception e) {
                    System.err.println("ledbeltd: pkt err: " + e.getMessage());
                }
            }
        }
    }
}
