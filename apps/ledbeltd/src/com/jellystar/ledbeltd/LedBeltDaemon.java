package com.jellystar.ledbeltd;

import android.app.ActivityManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.AttributionSource;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.CombinedVibration;
import android.os.FileObserver;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.speech.RecognizerIntent;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.Xml;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import org.xmlpull.v1.XmlPullParser;

import java.io.EOFException;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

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
    private static final int SCANCODE_POWER = 116;
    private static final int SCANCODE_MENU = 139;
    private static final int SCANCODE_BACK = 158;
    private static final int SCANCODE_HOME = 172;
    private static final int SCANCODE_APP_SWITCH = 580;

    private static final long LONG_PRESS_MS = 520L;
    private static final long DOUBLE_PRESS_MS = 300L;
    private static final long SIDEKEY_DEBOUNCE_MS = 18L;
    private static final long CAP_DEBOUNCE_MS = 45L;
    private static final int DEFAULT_CAP_HAPTIC_MS = 24;
    private static final int MAX_CAP_HAPTIC_MS = 80;
    private static final long LED_BATTERY_CHECK_MS = 30_000L;
    private static final int LED_LOW_BATTERY_DIM_PCT = 25;
    private static final int LED_CRITICAL_BATTERY_OFF_PCT = 15;
    private static final int LED_SAVER_MAX_B255 = 64; // ~25% max brightness in Breath saver mode
    private static final long NFC_SCREEN_OFF_DEBOUNCE_MS = 600L;
    private static final long DISPLAY_EVENT_STATE_MASK = 32L | 64L;
    private static final int NFC_STATE_OFF = 1;
    private static final int NFC_STATE_ON = 3;
    private static final long USB_FUNCTION_NONE = 0L;
    private static final long USB_FUNCTION_MTP = 4L;
    private static final String MAKO_PREFS_DIR = "/data/data/com.rama.mako/shared_prefs";
    private static final String MAKO_SETTINGS_FILE = MAKO_PREFS_DIR + "/settings.xml";
    private static final String RECENTS_BG_GLOBAL_KEY = "jellystar_recents_bg";
    private static final String CAP_HAPTIC_GLOBAL_KEY = "jellystar_cap_haptic_ms";
    private static final int DEFAULT_MAKO_BG = 0xFF0E181A; // teyin default
    private static final String EDNOVAS_PKG = "com.ednovas.clash";
    private static final String EDNOVAS_CHANNEL_ID = "ClashVpnServiceChannel";
    private static final String EDNOVAS_CHANNEL_NAME = "Clash VPN Service";
    private static final String EDNOVAS_OLD_TILE = "custom(com.ednovas.clash/.services.VpnTileService)";
    private static final String EDNOVAS_NEW_TILE = "custom(com.jellystar.lights/.EdnovasTileService)";
    private static final int USER_LOCKED_IMPORTANCE_FLAG = 4;

    private static IBinder cachedBinder;
    private static Method getServiceMethod;

    // Cached Android framework Binder proxies (direct IPC, zero subprocess / pipe FD SELinux issues)
    private static volatile Object cachedAtm;
    private static volatile Method atmStartActivityAsUser;
    private static volatile Method atmGetTasks;

    private static volatile Object cachedAm;
    private static volatile Method amBroadcastIntentWithFeature;
    private static volatile Method amStartService;
    private static volatile Method amGetContentProviderExternal;
    private static volatile Method amRemoveContentProviderExternalAsUser;
    private static volatile Method cpCallMethod;
    private static volatile Field cpHolderProviderField;

    private static volatile Object cachedPm;
    private static volatile Method pmResolveIntent;
    private static volatile Method pmQueryIntentActivities;
    private static volatile Method pmSetComponentEnabledSetting;
    private static volatile Method pmGetPackageUid;

    private static volatile Object cachedNm;
    private static volatile Method nmGetChannelsForPackage;
    private static volatile Method nmUpdateChannelForPackage;
    private static volatile Method nmCreateChannelsForPackage;

    private static volatile Object cachedPower;
    private static volatile Method powerIsInteractive;
    private static volatile Method powerIsPowerSaveMode;
    private static volatile Method powerWakeUp;

    private static volatile Object cachedInputMgr;
    private static volatile Method inputInjectEvent;

    private static volatile Object cachedVibMgr;
    private static volatile Method vibMgrVibrate;
    private static final IBinder VIB_TOKEN = new Binder();
    private static volatile Object cachedCapVibAttrs;
    private static volatile CombinedVibration vibLight15;
    private static volatile CombinedVibration vibCrisp24;
    private static volatile CombinedVibration vibStrong36;

    // Cached Android 17 NFC Binder proxies (direct IPC for NFC toggle, THN31 Type-A emulation, payment info)
    private static volatile Object cachedNfc;
    private static volatile Method nfcGetState;
    private static volatile Method nfcEnable;
    private static volatile Method nfcDisable;
    private static volatile Method nfcIsReaderOptionEnabled;
    private static volatile Method nfcEnableReaderOption;
    private static volatile Method nfcEmulateNfcATag;
    private static volatile Method nfcGetCardEmulationInterface;
    private static volatile Object cachedNfcCe;
    private static volatile Method nfcCeGetPreferredPaymentService;
    private static volatile Method apduServiceGetComponent;

    // Cached Android 17 IUsbManager Binder proxy (direct IPC for Charging vs MTP toggle)
    private static volatile Object cachedUsbMgr;
    private static volatile Method usbGetCurrentFunctions;
    private static volatile Method usbSetCurrentFunctions;
    private static final AtomicInteger USB_OP_COUNT = new AtomicInteger(1);

    private static final ConcurrentHashMap<String, ComponentName> LAUNCHER_CACHE = new ConcurrentHashMap<>();

    // Side-key & capacitive haptic state
    private static final Object KEY_LOCK = new Object();
    private static String shortAction = "APP:me.yetone.alma";
    private static String doubleAction = "NONE";
    private static String longAction = "NONE";
    private static boolean wakeOnPress = true;
    private static volatile int capHapticMs = DEFAULT_CAP_HAPTIC_MS;
    private static volatile long lastCapKeyUptimeMs = 0L;
    private static long lastSideKeyUpMs = 0L;

    private static final int CAP_BATCH_BUF_BYTES = 24 * 170; // 4080 B aligned aarch64 input_event batch
    private static final Object CAP_WATCH_LOCK = new Object();
    private static volatile boolean capWatcherActive = false;
    private static boolean capWakePending = false;
    private static FileDescriptor capWakeReadFd;
    private static FileDescriptor capWakeWriteFd;
    private static final byte[] CAP_WAKE_BYTE = new byte[]{1};
    private static final byte[] CAP_DRAIN_BUF = new byte[16];

    private static final AtomicBoolean FREEZE_INFLIGHT = new AtomicBoolean(false);
    private static final Set<String> FREEZE_PROTECTED_PKGS = new HashSet<>(Arrays.asList(
        "android",
        "com.android.systemui",
        "com.android.phone",
        "com.android.nfc",
        "com.android.bluetooth",
        "com.android.launcher3",
        "com.rama.mako",
        "com.jellystar.lights",
        "com.kingzcheung.xime",
        "de.danoeh.antennapod",
        "moe.ouom.neriplayer",
        "me.yetone.alma",
        "com.ednovas.clash"
    ));
    private static final String[] FREEZE_HEAVY_HOGS = {
        "com.eg.android.AlipayGphone",
        "com.taobao.taobao",
        "com.jingdong.app.mall",
        "com.xunmeng.pinduoduo",
        "com.ss.android.ugc.aweme",
        "com.xingin.xhs",
        "tv.danmaku.bili",
        "com.autonavi.minimap",
        "com.sankuai.meituan",
        "com.baidu.BaiduMap",
        "com.zhihu.android"
    };

    private static final Object HAPTIC_SIGNAL = new Object();
    private static volatile int pendingHapticMs = 0;
    private static volatile boolean pendingHapticBypassScreenCheck = false;

    // 2000mAh LED belt state & low-battery / Battery Saver protection
    private static final Object LED_LOCK = new Object();
    private static volatile boolean ledBatteryGuard = true;
    private static volatile boolean ledActive = false;
    private static int ledUserMask = 0;
    private static int ledUserB255 = 0;
    private static int ledUserMode = 0; // 0 = Always-On, 1 = Breath
    private static volatile String ledThrottleState = "NONE"; // NONE | SAVER | LOW_OFF
    private static ScheduledFuture<?> ledBatteryMonitorFuture;

    // NFC Door Card & 0mA Screen-Off RF Polling Guard state (event-driven via IDisplayManagerCallback, 0 idle polling)
    private static final Object NFC_LOCK = new Object();
    private static volatile boolean nfcRfGuard = true;
    private static volatile boolean nfcGuardPausedReader = false;
    private static volatile boolean nfcEmulateActive = false;
    private static volatile String nfcActiveUid = "";
    private static volatile String nfcActiveAtqa = "0400";
    private static volatile String nfcActiveSak = "08";
    private static volatile Boolean lastDisplayInteractive = null;
    private static volatile Binder displayCallbackBinder;
    private static ScheduledFuture<?> nfcRfGuardFuture;

    // Event-driven Mako Launcher active theme -> Settings.Global.jellystar_recents_bg sync
    private static final Object MAKO_BG_LOCK = new Object();
    private static volatile FileObserver makoPrefsObserver;
    private static ScheduledFuture<?> makoSyncFuture;
    private static volatile Integer lastSyncedRecentsBg = null;
    private static volatile Integer lastSyncedCapHapticMs = null;
    private static final AtomicBoolean MAKO_ATTACH_INFLIGHT = new AtomicBoolean(false);
    private static final Map<String, Integer> MAKO_THEME_BG = buildMakoThemeBgMap();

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

    private static final ScheduledThreadPoolExecutor TIMER;
    private static final ExecutorService ACTION_EXEC;
    static {
        TIMER = new ScheduledThreadPoolExecutor(1, r -> {
            Thread t = new Thread(r, "ledbeltd-timer");
            t.setDaemon(true);
            return t;
        });
        TIMER.setRemoveOnCancelPolicy(true);
        ACTION_EXEC = new ThreadPoolExecutor(
            0, 1, 30L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(16),
            r -> {
                Thread t = new Thread(r, "sidekey-action");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.DiscardOldestPolicy()
        );
    }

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
                } else if ("startService".equals(m.getName()) && m.getParameterCount() == 7) {
                    amStartService = m;
                } else if ("getContentProviderExternal".equals(m.getName()) && m.getParameterCount() == 4) {
                    amGetContentProviderExternal = m;
                } else if ("removeContentProviderExternalAsUser".equals(m.getName()) && m.getParameterCount() == 3) {
                    amRemoveContentProviderExternalAsUser = m;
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
            pmGetPackageUid = pm.getClass().getMethod(
                "getPackageUid", String.class, long.class, int.class);
            cachedPm = pm;
        }
        return cachedPm;
    }

    private static synchronized Object getNm(boolean refresh) throws Exception {
        if (refresh || cachedNm == null) {
            IBinder b = rawGetService("notification");
            if (b == null) return null;
            Class<?> stub = Class.forName("android.app.INotificationManager$Stub");
            Object nm = stub.getMethod("asInterface", IBinder.class).invoke(null, b);
            Class<?> plsCls = Class.forName("android.content.pm.ParceledListSlice");
            nmGetChannelsForPackage = nm.getClass().getMethod(
                "getNotificationChannelsForPackage", String.class, int.class, boolean.class);
            nmUpdateChannelForPackage = nm.getClass().getMethod(
                "updateNotificationChannelForPackage", String.class, int.class, NotificationChannel.class);
            nmCreateChannelsForPackage = nm.getClass().getMethod(
                "createNotificationChannelsForPackage", String.class, int.class, plsCls);
            cachedNm = nm;
        }
        return cachedNm;
    }

    private static synchronized Object getPower(boolean refresh) throws Exception {
        if (refresh || cachedPower == null) {
            IBinder b = rawGetService("power");
            if (b == null) return null;
            Class<?> stub = Class.forName("android.os.IPowerManager$Stub");
            Object pwr = stub.getMethod("asInterface", IBinder.class).invoke(null, b);
            powerIsInteractive = pwr.getClass().getMethod("isInteractive");
            try {
                powerIsPowerSaveMode = pwr.getClass().getMethod("isPowerSaveMode");
            } catch (NoSuchMethodException ignored) {
                powerIsPowerSaveMode = null;
            }
            powerWakeUp = pwr.getClass().getMethod(
                "wakeUp", long.class, int.class, String.class, String.class);
            cachedPower = pwr;
        }
        return cachedPower;
    }

    private static synchronized Object getVibMgr(boolean refresh) throws Exception {
        if (refresh || cachedVibMgr == null) {
            IBinder b = rawGetService("vibrator_manager");
            if (b == null) return null;
            Class<?> stub = Class.forName("android.os.IVibratorManagerService$Stub");
            Object vm = stub.getMethod("asInterface", IBinder.class).invoke(null, b);
            for (Method m : vm.getClass().getMethods()) {
                if ("vibrate".equals(m.getName()) && m.getParameterCount() == 7) {
                    vibMgrVibrate = m;
                    break;
                }
            }
            if (cachedCapVibAttrs == null) {
                cachedCapVibAttrs = VibrationAttributes.createForUsage(
                    VibrationAttributes.USAGE_HARDWARE_FEEDBACK);
            }
            cachedVibMgr = vm;
        }
        return cachedVibMgr;
    }

    private static synchronized Object getNfc(boolean refresh) throws Exception {
        if (refresh || cachedNfc == null) {
            IBinder b = rawGetService("nfc");
            if (b == null) return null;
            Class<?> stub = Class.forName("android.nfc.INfcAdapter$Stub");
            Object nfc = stub.getMethod("asInterface", IBinder.class).invoke(null, b);
            nfcGetState = nfc.getClass().getMethod("getState");
            nfcEnable = nfc.getClass().getMethod("enable", String.class);
            nfcDisable = nfc.getClass().getMethod("disable", boolean.class, String.class);
            try {
                nfcIsReaderOptionEnabled = nfc.getClass().getMethod("isReaderOptionEnabled");
                nfcEnableReaderOption = nfc.getClass().getMethod("enableReaderOption", boolean.class, String.class);
            } catch (NoSuchMethodException ignored) {
                nfcIsReaderOptionEnabled = null;
                nfcEnableReaderOption = null;
            }
            try {
                nfcEmulateNfcATag = nfc.getClass().getMethod(
                    "emulateNfcATag", boolean.class, byte.class, byte.class, byte.class,
                    byte[].class, byte.class, byte[].class);
            } catch (NoSuchMethodException ignored) {
                nfcEmulateNfcATag = null;
            }
            try {
                nfcGetCardEmulationInterface = nfc.getClass().getMethod("getNfcCardEmulationInterface");
            } catch (NoSuchMethodException ignored) {
                nfcGetCardEmulationInterface = null;
            }
            cachedNfc = nfc;
            cachedNfcCe = null;
        }
        return cachedNfc;
    }

    private static synchronized Object getNfcCe(boolean refresh) throws Exception {
        Object nfc = getNfc(refresh);
        if (nfc == null || nfcGetCardEmulationInterface == null) return null;
        if (refresh || cachedNfcCe == null) {
            Object ce = nfcGetCardEmulationInterface.invoke(nfc);
            if (ce != null) {
                try {
                    nfcCeGetPreferredPaymentService = ce.getClass().getMethod(
                        "getPreferredPaymentService", int.class);
                } catch (NoSuchMethodException ignored) {
                    nfcCeGetPreferredPaymentService = null;
                }
            }
            cachedNfcCe = ce;
        }
        return cachedNfcCe;
    }

    private static synchronized Object getUsbMgr(boolean refresh) throws Exception {
        if (refresh || cachedUsbMgr == null) {
            IBinder b = rawGetService("usb");
            if (b == null) return null;
            Class<?> stub = Class.forName("android.hardware.usb.IUsbManager$Stub");
            Object usb = stub.getMethod("asInterface", IBinder.class).invoke(null, b);
            usbGetCurrentFunctions = usb.getClass().getMethod("getCurrentFunctions");
            Method setFn = null;
            try {
                setFn = usb.getClass().getMethod("setCurrentFunctions", long.class, int.class);
            } catch (NoSuchMethodException ignored) {
                try {
                    setFn = usb.getClass().getMethod("setCurrentFunctions", long.class);
                } catch (NoSuchMethodException ignored2) {}
            }
            usbSetCurrentFunctions = setFn;
            cachedUsbMgr = usb;
        }
        return cachedUsbMgr;
    }

    private static long usbGetFunctionsDirect() {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object usb = getUsbMgr(attempt > 0);
                if (usb != null && usbGetCurrentFunctions != null) {
                    return (Long) usbGetCurrentFunctions.invoke(usb);
                }
            } catch (Exception e) {
                cachedUsbMgr = null;
            }
        }
        return -1L;
    }

    private static boolean usbSetFunctionsDirect(long functions) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object usb = getUsbMgr(attempt > 0);
                if (usb == null || usbSetCurrentFunctions == null) return false;
                if (usbSetCurrentFunctions.getParameterCount() == 2) {
                    int opId = USB_OP_COUNT.incrementAndGet();
                    usbSetCurrentFunctions.invoke(usb, functions, opId);
                } else {
                    usbSetCurrentFunctions.invoke(usb, functions);
                }
                return true;
            } catch (Exception e) {
                System.err.println("ledbeltd: setCurrentFunctions err (attempt " + attempt + "): " + e);
                cachedUsbMgr = null;
            }
        }
        return false;
    }

    private static int nfcGetStateDirect() {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object nfc = getNfc(attempt > 0);
                if (nfc != null && nfcGetState != null) {
                    return (Integer) nfcGetState.invoke(nfc);
                }
            } catch (Exception e) {
                cachedNfc = null;
            }
        }
        return 0;
    }

    private static boolean nfcIsReaderOnDirect() {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object nfc = getNfc(attempt > 0);
                if (nfc != null && nfcIsReaderOptionEnabled != null) {
                    return (Boolean) nfcIsReaderOptionEnabled.invoke(nfc);
                }
            } catch (Exception e) {
                cachedNfc = null;
            }
        }
        return true;
    }

    private static boolean nfcSetReaderOnDirect(boolean enabled) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object nfc = getNfc(attempt > 0);
                if (nfc != null && nfcEnableReaderOption != null) {
                    return (Boolean) nfcEnableReaderOption.invoke(nfc, enabled, "android");
                }
            } catch (Exception e) {
                cachedNfc = null;
            }
        }
        return false;
    }

    private static boolean nfcSetEnabledDirect(boolean enable) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object nfc = getNfc(attempt > 0);
                if (nfc == null) return false;
                boolean ok = enable
                    ? (Boolean) nfcEnable.invoke(nfc, "android")
                    : (Boolean) nfcDisable.invoke(nfc, true, "android");
                if (ok) {
                    synchronized (NFC_LOCK) {
                        if (!enable) {
                            nfcGuardPausedReader = false;
                            nfcEmulateActive = false;
                            cancelPendingNfcRfGuardSyncLocked();
                        } else if (nfcRfGuard && !isScreenInteractive()) {
                            scheduleNfcRfGuardSync(NFC_SCREEN_OFF_DEBOUNCE_MS);
                        }
                    }
                    saveKeyConfig();
                }
                return ok;
            } catch (Exception e) {
                cachedNfc = null;
            }
        }
        return false;
    }

    private static String nfcGetPreferredPaymentPkg() {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object ce = getNfcCe(attempt > 0);
                if (ce == null || nfcCeGetPreferredPaymentService == null) return "none";
                Object apduInfo = nfcCeGetPreferredPaymentService.invoke(ce, 0);
                if (apduInfo == null) return "none";
                if (apduServiceGetComponent == null) {
                    apduServiceGetComponent = apduInfo.getClass().getMethod("getComponent");
                }
                Object cnObj = apduServiceGetComponent.invoke(apduInfo);
                if (cnObj instanceof ComponentName) {
                    return ((ComponentName) cnObj).getPackageName();
                }
                return "none";
            } catch (Exception e) {
                cachedNfcCe = null;
            }
        }
        return "none";
    }

    private static byte[] parseHexBytes(String hex) {
        if (hex == null || (hex.length() & 1) != 0) return null;
        int len = hex.length() / 2;
        byte[] out = new byte[len];
        for (int i = 0; i < len; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) return null;
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static int nfcEmulateTypeADirect(boolean enable, String uidHex, String atqaHex, String sakHex) {
        byte[] uidBytes = enable ? parseHexBytes(uidHex) : new byte[0];
        byte[] atqaBytes = enable ? parseHexBytes(atqaHex) : new byte[]{0, 0};
        byte[] sakBytes = enable ? parseHexBytes(sakHex) : new byte[]{0};
        if (enable) {
            if (uidBytes == null || (uidBytes.length != 4 && uidBytes.length != 7 && uidBytes.length != 10)) {
                return -2;
            }
            if (atqaBytes == null || atqaBytes.length != 2) return -2;
            if (sakBytes == null || sakBytes.length != 1) return -2;
        }
        // THN31 / NfcOemExtension convention (verified in TmsNfcAdapter): sdd=atqa[1], plat=atqa[0]
        byte sdd = enable ? atqaBytes[1] : 0;
        byte plat = enable ? atqaBytes[0] : 0;
        byte sak = enable ? sakBytes[0] : 0;
        byte[] empty = new byte[0];
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object nfc = getNfc(attempt > 0);
                if (nfc == null || nfcEmulateNfcATag == null) return -1;
                int rc = (Integer) nfcEmulateNfcATag.invoke(
                    nfc, enable, sdd, plat, sak, uidBytes, (byte) 0, empty);
                if (rc == 0) {
                    synchronized (NFC_LOCK) {
                        nfcEmulateActive = enable;
                        if (enable) {
                            nfcActiveUid = uidHex.toUpperCase(Locale.ROOT);
                            nfcActiveAtqa = atqaHex.toUpperCase(Locale.ROOT);
                            nfcActiveSak = sakHex.toUpperCase(Locale.ROOT);
                        }
                    }
                    saveKeyConfig();
                }
                return rc;
            } catch (Exception e) {
                System.err.println("ledbeltd: emulateNfcATag err: " + e);
                cachedNfc = null;
            }
        }
        return -1;
    }

    private static void cancelPendingNfcRfGuardSyncLocked() {
        if (nfcRfGuardFuture != null) {
            nfcRfGuardFuture.cancel(false);
            nfcRfGuardFuture = null;
        }
    }

    private static void scheduleNfcRfGuardSync(long delayMs) {
        synchronized (NFC_LOCK) {
            cancelPendingNfcRfGuardSyncLocked();
            nfcRfGuardFuture = TIMER.schedule(
                LedBeltDaemon::syncNfcRfGuardOnce,
                Math.max(0L, delayMs),
                TimeUnit.MILLISECONDS);
        }
    }

    private static void syncNfcRfGuardOnce() {
        synchronized (NFC_LOCK) {
            nfcRfGuardFuture = null;
            boolean interactive = isScreenInteractive();
            lastDisplayInteractive = interactive;
            updateCapWatcherGate(interactive);

            if (!nfcRfGuard) {
                if (nfcGuardPausedReader) {
                    if (nfcGetStateDirect() == NFC_STATE_ON) {
                        nfcSetReaderOnDirect(true);
                    }
                    nfcGuardPausedReader = false;
                    saveKeyConfig();
                }
                return;
            }

            if (interactive) {
                if (nfcGuardPausedReader) {
                    int state = nfcGetStateDirect();
                    if (state == NFC_STATE_ON) {
                        nfcSetReaderOnDirect(true);
                    }
                    nfcGuardPausedReader = false;
                    saveKeyConfig();
                }
                return;
            }

            // Display is OFF and RF guard is enabled
            if (nfcGuardPausedReader) {
                return;
            }
            int state = nfcGetStateDirect();
            if (state != NFC_STATE_ON) {
                return;
            }
            if (!nfcIsReaderOnDirect() || nfcSetReaderOnDirect(false)) {
                nfcGuardPausedReader = true;
                saveKeyConfig();
            }
        }
    }

    private static void onDisplayStateSignal() {
        if (makoPrefsObserver == null) {
            ensureMakoWatcherAttachedAsync();
        }
        boolean interactive = isScreenInteractive();
        updateCapWatcherGate(interactive);
        synchronized (NFC_LOCK) {
            Boolean prev = lastDisplayInteractive;
            lastDisplayInteractive = interactive;
            if (interactive) {
                // Cancel any pending sleep guard immediately and restore reader if paused
                cancelPendingNfcRfGuardSyncLocked();
                if (nfcGuardPausedReader || !nfcRfGuard) {
                    scheduleNfcRfGuardSync(0L);
                }
            } else {
                // Debounced single-shot RF guard when screen transitions OFF (or first OFF check)
                if (nfcRfGuard && !nfcGuardPausedReader && (prev == null || prev.booleanValue() || nfcRfGuardFuture == null)) {
                    scheduleNfcRfGuardSync(NFC_SCREEN_OFF_DEBOUNCE_MS);
                }
            }
        }
    }

    private static boolean registerDisplayStateWatcher() {
        if (displayCallbackBinder != null) return true;
        try {
            IBinder dmBinder = rawGetService("display");
            if (dmBinder == null) return false;

            Binder cb = new Binder() {
                @Override
                protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                        throws RemoteException {
                    if (code == IBinder.FIRST_CALL_TRANSACTION) {
                        data.enforceInterface("android.hardware.display.IDisplayManagerCallback");
                        data.readInt(); // displayId
                        int event = data.readInt();
                        if ((event & (int) DISPLAY_EVENT_STATE_MASK) != 0) {
                            onDisplayStateSignal();
                        }
                        return true;
                    }
                    return super.onTransact(code, data, reply, flags);
                }
            };
            cb.attachInterface(null, "android.hardware.display.IDisplayManagerCallback");

            int txMask = 5;
            try {
                Class<?> stubCls = Class.forName("android.hardware.display.IDisplayManager$Stub");
                Field f = stubCls.getDeclaredField("TRANSACTION_registerCallbackWithEventMask");
                f.setAccessible(true);
                txMask = f.getInt(null);
            } catch (Throwable ignored) {}

            long mask = DISPLAY_EVENT_STATE_MASK;
            try {
                Class<?> dmgCls = Class.forName("android.hardware.display.DisplayManagerGlobal");
                Field f1 = dmgCls.getField("INTERNAL_EVENT_FLAG_DISPLAY_STATE");
                Field f2 = dmgCls.getField("INTERNAL_EVENT_FLAG_DISPLAY_COMMITTED_STATE_CHANGED");
                mask = f1.getLong(null) | f2.getLong(null);
            } catch (Throwable ignored) {}

            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken("android.hardware.display.IDisplayManager");
                data.writeStrongBinder(cb);
                data.writeLong(mask);
                dmBinder.transact(txMask, data, reply, 0);
                reply.readException();
                displayCallbackBinder = cb;
                return true;
            } finally {
                reply.recycle();
                data.recycle();
            }
        } catch (Throwable e) {
            System.err.println("ledbeltd: display watcher reg err: " + e);
            return false;
        }
    }

    private static void initNfcSupport() {
        Thread t = new Thread(() -> {
            boolean gotNfc = false;
            boolean gotDisplay = false;
            for (int i = 0; i < 15; i++) {
                if (!gotDisplay) {
                    gotDisplay = registerDisplayStateWatcher();
                }
                if (!gotNfc) {
                    int st = nfcGetStateDirect();
                    if (st > 0) {
                        gotNfc = true;
                        synchronized (NFC_LOCK) {
                            if (nfcGuardPausedReader && (isScreenInteractive() || !nfcRfGuard)) {
                                if (st == NFC_STATE_ON) {
                                    nfcSetReaderOnDirect(true);
                                }
                                nfcGuardPausedReader = false;
                                saveKeyConfig();
                            }
                            if (nfcEmulateActive && st == NFC_STATE_ON && !nfcActiveUid.isEmpty()) {
                                nfcEmulateTypeADirect(true, nfcActiveUid, nfcActiveAtqa, nfcActiveSak);
                            }
                        }
                        syncNfcRfGuardOnce();
                    }
                }
                if (gotNfc && gotDisplay) {
                    return;
                }
                try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
            }
        }, "nfc-init");
        t.setDaemon(true);
        t.start();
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

    private static boolean isScreenInteractive() {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object pwr = getPower(attempt > 0);
                if (pwr != null && powerIsInteractive != null) {
                    return (Boolean) powerIsInteractive.invoke(pwr);
                }
            } catch (Exception e) {
                cachedPower = null;
            }
        }
        String br = readSmallFile("/sys/class/leds/lcd-backlight/brightness");
        return !br.isEmpty() && !"0".equals(br);
    }

    private static boolean isScreenOff() {
        return !isScreenInteractive();
    }

    private static boolean isPowerSaveModeActive() {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object pwr = getPower(attempt > 0);
                if (pwr != null && powerIsPowerSaveMode != null) {
                    return (Boolean) powerIsPowerSaveMode.invoke(pwr);
                }
            } catch (Exception e) {
                cachedPower = null;
            }
        }
        return false;
    }

    private static CombinedVibration getCachedCapVibration(int durationMs) {
        if (durationMs == 15) {
            CombinedVibration v = vibLight15;
            if (v == null) {
                v = CombinedVibration.createParallel(
                    VibrationEffect.createOneShot(15L, VibrationEffect.DEFAULT_AMPLITUDE));
                vibLight15 = v;
            }
            return v;
        }
        if (durationMs == 24) {
            CombinedVibration v = vibCrisp24;
            if (v == null) {
                v = CombinedVibration.createParallel(
                    VibrationEffect.createOneShot(24L, VibrationEffect.DEFAULT_AMPLITUDE));
                vibCrisp24 = v;
            }
            return v;
        }
        if (durationMs == 36) {
            CombinedVibration v = vibStrong36;
            if (v == null) {
                v = CombinedVibration.createParallel(
                    VibrationEffect.createOneShot(36L, VibrationEffect.DEFAULT_AMPLITUDE));
                vibStrong36 = v;
            }
            return v;
        }
        return CombinedVibration.createParallel(
            VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE));
    }

    private static boolean writeSmallSysfs(String path, String value) {
        File f = new File(path);
        if (!f.exists()) return false;
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(value.getBytes(StandardCharsets.US_ASCII));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void vibrateOneShotDirect(int durationMs) {
        if (durationMs <= 0) return;
        CombinedVibration effect = getCachedCapVibration(durationMs);
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object vm = getVibMgr(attempt > 0);
                if (vm != null && vibMgrVibrate != null) {
                    vibMgrVibrate.invoke(
                        vm, 0, 0, "android", effect, cachedCapVibAttrs, "jellystar-capkey", VIB_TOKEN);
                    return;
                }
            } catch (Exception e) {
                cachedVibMgr = null;
            }
        }
        // Direct kernel sysfs fallback if VibratorManagerService is not yet ready
        String msStr = Integer.toString(durationMs);
        if (writeSmallSysfs("/sys/class/leds/vibrator/duration", msStr)) {
            writeSmallSysfs("/sys/class/leds/vibrator/activate", "1");
        } else {
            writeSmallSysfs("/sys/class/timed_output/vibrator/enable", msStr);
        }
    }

    private static void startHapticWorker() {
        Thread t = new Thread(() -> {
            while (true) {
                final int dur;
                final boolean bypassScreen;
                synchronized (HAPTIC_SIGNAL) {
                    while (pendingHapticMs <= 0) {
                        try {
                            HAPTIC_SIGNAL.wait();
                        } catch (InterruptedException ignored) {}
                    }
                    dur = pendingHapticMs;
                    bypassScreen = pendingHapticBypassScreenCheck;
                    pendingHapticMs = 0;
                    pendingHapticBypassScreenCheck = false;
                }
                // Screen-off pocket guard: capacitive keys NEVER buzz or wake when display is OFF
                if (!bypassScreen && !isScreenInteractive()) {
                    continue;
                }
                vibrateOneShotDirect(dur);
            }
        }, "capkey-haptic");
        t.setDaemon(true);
        t.start();
    }

    private static void requestCapHaptic(int durationMs, boolean bypassScreenCheck) {
        if (durationMs <= 0) return;
        synchronized (HAPTIC_SIGNAL) {
            pendingHapticMs = durationMs;
            pendingHapticBypassScreenCheck = bypassScreenCheck;
            HAPTIC_SIGNAL.notify();
        }
    }

    private static void onCapacitiveKeyDown() {
        if (makoPrefsObserver == null) {
            ensureMakoWatcherAttachedAsync();
        }
        int dur = capHapticMs;
        if (dur <= 0) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastCapKeyUptimeMs < CAP_DEBOUNCE_MS) return;
        lastCapKeyUptimeMs = now;
        requestCapHaptic(dur, false);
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

    private static String getForegroundPackageName() {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object atm = getAtm(attempt > 0);
                if (atm == null || atmGetTasks == null) return "";
                Object listObj = atmGetTasks.invoke(atm, 1, false, false, 0);
                if (listObj instanceof List) {
                    List<?> list = (List<?>) listObj;
                    if (!list.isEmpty() && list.get(0) instanceof ActivityManager.RunningTaskInfo) {
                        ActivityManager.RunningTaskInfo ti = (ActivityManager.RunningTaskInfo) list.get(0);
                        if (ti.topActivity != null && ti.topActivity.getPackageName() != null) {
                            return ti.topActivity.getPackageName();
                        }
                    }
                }
                return "";
            } catch (Exception e) {
                cachedAtm = null;
            }
        }
        return "";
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

    private static int readBatteryCapacityPct() {
        String s = readSmallFile("/sys/class/power_supply/battery/capacity");
        if (s.isEmpty()) s = readSmallFile("/sys/class/power_supply/BAT0/capacity");
        if (!s.isEmpty()) {
            try {
                int pct = Integer.parseInt(s);
                if (pct >= 0 && pct <= 100) return pct;
            } catch (NumberFormatException ignored) {}
        }
        return 100;
    }

    private static boolean isBatteryChargingOrFull() {
        String st = readSmallFile("/sys/class/power_supply/battery/status");
        if (st.isEmpty()) st = readSmallFile("/sys/class/power_supply/BAT0/status");
        return "Charging".equalsIgnoreCase(st) || "Full".equalsIgnoreCase(st);
    }

    private static boolean applyLedHalMode(int mask, int b255, int mode) {
        if (mask <= 0 || b255 <= 0) {
            return callAlwaysOnWhite(0, 0);
        }
        return (mode == 1) ? callBreathWhite(mask, b255) : callAlwaysOnWhite(mask, b255);
    }

    private static void stopLedBatteryMonitorLocked() {
        if (ledBatteryMonitorFuture != null) {
            ledBatteryMonitorFuture.cancel(false);
            ledBatteryMonitorFuture = null;
        }
    }

    private static void ensureLedBatteryMonitorLocked() {
        if (ledActive && ledBatteryGuard) {
            if (ledBatteryMonitorFuture == null || ledBatteryMonitorFuture.isDone()) {
                ledBatteryMonitorFuture = TIMER.scheduleWithFixedDelay(
                    LedBeltDaemon::checkLedBatteryProtectionTick,
                    LED_BATTERY_CHECK_MS, LED_BATTERY_CHECK_MS, TimeUnit.MILLISECONDS);
            }
        } else {
            stopLedBatteryMonitorLocked();
        }
    }

    private static void checkLedBatteryProtectionTick() {
        synchronized (LED_LOCK) {
            if (!ledActive || !ledBatteryGuard) {
                stopLedBatteryMonitorLocked();
                return;
            }
            boolean charging = isBatteryChargingOrFull();
            int cap = charging ? 100 : readBatteryCapacityPct();
            if (!charging && cap <= LED_CRITICAL_BATTERY_OFF_PCT) {
                // Critical <=15% on 2000mAh battery: auto-shutoff LED belt to prevent draining dry
                callAlwaysOnWhite(0, 0);
                ledActive = false;
                ledThrottleState = "LOW_OFF";
                stopLedBatteryMonitorLocked();
                return;
            }
            boolean saver = !charging && (cap <= LED_LOW_BATTERY_DIM_PCT || isPowerSaveModeActive());
            if (saver) {
                if (!"SAVER".equals(ledThrottleState)) {
                    int reducedB255 = Math.min(ledUserB255, LED_SAVER_MAX_B255);
                    if (callBreathWhite(ledUserMask, Math.max(1, reducedB255))) {
                        ledThrottleState = "SAVER";
                    }
                }
            } else if ("SAVER".equals(ledThrottleState)) {
                // Clean state restoration once battery recovers / charger connected / Battery Saver off
                if (applyLedHalMode(ledUserMask, ledUserB255, ledUserMode)) {
                    ledThrottleState = "NONE";
                }
            }
        }
    }

    private static boolean setUserLedBeltState(int mask, int b255, int mode) {
        synchronized (LED_LOCK) {
            if (mask <= 0 || b255 <= 0) {
                stopLedBatteryMonitorLocked();
                ledActive = false;
                ledUserMask = 0;
                ledUserB255 = 0;
                ledThrottleState = "NONE";
                return callAlwaysOnWhite(0, 0);
            }

            ledUserMask = mask;
            ledUserB255 = b255;
            ledUserMode = mode;

            boolean useSaver = false;
            if (ledBatteryGuard && !isBatteryChargingOrFull()) {
                int cap = readBatteryCapacityPct();
                if (cap <= LED_LOW_BATTERY_DIM_PCT || isPowerSaveModeActive()) {
                    useSaver = true;
                }
            }

            boolean ok;
            if (useSaver) {
                int reducedB255 = Math.min(b255, LED_SAVER_MAX_B255);
                ok = callBreathWhite(mask, Math.max(1, reducedB255));
                if (ok) {
                    ledActive = true;
                    ledThrottleState = "SAVER";
                }
            } else {
                ok = applyLedHalMode(mask, b255, mode);
                if (ok) {
                    ledActive = true;
                    ledThrottleState = "NONE";
                }
            }
            ensureLedBatteryMonitorLocked();
            return ok;
        }
    }

    private static void setLedBatteryGuardEnabled(boolean enabled) {
        synchronized (LED_LOCK) {
            ledBatteryGuard = enabled;
            if (!enabled) {
                stopLedBatteryMonitorLocked();
                if (ledActive && "SAVER".equals(ledThrottleState)) {
                    if (applyLedHalMode(ledUserMask, ledUserB255, ledUserMode)) {
                        ledThrottleState = "NONE";
                    }
                } else if (!ledActive) {
                    ledThrottleState = "NONE";
                }
            } else if (ledActive) {
                ensureLedBatteryMonitorLocked();
                checkLedBatteryProtectionTick();
            }
        }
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
            case "NFC_TOGGLE":
            case "NFC_HUB":
            case "ALIPAY_SCAN":
            case "USB_TOGGLE":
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

    private static int clampCapHapticMs(int ms) {
        if (ms <= 0) return 0;
        return Math.min(ms, MAX_CAP_HAPTIC_MS);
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
                String hm = props.getProperty("cap_haptic_ms", Integer.toString(DEFAULT_CAP_HAPTIC_MS)).trim();
                String lg = props.getProperty("led_guard", "1").trim();
                String nrg = props.getProperty("nfc_rf_guard", "1").trim();
                String npr = props.getProperty("nfc_paused_reader", "0").trim();
                String nea = props.getProperty("nfc_emu_on", "0").trim();
                String nuid = props.getProperty("nfc_emu_uid", "").trim().toUpperCase(Locale.ROOT);
                String natqa = props.getProperty("nfc_emu_atqa", "0400").trim().toUpperCase(Locale.ROOT);
                String nsak = props.getProperty("nfc_emu_sak", "08").trim().toUpperCase(Locale.ROOT);
                shortAction = isValidAction(s) ? s : "APP:me.yetone.alma";
                doubleAction = isValidAction(d) ? d : "NONE";
                longAction = isValidAction(l) ? l : "NONE";
                wakeOnPress = !"0".equals(w);
                try {
                    capHapticMs = clampCapHapticMs(Integer.parseInt(hm));
                } catch (NumberFormatException ignored) {
                    capHapticMs = DEFAULT_CAP_HAPTIC_MS;
                }
                ledBatteryGuard = !"0".equals(lg);
                nfcRfGuard = !"0".equals(nrg);
                nfcGuardPausedReader = "1".equals(npr);
                nfcEmulateActive = "1".equals(nea) && nuid.matches("[0-9A-F]{8}|[0-9A-F]{14}|[0-9A-F]{20}");
                nfcActiveUid = nfcEmulateActive ? nuid : "";
                nfcActiveAtqa = natqa.matches("[0-9A-F]{4}") ? natqa : "0400";
                nfcActiveSak = nsak.matches("[0-9A-F]{2}") ? nsak : "08";
            }
        } catch (Exception e) {
            System.err.println("ledbeltd: loadKeyConfig err: " + e.getMessage());
        }
        updateCapWatcherGate();
    }

    private static void saveKeyConfig() {
        String content;
        synchronized (KEY_LOCK) {
            content = "short=" + shortAction + "\n"
                + "double=" + doubleAction + "\n"
                + "long=" + longAction + "\n"
                + "wake=" + (wakeOnPress ? "1" : "0") + "\n"
                + "cap_haptic_ms=" + capHapticMs + "\n"
                + "led_guard=" + (ledBatteryGuard ? "1" : "0") + "\n"
                + "nfc_rf_guard=" + (nfcRfGuard ? "1" : "0") + "\n"
                + "nfc_paused_reader=" + (nfcGuardPausedReader ? "1" : "0") + "\n"
                + "nfc_emu_on=" + (nfcEmulateActive ? "1" : "0") + "\n"
                + "nfc_emu_uid=" + nfcActiveUid + "\n"
                + "nfc_emu_atqa=" + nfcActiveAtqa + "\n"
                + "nfc_emu_sak=" + nfcActiveSak + "\n";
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
                if ("NFC_TOGGLE".equals(action)) {
                    sendBroadcastDirect(new Intent("com.jellystar.lights.ACTION_TOGGLE_NFC")
                        .setComponent(new ComponentName("com.jellystar.lights", "com.jellystar.lights.ToggleReceiver"))
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND));
                    return;
                }
                if ("USB_TOGGLE".equals(action)) {
                    sendBroadcastDirect(new Intent("com.jellystar.lights.ACTION_TOGGLE_USB")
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

                if ("NFC_HUB".equals(action)) {
                    Intent nfcHub = new Intent()
                        .setComponent(new ComponentName("com.jellystar.lights", "com.jellystar.lights.MainActivity"))
                        .putExtra("focus", "nfc")
                        .addFlags(NEW_CLEAR_TOP);
                    startActivityDirect(nfcHub);
                    return;
                }
                if ("ALIPAY_SCAN".equals(action)) {
                    startActivityDirect(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("alipays://platformapi/startapp?appId=10000007")).addFlags(NEW_CLEAR_TOP));
                    return;
                }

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
        if (makoPrefsObserver == null) {
            ensureMakoWatcherAttachedAsync();
        }
        long now = SystemClock.uptimeMillis();
        synchronized (KEY_LOCK) {
            if (value == 1) {
                if (isKeyDown) return;
                if (now - lastSideKeyUpMs < SIDEKEY_DEBOUNCE_MS) return;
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
                lastSideKeyUpMs = now;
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

    private static boolean hasKeyCapability(int eventIdx, int keyCode) {
        String maskStr = readSmallFile("/sys/class/input/event" + eventIdx + "/device/capabilities/key");
        if (maskStr.isEmpty()) return false;
        String[] words = maskStr.split("\\s+");
        int wordFromRight = keyCode >>> 6; // 64-bit unsigned long chunks on aarch64
        int bitInWord = keyCode & 63;
        int idx = words.length - 1 - wordFromRight;
        if (idx < 0 || idx >= words.length) return false;
        try {
            long word = Long.parseUnsignedLong(words[idx], 16);
            return (word & (1L << bitInWord)) != 0L;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static void updateCapWatcherGate() {
        Boolean cached = lastDisplayInteractive;
        boolean interactive = (cached != null) ? cached.booleanValue() : isScreenInteractive();
        updateCapWatcherGate(interactive);
    }

    private static void updateCapWatcherGate(boolean interactive) {
        final boolean want = (capHapticMs > 0) && interactive;
        synchronized (CAP_WATCH_LOCK) {
            boolean was = capWatcherActive;
            capWatcherActive = want;
            if (!want && was && capWakeWriteFd != null && !capWakePending) {
                capWakePending = true;
                try {
                    Os.write(capWakeWriteFd, CAP_WAKE_BYTE, 0, 1);
                } catch (Exception ignored) {
                    capWakePending = false;
                }
            }
            CAP_WATCH_LOCK.notifyAll();
        }
    }

    private static void ensureCapWakePipeLocked() {
        if (capWakeReadFd != null && capWakeWriteFd != null) return;
        try {
            FileDescriptor[] pipe = Os.pipe();
            capWakeReadFd = pipe[0];
            capWakeWriteFd = pipe[1];
            capWakePending = false;
        } catch (ErrnoException e) {
            System.err.println("ledbeltd: Os.pipe err: " + e.getMessage());
        }
    }

    private static void drainCapWakeLocked() {
        if (!capWakePending || capWakeReadFd == null) return;
        try {
            Os.read(capWakeReadFd, CAP_DRAIN_BUF, 0, CAP_DRAIN_BUF.length);
        } catch (Exception ignored) {}
        capWakePending = false;
    }

    private static void startCapTouchGatedWatcher(final String devPath, final String devName) {
        Thread t = new Thread(() -> {
            // Pre-allocated 4080-byte aligned batch buffer (170 * 24-byte aarch64 struct input_event)
            // plus Os.pipe()+Os.poll() fd gating: 0 open fd & 0 syscalls when display is OFF or capHapticMs == 0.
            final byte[] buf = new byte[CAP_BATCH_BUF_BYTES];
            final StructPollfd pCap = new StructPollfd();
            pCap.events = (short) OsConstants.POLLIN;
            final StructPollfd pWake = new StructPollfd();
            pWake.events = (short) OsConstants.POLLIN;
            final StructPollfd[] pfds = new StructPollfd[]{pCap, pWake};

            while (true) {
                FileDescriptor wakeRead;
                synchronized (CAP_WATCH_LOCK) {
                    ensureCapWakePipeLocked();
                    while (!capWatcherActive) {
                        drainCapWakeLocked();
                        try {
                            CAP_WATCH_LOCK.wait();
                        } catch (InterruptedException ignored) {}
                    }
                    drainCapWakeLocked();
                    wakeRead = capWakeReadFd;
                }
                if (wakeRead == null) {
                    try { Thread.sleep(1000); } catch (InterruptedException ignored) {}
                    continue;
                }
                pWake.fd = wakeRead;
                FileDescriptor capFd = null;
                try {
                    capFd = Os.open(devPath, OsConstants.O_RDONLY, 0);
                    pCap.fd = capFd;
                    int rem = 0;
                    while (capWatcherActive) {
                        pCap.revents = 0;
                        pWake.revents = 0;
                        try {
                            Os.poll(pfds, -1);
                        } catch (ErrnoException e) {
                            if (e.errno == OsConstants.EINTR) continue;
                            throw e;
                        }
                        if ((pWake.revents & OsConstants.POLLIN) != 0) {
                            synchronized (CAP_WATCH_LOCK) {
                                drainCapWakeLocked();
                            }
                            if (!capWatcherActive) break;
                        }
                        if ((pCap.revents & OsConstants.POLLIN) == 0) {
                            if ((pCap.revents & (OsConstants.POLLERR | OsConstants.POLLHUP)) != 0) {
                                throw new EOFException("evdev hup/err");
                            }
                            continue;
                        }
                        int n;
                        try {
                            n = Os.read(capFd, buf, rem, buf.length - rem);
                        } catch (ErrnoException e) {
                            if (e.errno == OsConstants.EINTR || e.errno == OsConstants.EAGAIN) continue;
                            throw e;
                        }
                        if (n <= 0) throw new EOFException("eof");
                        int total = rem + n;
                        int limit = total - (total % 24);
                        for (int off = 0; off < limit; off += 24) {
                            int type = (buf[off + 16] & 0xff) | ((buf[off + 17] & 0xff) << 8);
                            if (type != EV_KEY) continue;
                            int code = (buf[off + 18] & 0xff) | ((buf[off + 19] & 0xff) << 8);
                            int val = (buf[off + 20] & 0xff) | ((buf[off + 21] & 0xff) << 8)
                                    | ((buf[off + 22] & 0xff) << 16) | ((buf[off + 23] & 0xff) << 24);
                            if (val == 1
                                    && (code == SCANCODE_BACK || code == SCANCODE_HOME
                                        || code == SCANCODE_APP_SWITCH || code == SCANCODE_MENU)) {
                                onCapacitiveKeyDown();
                            }
                        }
                        rem = total - limit;
                        if (rem > 0) {
                            System.arraycopy(buf, limit, buf, 0, rem);
                        }
                    }
                } catch (Exception e) {
                    System.err.println("ledbeltd: cap watcher " + devPath + " err: " + e.getMessage());
                    try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
                } finally {
                    pCap.fd = null;
                    if (capFd != null) {
                        try { Os.close(capFd); } catch (Exception ignored) {}
                    }
                }
            }
        }, "capkey-" + devName);
        t.setDaemon(true);
        t.start();
    }

    private static void startInputWatcher(final String devPath, final String devName,
                                          final boolean watchSideKey, final boolean watchCapKeys) {
        if (watchCapKeys && !watchSideKey) {
            startCapTouchGatedWatcher(devPath, devName);
            return;
        }
        final String label = devName + "(" + new File(devPath).getName() + ")";
        final String role = (watchSideKey && watchCapKeys) ? "keys-" : (watchSideKey ? "sidekey-" : "capkey-");
        Thread t = new Thread(() -> {
            // Pre-allocated 384-byte batch buffer (16 * 24-byte aarch64 struct input_event):
            // Zero per-event heap allocations and up to 16x fewer read() syscalls during touch frames.
            final byte[] buf = new byte[24 * 16];
            while (true) {
                try (FileInputStream fis = new FileInputStream(devPath)) {
                    int rem = 0;
                    while (true) {
                        int n = fis.read(buf, rem, buf.length - rem);
                        if (n < 0) throw new EOFException("eof");
                        int total = rem + n;
                        int limit = total - (total % 24);
                        for (int off = 0; off < limit; off += 24) {
                            int type = (buf[off + 16] & 0xff) | ((buf[off + 17] & 0xff) << 8);
                            if (type != EV_KEY) continue;
                            int code = (buf[off + 18] & 0xff) | ((buf[off + 19] & 0xff) << 8);
                            int val = (buf[off + 20] & 0xff) | ((buf[off + 21] & 0xff) << 8)
                                    | ((buf[off + 22] & 0xff) << 16) | ((buf[off + 23] & 0xff) << 24);
                            if (watchSideKey && (code == SCANCODE_FUNC1 || code == SCANCODE_FUNC2)) {
                                if (val == 0 || val == 1) {
                                    onSideKeyEvent(label, code, val);
                                }
                            } else if (watchSideKey && code == SCANCODE_POWER && val == 0) {
                                // Backup trigger in case DisplayManager callback hasn't settled yet
                                onDisplayStateSignal();
                            } else if (watchCapKeys && val == 1
                                    && (code == SCANCODE_BACK || code == SCANCODE_HOME
                                        || code == SCANCODE_APP_SWITCH || code == SCANCODE_MENU)) {
                                onCapacitiveKeyDown();
                            }
                        }
                        rem = total - limit;
                        if (rem > 0) {
                            System.arraycopy(buf, limit, buf, 0, rem);
                        }
                    }
                } catch (Exception e) {
                    System.err.println("ledbeltd: input watcher " + devPath + " err: " + e.getMessage());
                    try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
                }
            }
        }, role + devName);
        t.setDaemon(true);
        t.start();
    }

    private static void initSideKeyWatchers() {
        Thread initThread = new Thread(() -> {
            Set<String> startedPaths = new HashSet<>();
            List<String> sideFound = new ArrayList<>();
            boolean gotSide = false;
            boolean gotCap = false;
            for (int attempt = 0; attempt < 15; attempt++) {
                for (int i = 0; i < 16; i++) {
                    String devPath = "/dev/input/event" + i;
                    if (startedPaths.contains(devPath)) continue;
                    String name = readSmallFile("/sys/class/input/event" + i + "/device/name");
                    if (name.isEmpty()) continue;
                    String lower = name.toLowerCase(Locale.ROOT);
                    if (lower.contains("virtual") || lower.contains("uinput") || lower.contains("avrcp")) {
                        continue;
                    }
                    boolean isSide = lower.contains("mtk-kpd") || lower.contains("mtk-pmic-keys")
                        || hasKeyCapability(i, SCANCODE_FUNC1) || hasKeyCapability(i, SCANCODE_FUNC2);
                    boolean isCap = lower.contains("mtk-tpd") || lower.contains("cap_touch")
                        || (hasKeyCapability(i, SCANCODE_BACK) && hasKeyCapability(i, SCANCODE_HOME));
                    if ((isSide || isCap) && new File(devPath).exists()) {
                        startedPaths.add(devPath);
                        startInputWatcher(devPath, name, isSide, isCap);
                        if (isSide) {
                            gotSide = true;
                            sideFound.add(name + ":event" + i);
                        }
                        if (isCap) {
                            gotCap = true;
                        }
                    }
                }
                if (!sideFound.isEmpty()) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < sideFound.size(); i++) {
                        if (i > 0) sb.append(",");
                        sb.append(sideFound.get(i));
                    }
                    watchedDevices = sb.toString();
                }
                if (gotSide && gotCap) {
                    return;
                }
                try { Thread.sleep(1000); } catch (InterruptedException ignored) {}
            }
        }, "sidekey-init");
        initThread.setDaemon(true);
        initThread.start();
    }

    private static int tokenizeWhitespace(String s, String[] out) {
        if (s == null) return 0;
        int len = s.length();
        int i = 0;
        int count = 0;
        while (i < len) {
            while (i < len && s.charAt(i) <= ' ') i++;
            if (i >= len) break;
            int start = i;
            while (i < len && s.charAt(i) > ' ') i++;
            if (count >= out.length) return -1;
            out[count++] = s.substring(start, i);
        }
        return count;
    }

    private static long readMemAvailableKb() {
        File f = new File("/proc/meminfo");
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[1024];
            int n = fis.read(buf);
            if (n <= 0) return -1L;
            int pos = 0;
            while (pos < n) {
                int end = pos;
                while (end < n && buf[end] != '\n') end++;
                if (end - pos > 13
                        && buf[pos] == 'M' && buf[pos + 1] == 'e' && buf[pos + 2] == 'm'
                        && buf[pos + 3] == 'A' && buf[pos + 4] == 'v' && buf[pos + 5] == 'a'
                        && buf[pos + 6] == 'i' && buf[pos + 7] == 'l' && buf[pos + 8] == 'a'
                        && buf[pos + 9] == 'b' && buf[pos + 10] == 'l' && buf[pos + 11] == 'e'
                        && buf[pos + 12] == ':') {
                    int p = pos + 13;
                    while (p < end && (buf[p] == ' ' || buf[p] == '\t')) p++;
                    long val = 0L;
                    while (p < end && buf[p] >= '0' && buf[p] <= '9') {
                        val = val * 10L + (buf[p] - '0');
                        p++;
                    }
                    return val;
                }
                pos = end + 1;
            }
        } catch (Exception ignored) {}
        return -1L;
    }

    private static Set<String> findAliveHeavyHogs(String fgPkg) {
        Set<String> found = new HashSet<>();
        File procDir = new File("/proc");
        String[] entries = procDir.list();
        if (entries == null) return found;
        byte[] buf = new byte[128];
        for (int idx = 0; idx < entries.length; idx++) {
            String e = entries[idx];
            if (e.isEmpty()) continue;
            char c0 = e.charAt(0);
            if (c0 < '0' || c0 > '9') continue;
            File cmdFile = new File("/proc/" + e + "/cmdline");
            try (FileInputStream fis = new FileInputStream(cmdFile)) {
                int n = fis.read(buf);
                if (n <= 0) continue;
                int end = 0;
                while (end < n && buf[end] != 0) end++;
                if (end <= 0) continue;
                String procName = new String(buf, 0, end, StandardCharsets.US_ASCII);
                int colon = procName.indexOf(':');
                String pkg = (colon > 0) ? procName.substring(0, colon) : procName;
                if (pkg.equals(fgPkg) || FREEZE_PROTECTED_PKGS.contains(pkg)) continue;
                for (String hog : FREEZE_HEAVY_HOGS) {
                    if (hog.equals(pkg)) {
                        found.add(pkg);
                        break;
                    }
                }
            } catch (Exception ignored) {}
        }
        return found;
    }

    private static String runBgFreeze() {
        if (!FREEZE_INFLIGHT.compareAndSet(false, true)) {
            return "FREEZE_BUSY";
        }
        try {
            long beforeKb = readMemAvailableKb();
            String fgPkg = getForegroundPackageName();
            int stoppedCount = 0;

            try {
                java.lang.Process p = new ProcessBuilder("/system/bin/am", "kill-all").start();
                p.waitFor(2, TimeUnit.SECONDS);
            } catch (Exception ignored) {}

            Set<String> aliveHogs = findAliveHeavyHogs(fgPkg);
            for (String pkg : aliveHogs) {
                try {
                    java.lang.Process p = new ProcessBuilder("/system/bin/am", "force-stop", pkg).start();
                    if (p.waitFor(2, TimeUnit.SECONDS) && p.exitValue() == 0) {
                        stoppedCount++;
                    }
                } catch (Exception ignored) {}
            }

            try { Thread.sleep(250L); } catch (InterruptedException ignored) {}
            long afterKb = readMemAvailableKb();
            long reclaimedMb = (beforeKb >= 0L && afterKb > beforeKb) ? ((afterKb - beforeKb) / 1024L) : 0L;
            long availMb = (afterKb > 0L) ? (afterKb / 1024L) : 0L;
            return "FREEZE " + reclaimedMb + "|" + stoppedCount + "|" + availMb;
        } finally {
            FREEZE_INFLIGHT.set(false);
        }
    }

    private static String handleLine(String line) {
        return handleLine(line, new String[10]);
    }

    private static String handleLine(String line, String[] p) {
        int n = tokenizeWhitespace(line, p);
        if (n < 0) return "ERR_ARG";
        if (n < 3 || !"JSL1".equals(p[0]) || !TOKEN.equals(p[1])) {
            return "ERR_AUTH";
        }
        String cmd = p[2];
        if (makoPrefsObserver == null && !"MAKO_SYNC".equals(cmd)) {
            ensureMakoWatcherAttachedAsync();
        }
        if ("PING".equals(cmd)) {
            return "PONG";
        }
        if ("BG_FREEZE".equals(cmd)) {
            return runBgFreeze();
        }
        if ("EDNOVAS_START".equals(cmd)) {
            enforceEdnovasSilentMinChannel();
            Intent launch = new Intent()
                .setComponent(new ComponentName(EDNOVAS_PKG, "com.ednovas.clash.TileLaunchActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            boolean ok = startActivityDirect(launch) >= 0;
            TIMER.schedule(LedBeltDaemon::enforceEdnovasSilentMinChannel, 1500L, TimeUnit.MILLISECONDS);
            return ok ? "OK" : "ERR_START";
        }
        if ("EDNOVAS_STOP".equals(cmd)) {
            return stopEdnovasVpnDirect() ? "OK" : "ERR_STOP";
        }
        if ("EDNOVAS_ENFORCE".equals(cmd)) {
            enforceEdnovasSilentMinChannel();
            migrateEdnovasQsTile();
            return "OK";
        }
        if ("MAKO_SYNC".equals(cmd)) {
            boolean attached = ensureMakoWatcherAttached();
            syncMakoThemeBgNow();
            ACTION_EXEC.execute(() -> {
                syncCapHapticGlobalNow();
                enforceEdnovasSilentMinChannel();
                migrateEdnovasQsTile();
            });
            return attached ? "OK" : "BFU_LOCKED";
        }
        if ("CLEAR".equals(cmd)) {
            return setUserLedBeltState(0, 0, 0) ? "OK" : "ERR_HAL";
        }
        if ("SET_WHITE".equals(cmd) && n == 6) {
            String bits = p[3];
            if (!bits.matches("[01]{1,5}")) return "ERR_MASK";
            int mask = Integer.parseInt(bits, 2);
            try {
                int br = Integer.parseInt(p[4]);
                int mode = Integer.parseInt(p[5]);
                if (br < 0 || br > 100 || (mode != 0 && mode != 1)) return "ERR_RANGE";
                int b255 = (br * 255 + 50) / 100;
                return setUserLedBeltState(mask, b255, mode) ? "OK" : "ERR_HAL";
            } catch (NumberFormatException e) {
                return "ERR_NUM";
            }
        }
        if ("SET".equals(cmd) && n == 8) {
            String bits = p[3];
            if (!bits.matches("[01]{1,5}")) return "ERR_MASK";
            int mask = Integer.parseInt(bits, 2);
            try {
                int br = Integer.parseInt(p[7]);
                if (br < 0 || br > 100) return "ERR_RANGE";
                int b255 = (br * 255 + 50) / 100;
                return setUserLedBeltState(mask, b255, 0) ? "OK" : "ERR_HAL";
            } catch (NumberFormatException e) {
                return "ERR_NUM";
            }
        }
        if ("HAPTIC_GET".equals(cmd)) {
            return "HAPTIC " + capHapticMs;
        }
        if ("HAPTIC_SET".equals(cmd) && (n == 4 || n == 5)) {
            try {
                int ms = Integer.parseInt(p[3]);
                if (ms < 0 || ms > MAX_CAP_HAPTIC_MS) return "ERR_RANGE";
                boolean preview = (n == 5) && "1".equals(p[4]);
                final int newMs;
                synchronized (KEY_LOCK) {
                    newMs = clampCapHapticMs(ms);
                    capHapticMs = newMs;
                }
                updateCapWatcherGate();
                saveKeyConfig();
                syncCapHapticGlobalAsync(newMs);
                if (preview && newMs > 0) {
                    requestCapHaptic(newMs, true);
                }
                return "OK";
            } catch (NumberFormatException e) {
                return "ERR_NUM";
            }
        }
        if ("LED_GUARD_SET".equals(cmd) && n == 4) {
            if (!"0".equals(p[3]) && !"1".equals(p[3])) return "ERR_ARG";
            boolean en = "1".equals(p[3]);
            setLedBatteryGuardEnabled(en);
            saveKeyConfig();
            return "OK";
        }
        if ("NFC_GET".equals(cmd)) {
            int st = nfcGetStateDirect();
            boolean rOn = (st == NFC_STATE_ON) && nfcIsReaderOnDirect();
            String payPkg = nfcGetPreferredPaymentPkg();
            synchronized (NFC_LOCK) {
                return "NFC " + st + "|" + (rOn ? "1" : "0") + "|"
                    + (nfcRfGuard ? "1" : "0") + "|" + (nfcGuardPausedReader ? "1" : "0") + "|"
                    + (nfcEmulateActive ? "1" : "0") + "|"
                    + (nfcActiveUid.isEmpty() ? "none" : nfcActiveUid) + "|"
                    + nfcActiveAtqa + "|" + nfcActiveSak + "|" + payPkg;
            }
        }
        if ("NFC_SET".equals(cmd) && n == 4) {
            if (!"0".equals(p[3]) && !"1".equals(p[3])) return "ERR_ARG";
            return nfcSetEnabledDirect("1".equals(p[3])) ? "OK" : "ERR_NFC";
        }
        if ("NFC_RF_GUARD_SET".equals(cmd) && n == 4) {
            if (!"0".equals(p[3]) && !"1".equals(p[3])) return "ERR_ARG";
            boolean en = "1".equals(p[3]);
            synchronized (NFC_LOCK) {
                nfcRfGuard = en;
                cancelPendingNfcRfGuardSyncLocked();
            }
            syncNfcRfGuardOnce();
            saveKeyConfig();
            return "OK";
        }
        if ("NFC_EMULATE".equals(cmd) && (n == 4 || n == 7)) {
            if ("0".equals(p[3])) {
                int rc = nfcEmulateTypeADirect(false, "", "0400", "08");
                if (rc == 0) return "OK";
                synchronized (NFC_LOCK) {
                    nfcEmulateActive = false;
                }
                saveKeyConfig();
                return (rc == 1) ? "ERR_NFC_OFF" : "OK";
            }
            if ("1".equals(p[3]) && n == 7) {
                String uid = p[4].toUpperCase(Locale.ROOT);
                String atqa = p[5].toUpperCase(Locale.ROOT);
                String sak = p[6].toUpperCase(Locale.ROOT);
                int rc = nfcEmulateTypeADirect(true, uid, atqa, sak);
                if (rc == 0) return "OK";
                if (rc == 1) return "ERR_NFC_OFF";
                if (rc == -2) return "ERR_ARG";
                return "ERR_NFC";
            }
            return "ERR_ARG";
        }
        if ("USB_GET".equals(cmd)) {
            long fn = usbGetFunctionsDirect();
            if (fn < 0L) return "ERR_USB";
            String mode = ((fn & USB_FUNCTION_MTP) != 0L) ? "mtp" : "charging";
            return "USB " + mode + "|functions=" + fn;
        }
        if ("USB_SET".equals(cmd) && n == 4) {
            String m = p[3].toLowerCase(Locale.ROOT);
            if ("charging".equals(m) || "none".equals(m)) {
                return usbSetFunctionsDirect(USB_FUNCTION_NONE) ? "OK" : "ERR_USB";
            }
            if ("mtp".equals(m)) {
                return usbSetFunctionsDirect(USB_FUNCTION_MTP) ? "OK" : "ERR_USB";
            }
            return "ERR_ARG";
        }
        if ("KEY_GET".equals(cmd)) {
            synchronized (KEY_LOCK) {
                return "KEY " + shortAction + "|" + doubleAction + "|" + longAction + "|"
                    + (wakeOnPress ? "1" : "0") + "|" + watchedDevices + "|"
                    + lastDevice + "|" + lastScancode + "|" + lastGesture + "|" + pressCount + "|"
                    + capHapticMs + "|" + (ledBatteryGuard ? "1" : "0") + "|"
                    + (ledActive ? "1" : "0") + "|" + ledThrottleState;
            }
        }
        if ("KEY_SET".equals(cmd) && n == 7) {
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
        if ("KEY_TEST".equals(cmd) && n == 4) {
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

    private static Map<String, Integer> buildMakoThemeBgMap() {
        Map<String, Integer> m = new HashMap<>(48);
        // 10 built-in Mako themes (slot [2] background ARGB verified from Mako.apk fz.<clinit>)
        m.put("teyin", 0xFF0E181A);
        m.put("mako", 0xFF141417);
        m.put("rama", 0xFF0E190E);
        m.put("catppuccin_mocha", 0xFF1E1E2E);
        m.put("catppuccin_latte", 0xFFEFF1F5);
        m.put("dracula", 0xFF282A36);
        m.put("melange", 0xFF161413);
        m.put("tokyo_night", 0xFF1A1B26);
        m.put("mono_dark", 0xFF040100);
        m.put("mono_light", 0xFFFFFFFF);
        // 32 Omarchy themes (slot [2] background ARGB matching patches/mako/src/OmarchyThemes.java)
        m.put("catppuccin_macchiato", -14407878);
        m.put("catppuccin_frappe", -13618106);
        m.put("tokyo_night_storm", -14473414);
        m.put("gruvbox", -14145496);
        m.put("nord", -13749184);
        m.put("kanagawa", -14737624);
        m.put("kanagawa_dragon", -15198698);
        m.put("everforest", -13814469);
        m.put("rose_pine", -15132892);
        m.put("rose_pine_moon", -14474954);
        m.put("ristretto", -13884123);
        m.put("matte_black", -15592942);
        m.put("vantablack", -16711424);
        m.put("anduril_bluechip", -16119028);
        m.put("ethereal", -16381154);
        m.put("hackerman", -16053226);
        m.put("jade_horse", -15456736);
        m.put("last_horizon", -15987956);
        m.put("lumon", -15326163);
        m.put("lupine", -394759);
        m.put("miasma", -14540254);
        m.put("retro_82", -16443346);
        m.put("solitude", -15723755);
        m.put("starship", -14935010);
        m.put("rose_pine_dawn", -330515);
        m.put("flexoki_light", -784);
        m.put("omarchy_white", -66051);
        m.put("one_dark", -14144460);
        m.put("monokai_pro", -13817298);
        m.put("ayu_mirage", -14736336);
        m.put("solarized_dark", -16766154);
        m.put("solarized_light", -133405);
        return m;
    }

    private static Integer readMakoActiveBgColor() {
        File xmlFile = new File(MAKO_SETTINGS_FILE);
        if (!xmlFile.isFile() || !xmlFile.canRead()) return null;
        String themeName = "";
        boolean hasCustomBg = false;
        int customBg = DEFAULT_MAKO_BG;
        try (FileInputStream fis = new FileInputStream(xmlFile)) {
            XmlPullParser xpp = Xml.newPullParser();
            xpp.setInput(fis, "UTF-8");
            int event = xpp.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    String tag = xpp.getName();
                    String key = xpp.getAttributeValue(null, "name");
                    if ("string".equals(tag) && "app:theme:name".equals(key)) {
                        String val = xpp.nextText();
                        if (val != null) themeName = val.trim();
                    } else if ("int".equals(tag) && "app:theme:bg_1".equals(key)) {
                        String val = xpp.getAttributeValue(null, "value");
                        if (val != null) {
                            customBg = Integer.parseInt(val.trim());
                            hasCustomBg = true;
                        }
                    }
                }
                event = xpp.next();
            }
        } catch (Exception e) {
            System.err.println("ledbeltd: readMakoActiveBgColor err: " + e);
            return null;
        }
        if ("custom".equals(themeName)) {
            return hasCustomBg ? customBg : DEFAULT_MAKO_BG;
        }
        Integer mapped = MAKO_THEME_BG.get(themeName);
        return (mapped != null) ? mapped : DEFAULT_MAKO_BG;
    }

    private static Bundle callSettingsProvider(String method, String key, String valueOrNull) {
        for (int attempt = 0; attempt < 2; attempt++) {
            Object am = null;
            IBinder token = null;
            try {
                am = getAm(attempt > 0);
                if (am != null && amGetContentProviderExternal != null) {
                    token = new Binder();
                    Object holder = amGetContentProviderExternal.invoke(am, "settings", 0, token, null);
                    if (holder != null) {
                        if (cpHolderProviderField == null) {
                            cpHolderProviderField = holder.getClass().getField("provider");
                        }
                        Object cp = cpHolderProviderField.get(holder);
                        if (cp != null) {
                            if (cpCallMethod == null) {
                                cpCallMethod = cp.getClass().getMethod(
                                    "call", AttributionSource.class, String.class,
                                    String.class, String.class, Bundle.class);
                            }
                            AttributionSource attr = new AttributionSource.Builder(Process.myUid())
                                .setPackageName("android").build();
                            Bundle b = new Bundle();
                            if (valueOrNull != null) {
                                b.putString("value", valueOrNull);
                            }
                            b.putInt("_user", 0);
                            Bundle res = (Bundle) cpCallMethod.invoke(cp, attr, "settings", method, key, b);
                            return (res != null) ? res : new Bundle();
                        }
                    }
                }
            } catch (Exception e) {
                System.err.println("ledbeltd: settings binder (" + method + ") err: " + e);
                cachedAm = null;
                cpCallMethod = null;
            } finally {
                if (am != null && token != null && amRemoveContentProviderExternalAsUser != null) {
                    try {
                        amRemoveContentProviderExternalAsUser.invoke(am, "settings", token, 0);
                    } catch (Throwable ignored) {}
                }
            }
        }
        return null;
    }

    private static Integer getSettingsGlobalInt(String key) {
        Bundle res = callSettingsProvider("GET_global", key, null);
        if (res != null) {
            String raw = res.getString("value");
            if (raw == null || raw.isEmpty() || "null".equals(raw)) {
                return 0;
            }
            try {
                return Integer.parseInt(raw.trim());
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        try {
            java.lang.Process p = new ProcessBuilder(
                "/system/bin/settings", "get", "global", key).start();
            byte[] out = p.getInputStream().readAllBytes();
            if (p.waitFor() == 0) {
                String raw = new String(out, StandardCharsets.UTF_8).trim();
                if (raw.isEmpty() || "null".equals(raw)) return 0;
                try {
                    return Integer.parseInt(raw);
                } catch (NumberFormatException ignored) {
                    return 0;
                }
            }
        } catch (Exception e) {
            System.err.println("ledbeltd: settings get fallback err: " + e);
        }
        return null;
    }

    private static boolean putSettingsGlobalInt(String key, int value) {
        String strVal = Integer.toString(value);
        if (callSettingsProvider("PUT_global", key, strVal) != null) {
            return true;
        }
        try {
            java.lang.Process p = new ProcessBuilder(
                "/system/bin/settings", "put", "global", key, strVal).start();
            return p.waitFor() == 0;
        } catch (Exception e) {
            System.err.println("ledbeltd: settings fallback err: " + e);
            return false;
        }
    }

    private static void syncMakoThemeBgNow() {
        synchronized (MAKO_BG_LOCK) {
            Integer bg = readMakoActiveBgColor();
            if (bg != null) {
                if (lastSyncedRecentsBg != null && lastSyncedRecentsBg.intValue() == bg.intValue()) {
                    return;
                }
                Integer existing = (lastSyncedRecentsBg == null)
                    ? getSettingsGlobalInt(RECENTS_BG_GLOBAL_KEY) : null;
                if (existing != null && existing.intValue() == bg.intValue()) {
                    lastSyncedRecentsBg = bg;
                    return;
                }
                if (putSettingsGlobalInt(RECENTS_BG_GLOBAL_KEY, bg)) {
                    lastSyncedRecentsBg = bg;
                }
                return;
            }
            // BFU locked or Mako settings.xml not yet readable: preserve persisted Settings.Global value!
            Integer existing = getSettingsGlobalInt(RECENTS_BG_GLOBAL_KEY);
            if (existing != null && existing.intValue() != 0) {
                lastSyncedRecentsBg = existing;
            } else if (existing != null && existing.intValue() == 0
                    && (lastSyncedRecentsBg == null || lastSyncedRecentsBg.intValue() != DEFAULT_MAKO_BG)) {
                if (putSettingsGlobalInt(RECENTS_BG_GLOBAL_KEY, DEFAULT_MAKO_BG)) {
                    lastSyncedRecentsBg = DEFAULT_MAKO_BG;
                }
            }
        }
    }

    private static void scheduleMakoThemeSyncDebounced() {
        synchronized (MAKO_BG_LOCK) {
            if (makoSyncFuture != null) {
                makoSyncFuture.cancel(false);
            }
            makoSyncFuture = TIMER.schedule(
                LedBeltDaemon::syncMakoThemeBgNow, 80L, TimeUnit.MILLISECONDS);
        }
    }

    private static boolean ensureMakoWatcherAttached() {
        if (makoPrefsObserver != null) return true;
        synchronized (MAKO_BG_LOCK) {
            if (makoPrefsObserver != null) return true;
            File prefsDir = new File(MAKO_PREFS_DIR);
            if (!prefsDir.isDirectory()) {
                return false;
            }
            FileObserver obs = new FileObserver(
                    prefsDir, FileObserver.CLOSE_WRITE | FileObserver.MOVED_TO | FileObserver.CREATE) {
                @Override
                public void onEvent(int event, String path) {
                    if (path == null || "settings.xml".equals(path)) {
                        scheduleMakoThemeSyncDebounced();
                    }
                }
            };
            obs.startWatching();
            makoPrefsObserver = obs;
        }
        syncMakoThemeBgNow();
        return true;
    }

    private static void ensureMakoWatcherAttachedAsync() {
        if (makoPrefsObserver != null) return;
        if (!MAKO_ATTACH_INFLIGHT.compareAndSet(false, true)) return;
        ACTION_EXEC.execute(() -> {
            try {
                ensureMakoWatcherAttached();
            } finally {
                MAKO_ATTACH_INFLIGHT.set(false);
            }
        });
    }

    private static void syncCapHapticGlobalNow() {
        final int ms = capHapticMs;
        Integer prev = lastSyncedCapHapticMs;
        if (prev != null && prev.intValue() == ms) {
            return;
        }
        if (putSettingsGlobalInt(CAP_HAPTIC_GLOBAL_KEY, ms)) {
            lastSyncedCapHapticMs = ms;
        }
    }

    private static void syncCapHapticGlobalAsync(final int ms) {
        ACTION_EXEC.execute(() -> {
            if (putSettingsGlobalInt(CAP_HAPTIC_GLOBAL_KEY, ms)) {
                lastSyncedCapHapticMs = ms;
            }
        });
    }

    private static void initMakoThemeWatcher() {
        Thread t = new Thread(() -> {
            if (!ensureMakoWatcherAttached()) {
                // Still in BFU or Mako not yet unlocked: preserve persisted Settings.Global without polling;
                // post-PIN attach fires via sys.user.0.ce_available=true (MAKO_SYNC) and display/key/UDP events.
                syncMakoThemeBgNow();
            }
            syncCapHapticGlobalNow();
        }, "mako-theme-init");
        t.setDaemon(true);
        t.start();
    }

    private static void enforceEdnovasSilentMinChannel() {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object pm = getPm(attempt > 0);
                Object nm = getNm(attempt > 0);
                if (pm == null || nm == null || pmGetPackageUid == null) return;
                int uid;
                try {
                    uid = (Integer) pmGetPackageUid.invoke(pm, EDNOVAS_PKG, 0L, 0);
                } catch (Exception e) {
                    return; // Ednovas not installed
                }
                if (uid <= 0) return;

                Object sliceObj = nmGetChannelsForPackage.invoke(nm, EDNOVAS_PKG, uid, false);
                boolean foundMain = false;
                if (sliceObj != null) {
                    Method getList = sliceObj.getClass().getMethod("getList");
                    Object listObj = getList.invoke(sliceObj);
                    if (listObj instanceof List) {
                        for (Object item : (List<?>) listObj) {
                            if (!(item instanceof NotificationChannel)) continue;
                            NotificationChannel ch = (NotificationChannel) item;
                            String id = ch.getId();
                            if (id == null) continue;
                            String idLow = id.toLowerCase(Locale.ROOT);
                            CharSequence nmCs = ch.getName();
                            String nameLow = (nmCs != null) ? nmCs.toString().toLowerCase(Locale.ROOT) : "";
                            boolean isVpnCh = EDNOVAS_CHANNEL_ID.equals(id)
                                || idLow.contains("vpn") || idLow.contains("clash")
                                || nameLow.contains("vpn") || nameLow.contains("clash");
                            if (!isVpnCh) continue;
                            if (EDNOVAS_CHANNEL_ID.equals(id)) foundMain = true;
                            int locked = 0;
                            try {
                                Method g = ch.getClass().getMethod("getUserLockedFields");
                                locked = (Integer) g.invoke(ch);
                            } catch (Throwable ignored) {}
                            if (ch.getImportance() != NotificationManager.IMPORTANCE_MIN
                                    || ch.canShowBadge()
                                    || (locked & USER_LOCKED_IMPORTANCE_FLAG) == 0) {
                                ch.setImportance(NotificationManager.IMPORTANCE_MIN);
                                ch.setShowBadge(false);
                                try {
                                    Method lf = ch.getClass().getMethod("lockFields", int.class);
                                    lf.invoke(ch, USER_LOCKED_IMPORTANCE_FLAG);
                                } catch (Throwable ignored) {}
                                nmUpdateChannelForPackage.invoke(nm, EDNOVAS_PKG, uid, ch);
                            }
                        }
                    }
                }
                if (!foundMain && nmCreateChannelsForPackage != null) {
                    NotificationChannel ch = new NotificationChannel(
                        EDNOVAS_CHANNEL_ID, EDNOVAS_CHANNEL_NAME, NotificationManager.IMPORTANCE_MIN);
                    ch.setShowBadge(false);
                    try {
                        Method lf = ch.getClass().getMethod("lockFields", int.class);
                        lf.invoke(ch, USER_LOCKED_IMPORTANCE_FLAG);
                    } catch (Throwable ignored) {}
                    Class<?> plsCls = Class.forName("android.content.pm.ParceledListSlice");
                    Object pls = plsCls.getConstructor(List.class).newInstance(Collections.singletonList(ch));
                    nmCreateChannelsForPackage.invoke(nm, EDNOVAS_PKG, uid, pls);
                }
                return;
            } catch (Exception e) {
                System.err.println("ledbeltd: enforceEdnovasSilentMinChannel err: " + e);
                cachedNm = null;
                cachedPm = null;
            }
        }
    }

    private static void migrateEdnovasQsTile() {
        try {
            Bundle res = callSettingsProvider("GET_secure", "sysui_qs_tiles", null);
            String cur = (res != null) ? res.getString("value") : null;
            if (cur == null || cur.isEmpty() || "null".equals(cur)) {
                try {
                    java.lang.Process gp = new ProcessBuilder(
                        "/system/bin/settings", "get", "secure", "sysui_qs_tiles").start();
                    byte[] out = gp.getInputStream().readAllBytes();
                    if (gp.waitFor(2, TimeUnit.SECONDS) && gp.exitValue() == 0) {
                        cur = new String(out, StandardCharsets.UTF_8).trim();
                    }
                } catch (Exception ignored) {}
            }
            if (cur == null || cur.isEmpty() || "null".equals(cur) || !cur.contains(EDNOVAS_OLD_TILE)) {
                return;
            }
            String[] tokens = cur.split(",");
            StringBuilder sb = new StringBuilder(cur.length() + 16);
            boolean hasNew = false;
            for (String tok : tokens) {
                if (EDNOVAS_NEW_TILE.equals(tok)) {
                    hasNew = true;
                    break;
                }
            }
            boolean first = true;
            for (String tok : tokens) {
                if (tok.isEmpty()) continue;
                String mapped;
                if (EDNOVAS_OLD_TILE.equals(tok)) {
                    if (hasNew) continue; // avoid duplicate
                    mapped = EDNOVAS_NEW_TILE;
                    hasNew = true;
                } else {
                    mapped = tok;
                }
                if (!first) sb.append(',');
                sb.append(mapped);
                first = false;
            }
            String next = sb.toString();
            if (!next.equals(cur)) {
                // On Android 17, SystemUI CurrentTilesInteractorImpl owns active QS tiles via cmd statusbar set-tiles
                boolean ok = false;
                try {
                    java.lang.Process cp = new ProcessBuilder(
                        "/system/bin/cmd", "statusbar", "set-tiles", next).start();
                    ok = cp.waitFor(3, TimeUnit.SECONDS) && cp.exitValue() == 0;
                } catch (Exception ignored) {}
                if (!ok && callSettingsProvider("PUT_secure", "sysui_qs_tiles", next) == null) {
                    java.lang.Process p = new ProcessBuilder(
                        "/system/bin/settings", "put", "secure", "sysui_qs_tiles", next).start();
                    p.waitFor(2, TimeUnit.SECONDS);
                }
            }
        } catch (Exception e) {
            System.err.println("ledbeltd: migrateEdnovasQsTile err: " + e);
        }
    }

    private static boolean stopEdnovasVpnDirect() {
        Intent stop = new Intent("com.ednovas.clash.STOP")
            .setComponent(new ComponentName(EDNOVAS_PKG, "com.ednovas.clash.services.ClashVpnService"));
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                Object am = getAm(attempt > 0);
                if (am != null && amStartService != null) {
                    Object cn = amStartService.invoke(am, null, stop, null, false, "android", null, 0);
                    if (cn != null) return true;
                }
            } catch (Exception e) {
                System.err.println("ledbeltd: stopEdnovasVpnDirect err: " + e);
                cachedAm = null;
            }
        }
        try {
            java.lang.Process p = new ProcessBuilder(
                "/system/bin/am", "startservice",
                "-a", "com.ednovas.clash.STOP",
                "-n", EDNOVAS_PKG + "/.services.ClashVpnService").start();
            return p.waitFor(2, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception e) {
            System.err.println("ledbeltd: am stopservice fallback err: " + e);
            return false;
        }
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
        startHapticWorker();
        initSideKeyWatchers();
        initNfcSupport();
        initMakoThemeWatcher();
        ensureMakoAndHeadlessQuickstep();
        XiaoyuzhouRssServer.startAsync();

        InetAddress lo = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
        try (DatagramSocket ds = new DatagramSocket(null)) {
            ds.setReuseAddress(true);
            ds.bind(new InetSocketAddress(lo, PORT));
            byte[] buf = new byte[2048];
            byte[] sendBuf = new byte[2048];
            String[] cmdParts = new String[10];
            DatagramPacket pkt = new DatagramPacket(buf, buf.length);
            DatagramPacket outPkt = new DatagramPacket(sendBuf, 0);
            while (true) {
                try {
                    pkt.setLength(buf.length);
                    ds.receive(pkt);
                    String line = new String(pkt.getData(), pkt.getOffset(), pkt.getLength(), StandardCharsets.UTF_8);
                    String resp = handleLine(line, cmdParts);
                    int rLen = resp.length();
                    boolean ascii = (rLen + 1 <= sendBuf.length);
                    if (ascii) {
                        for (int i = 0; i < rLen; i++) {
                            char ch = resp.charAt(i);
                            if (ch > 0x7f) {
                                ascii = false;
                                break;
                            }
                            sendBuf[i] = (byte) ch;
                        }
                    }
                    outPkt.setSocketAddress(pkt.getSocketAddress());
                    if (ascii) {
                        sendBuf[rLen] = '\n';
                        outPkt.setData(sendBuf, 0, rLen + 1);
                    } else {
                        byte[] out = (resp + "\n").getBytes(StandardCharsets.UTF_8);
                        outPkt.setData(out, 0, out.length);
                    }
                    ds.send(outPkt);
                } catch (Exception e) {
                    System.err.println("ledbeltd: pkt err: " + e.getMessage());
                }
            }
        }
    }
}
