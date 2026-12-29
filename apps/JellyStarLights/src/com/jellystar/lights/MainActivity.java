package com.jellystar.lights;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.xmlpull.v1.XmlPullParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity implements TorchManager.Listener, LedBeltClient.Listener {
    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";

    private Switch torchSwitch;
    private Switch ledSwitch;
    private TextView statusBadge;

    // Rear white LED belt controls (2 real hardware channels, white-only)
    private final CheckBox[] zoneBoxes = new CheckBox[2];
    private TextView btnModeAlways, btnModeBreath;
    private SeekBar seekBright;
    private TextView lblBright;

    // Hardware side key controls
    private TextView keyHwInfo;
    private TextView keyLiveReadout;
    private TextView valShort, valDouble, valLong;
    private Switch wakeSwitch;
    private String curShort = "APP:me.yetone.alma";
    private String curDouble = "NONE";
    private String curLong = "NONE";
    private boolean curWake = true;

    private boolean updatingUi = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable debouncedApply = () -> {
        if (Prefs.isLedOn(this)) {
            LedBeltClient.applySavedAsync(this, true, this::updateDaemonBadge);
        }
    };
    private final Runnable keyPollRunnable = new Runnable() {
        @Override
        public void run() {
            refreshKeyStatus(false);
            handler.postDelayed(this, 1000);
        }
    };

    private static final int[] BRIGHT_PRESETS = {20, 50, 80, 100};

    private static final class AppItem {
        final String label;
        final String pkg;
        final boolean isSystem;
        AppItem(String label, String pkg, boolean isSystem) {
            this.label = label;
            this.pkg = pkg;
            this.isSystem = isSystem;
        }
        @Override
        public String toString() {
            return label + "\n" + pkg;
        }
    }

    private static final class ActionOption {
        final String title;
        final String subtitle;
        final String code;
        ActionOption(String title, String subtitle, String code) {
            this.title = title;
            this.subtitle = subtitle;
            this.code = code;
        }
        @Override
        public String toString() {
            return subtitle == null || subtitle.isEmpty() ? title : (title + "\n" + subtitle);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(0xFF10131A);
        getWindow().setNavigationBarColor(0xFF10131A);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF10131A);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(12);
        root.setPadding(pad, dp(16), pad, dp(24));
        scroll.addView(root, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Header
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Jelly Star 控制 v3");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        title.setTypeface(null, Typeface.BOLD);
        hdr.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        statusBadge = new TextView(this);
        statusBadge.setText("连接中...");
        statusBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        statusBadge.setPadding(dp(8), dp(3), dp(8), dp(3));
        statusBadge.setTextColor(0xFFCFD8DC);
        statusBadge.setBackground(pillBg(0xFF263238));
        hdr.addView(statusBadge);
        root.addView(hdr);

        addSpacer(root, 10);

        // Card 1: Hardware Side Button Mapper
        LinearLayout keyCard = makeCard();
        keyCard.addView(makeTitle("实体侧键映射（开机键下方）"));
        keyHwInfo = makeSub("支持整机全部已安装 APK + 语音/拍照/扫码等应用内动作");
        keyCard.addView(keyHwInfo);

        addSpacer(keyCard, 6);
        keyLiveReadout = new TextView(this);
        keyLiveReadout.setText("实时检测: 按一下侧键即可读出硬件设备与键值");
        keyLiveReadout.setTextColor(0xFF90CAF9);
        keyLiveReadout.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        keyLiveReadout.setPadding(dp(8), dp(6), dp(8), dp(6));
        keyLiveReadout.setBackground(pillBg(0xFF141C2B));
        keyCard.addView(keyLiveReadout);

        addSpacer(keyCard, 8);
        valShort = addKeyRow(keyCard, "单击", () -> openGesturePicker("SHORT"));
        addSpacer(keyCard, 6);
        valDouble = addKeyRow(keyCard, "双击", () -> openGesturePicker("DOUBLE"));
        addSpacer(keyCard, 6);
        valLong = addKeyRow(keyCard, "长按", () -> openGesturePicker("LONG"));

        addSpacer(keyCard, 8);
        LinearLayout wakeRow = new LinearLayout(this);
        wakeRow.setOrientation(LinearLayout.HORIZONTAL);
        wakeRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView wakeLbl = makeSub("息屏时唤醒并执行动作（手电/灯带/切歌支持息屏盲按）");
        wakeRow.addView(wakeLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        wakeSwitch = new Switch(this);
        wakeSwitch.setChecked(true);
        wakeSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (!updatingUi) {
                curWake = checked;
                saveKeyConfig();
            }
        });
        wakeRow.addView(wakeSwitch);
        keyCard.addView(wakeRow);

        addSpacer(keyCard, 8);
        LinearLayout testRow = new LinearLayout(this);
        testRow.setOrientation(LinearLayout.HORIZONTAL);
        String[][] tests = {{"测试单击", "SHORT"}, {"测试双击", "DOUBLE"}, {"测试长按", "LONG"}};
        for (int i = 0; i < tests.length; i++) {
            final String gCode = tests[i][1];
            TextView tBtn = makePillButton(tests[i][0], 0xFF283593, Color.WHITE);
            tBtn.setOnClickListener(v -> LedBeltClient.testKeyGestureAsync(gCode, ok -> {
                if (!ok) Toast.makeText(this, "后台服务未响应", Toast.LENGTH_SHORT).show();
            }));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tlp.setMargins(i == 0 ? 0 : dp(3), 0, i == 2 ? 0 : dp(3), 0);
            testRow.addView(tBtn, tlp);
        }
        keyCard.addView(testRow);
        root.addView(keyCard);

        addSpacer(root, 10);

        // Card 2: Camera Flashlight
        LinearLayout torchCard = makeCard();
        LinearLayout torchRow = new LinearLayout(this);
        torchRow.setOrientation(LinearLayout.HORIZONTAL);
        torchRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout torchText = new LinearLayout(this);
        torchText.setOrientation(LinearLayout.VERTICAL);
        torchText.addView(makeTitle("后置手电筒"));
        torchText.addView(makeSub("原生相机闪光灯 HAL，下拉快捷栏「手电筒」一键开关"));
        torchRow.addView(torchText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        torchSwitch = new Switch(this);
        torchSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (!updatingUi) {
                TorchManager.setTorchAsync(this, checked, null);
            }
        });
        torchRow.addView(torchSwitch);
        torchCard.addView(torchRow);
        root.addView(torchCard);

        addSpacer(root, 10);

        // Card 3: Rear LED Belt (Monochrome White, 2 channels, Always-On / Breath)
        LinearLayout ledCard = makeCard();
        LinearLayout ledRow = new LinearLayout(this);
        ledRow.setOrientation(LinearLayout.HORIZONTAL);
        ledRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout ledText = new LinearLayout(this);
        ledText.setOrientation(LinearLayout.VERTICAL);
        ledText.addView(makeTitle("背部透明灯带（白光）"));
        ledText.addView(makeSub("硬件为单色白光双通道灯带（无 RGB 彩灯）"));
        ledRow.addView(ledText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ledSwitch = new Switch(this);
        ledSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (!updatingUi) {
                LedBeltClient.applySavedAsync(this, checked, this::updateDaemonBadge);
            }
        });
        ledRow.addView(ledSwitch);
        ledCard.addView(ledRow);

        // 2 hardware channels (bit 0 = 通道1, bit 1 = 通道2)
        addSpacer(ledCard, 8);
        LinearLayout zoneRow = new LinearLayout(this);
        zoneRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] zoneNames = {"灯带通道 1", "灯带通道 2"};
        for (int i = 0; i < 2; i++) {
            CheckBox cb = new CheckBox(this);
            cb.setText(zoneNames[i]);
            cb.setTextColor(0xFFE0E6F0);
            cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            cb.setOnCheckedChangeListener((b, isChecked) -> {
                if (updatingUi) return;
                String mask = (zoneBoxes[1].isChecked() ? "1" : "0")
                    + (zoneBoxes[0].isChecked() ? "1" : "0");
                Prefs.setMask(this, mask);
                if ("00".equals(mask)) {
                    LedBeltClient.applySavedAsync(this, false, this::updateDaemonBadge);
                } else if (Prefs.isLedOn(this)) {
                    scheduleApply();
                }
            });
            zoneBoxes[i] = cb;
            zoneRow.addView(cb, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        ledCard.addView(zoneRow);

        // Mode toggle: Always-On vs Breath
        addSpacer(ledCard, 8);
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        btnModeAlways = makePillButton("常亮模式", 0xFF37474F, Color.WHITE);
        btnModeBreath = makePillButton("呼吸模式", 0xFF263238, 0xFFB0BEC5);
        btnModeAlways.setOnClickListener(v -> {
            Prefs.setLedMode(this, Prefs.MODE_ALWAYS_ON);
            updateModeButtons();
            LedBeltClient.applySavedAsync(this, true, this::updateDaemonBadge);
        });
        btnModeBreath.setOnClickListener(v -> {
            Prefs.setLedMode(this, Prefs.MODE_BREATH);
            updateModeButtons();
            LedBeltClient.applySavedAsync(this, true, this::updateDaemonBadge);
        });
        LinearLayout.LayoutParams mlp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mlp1.setMargins(0, 0, dp(4), 0);
        LinearLayout.LayoutParams mlp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mlp2.setMargins(dp(4), 0, 0, 0);
        modeRow.addView(btnModeAlways, mlp1);
        modeRow.addView(btnModeBreath, mlp2);
        ledCard.addView(modeRow);

        // Brightness slider + presets
        addSpacer(ledCard, 10);
        lblBright = makeSub("白光亮度: 60%");
        ledCard.addView(lblBright);
        seekBright = new SeekBar(this);
        seekBright.setMax(99);
        seekBright.setOnSeekBarChangeListener(new SimpleSeek(p -> {
            int br = p + 1;
            lblBright.setText("白光亮度: " + br + "%");
            if (!updatingUi) {
                Prefs.setBrightness(this, br);
                scheduleApply();
            }
        }));
        ledCard.addView(seekBright);

        addSpacer(ledCard, 6);
        LinearLayout brRow = new LinearLayout(this);
        brRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int brVal : BRIGHT_PRESETS) {
            TextView bBtn = makePillButton(brVal + "%", 0xFF263042, 0xFFE3F2FD);
            bBtn.setOnClickListener(v -> {
                Prefs.setBrightness(this, brVal);
                syncUiFromState();
                LedBeltClient.applySavedAsync(this, true, this::updateDaemonBadge);
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            blp.setMargins(dp(3), 0, dp(3), 0);
            brRow.addView(bBtn, blp);
        }
        ledCard.addView(brRow);
        root.addView(ledCard);

        addSpacer(root, 10);

        // Card 4: Tips
        LinearLayout tipCard = makeCard();
        tipCard.addView(makeTitle("使用说明"));
        tipCard.addView(makeSub(
            "• 单击/双击/长按均可绑定整机任意已安装 APK（如支付宝、Alma、相机等）\n" +
            "• 支持应用内直达动作：Alma 语音对话、相机拍照/快门、支付宝扫一扫/付款码，或自动读取任意 App 内置快捷动作\n" +
            "• 双击保持「无动作」时，单击零延迟立即触发；设置双击后连击间隔约 270ms"));
        root.addView(tipCard);

        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        TorchManager.addListener(this, this);
        LedBeltClient.addListener(this);
        syncUiFromState();
        refreshKeyStatus(true);
        handler.removeCallbacks(keyPollRunnable);
        handler.postDelayed(keyPollRunnable, 1000);
    }

    @Override
    protected void onPause() {
        TorchManager.removeListener(this);
        LedBeltClient.removeListener(this);
        handler.removeCallbacks(debouncedApply);
        handler.removeCallbacks(keyPollRunnable);
        super.onPause();
    }

    @Override
    public void onTorchStateChanged(boolean on, boolean available) {
        updatingUi = true;
        torchSwitch.setChecked(on);
        torchSwitch.setEnabled(available);
        updatingUi = false;
    }

    @Override
    public void onLedStateChanged(boolean on, boolean daemonOk) {
        updatingUi = true;
        ledSwitch.setChecked(on);
        updatingUi = false;
        updateDaemonBadge(daemonOk);
    }

    private void syncUiFromState() {
        updatingUi = true;
        torchSwitch.setChecked(TorchManager.isTorchOn(this));
        ledSwitch.setChecked(Prefs.isLedOn(this));
        String mask = Prefs.getMask(this);
        zoneBoxes[0].setChecked(mask.charAt(1) == '1');
        zoneBoxes[1].setChecked(mask.charAt(0) == '1');
        int br = Prefs.getBrightness(this);
        seekBright.setProgress(br - 1);
        lblBright.setText("白光亮度: " + br + "%");
        updateModeButtons();
        updatingUi = false;
    }

    private void updateModeButtons() {
        boolean isBreath = Prefs.getLedMode(this) == Prefs.MODE_BREATH;
        btnModeAlways.setBackground(pillBg(isBreath ? 0xFF263042 : 0xFF1565C0));
        btnModeAlways.setTextColor(isBreath ? 0xFFB0BEC5 : Color.WHITE);
        btnModeBreath.setBackground(pillBg(isBreath ? 0xFF1565C0 : 0xFF263042));
        btnModeBreath.setTextColor(isBreath ? Color.WHITE : 0xFFB0BEC5);
    }

    private void refreshKeyStatus(boolean syncConfig) {
        LedBeltClient.getKeyStatusAsync(st -> {
            updateDaemonBadge(st.daemonOk);
            if (!st.daemonOk) return;
            if (syncConfig) {
                updatingUi = true;
                curShort = st.shortAction;
                curDouble = st.doubleAction;
                curLong = st.longAction;
                curWake = st.wakeOnPress;
                wakeSwitch.setChecked(curWake);
                updateKeyLabels();
                updatingUi = false;
            }
            if (st.watchedDevices != null && !"none".equals(st.watchedDevices)) {
                keyHwInfo.setText("已挂载输入: " + st.watchedDevices + " (键值 249/250)");
            }
            if (st.pressCount > 0 && st.lastScancode > 0) {
                String gText = "SHORT".equals(st.lastGesture) ? "单击"
                    : "DOUBLE".equals(st.lastGesture) ? "双击"
                    : "LONG".equals(st.lastGesture) ? "长按" : st.lastGesture;
                keyLiveReadout.setText(String.format(Locale.US,
                    "已读取按键: %s · scancode %d (0x%02X) · %s (#%d)",
                    st.lastDevice, st.lastScancode, st.lastScancode, gText, st.pressCount));
                keyLiveReadout.setTextColor(0xFFB9F6CA);
                keyLiveReadout.setBackground(pillBg(0xFF163322));
            }
        });
    }

    private void updateKeyLabels() {
        valShort.setText(formatAction(curShort, false));
        valDouble.setText(formatAction(curDouble, true));
        valLong.setText(formatAction(curLong, false));
    }

    private String formatAction(String action, boolean isDouble) {
        if (action == null || "NONE".equals(action)) {
            return isDouble ? "无动作（单击零延迟）" : "无动作";
        }
        switch (action) {
            case "ALMA_VOICE": return "Alma · 语音对话";
            case "ALMA_NEW": return "Alma · 新建对话";
            case "ALMA_AGENTS": return "Alma · Agents 面板";
            case "ASSIST": return "系统默认 AI 助手";
            case "VOICE_CMD": return "系统语音指令 / 语音搜索";
            case "CAM_CAPTURE": return "相机 · 智能拍照 / 快门";
            case "CAM_PHOTO": return "相机 · 拍照模式";
            case "CAM_VIDEO": return "相机 · 录像模式";
            case "TORCH": return "开关后置手电筒";
            case "LEDBELT": return "开关背部白光灯带";
            case "SCREENSHOT": return "立即截屏";
            case "MEDIA_PLAY_PAUSE": return "媒体播放 / 暂停";
            case "MEDIA_NEXT": return "媒体下一曲";
            case "RINGER_CYCLE": return "响铃 / 振动切换";
            case "WECHAT_SCAN": return "微信 · 扫一扫";
            case "URI:alipays://platformapi/startapp?appId=10000007": return "支付宝 · 扫一扫";
            case "URI:alipays://platformapi/startapp?appId=20000056": return "支付宝 · 付款码";
            case "URI:alipays://platformapi/startapp?appId=200011235": return "支付宝 · 乘车码";
        }
        if (action.startsWith("APP:")) {
            String pkg = action.substring(4);
            String appLabel = lookupAppLabel(pkg);
            return appLabel != null ? ("启动 " + appLabel) : ("启动 " + pkg);
        }
        if (action.startsWith("ACT:")) {
            String comp = action.substring(4);
            int slash = comp.indexOf('/');
            String pkg = slash > 0 ? comp.substring(0, slash) : comp;
            String cls = slash > 0 ? comp.substring(slash + 1) : comp;
            int dot = cls.lastIndexOf('.');
            String shortCls = dot >= 0 ? cls.substring(dot + 1) : cls;
            String appLabel = lookupAppLabel(pkg);
            return (appLabel != null ? appLabel : pkg) + " · " + shortCls;
        }
        if (action.startsWith("ACTA:")) {
            String rest = action.substring(5);
            int semi = rest.indexOf(';');
            String comp = semi > 0 ? rest.substring(0, semi) : rest;
            String act = semi > 0 ? rest.substring(semi + 1) : "";
            int slash = comp.indexOf('/');
            String pkg = slash > 0 ? comp.substring(0, slash) : comp;
            int dot = act.lastIndexOf('.');
            String shortAct = dot >= 0 ? act.substring(dot + 1) : act;
            String appLabel = lookupAppLabel(pkg);
            return (appLabel != null ? appLabel : pkg) + " · " + shortAct;
        }
        if (action.startsWith("URI:")) {
            return "快捷链接 · " + action.substring(4);
        }
        return action;
    }

    private String lookupAppLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            CharSequence cs = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            return cs != null ? cs.toString() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private void saveKeyConfig() {
        updateKeyLabels();
        LedBeltClient.setKeyConfigAsync(curShort, curDouble, curLong, curWake, ok -> {
            updateDaemonBadge(ok);
            Toast.makeText(this, ok ? "侧键映射已保存" : "保存失败：后台服务未连接", Toast.LENGTH_SHORT).show();
        });
    }

    private void applyGesture(String gesture, String action) {
        if ("SHORT".equals(gesture)) curShort = action;
        else if ("DOUBLE".equals(gesture)) curDouble = action;
        else if ("LONG".equals(gesture)) curLong = action;
        saveKeyConfig();
    }

    private void openGesturePicker(final String gesture) {
        String title = "SHORT".equals(gesture) ? "设置单击动作"
            : "DOUBLE".equals(gesture) ? "设置双击动作" : "设置长按动作";
        String[] choices = {
            "打开整机任意应用 (全部已安装 APK)...",
            "语音 / 拍照 / 扫码等应用内快捷动作...",
            "读取指定 App 的内置快捷方式 / 页面...",
            "硬件与系统控制 (手电 / 灯带 / 截屏 / 媒体)...",
            "自定义 Deep Link / Scheme URI...",
            "无动作"
        };
        new AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(choices, (d, which) -> {
                switch (which) {
                    case 0: openFullAppPicker(gesture, false); break;
                    case 1: openPresetInAppActionsPicker(gesture); break;
                    case 2: openFullAppPicker(gesture, true); break;
                    case 3: openHardwareSystemActionsPicker(gesture); break;
                    case 4: openCustomUriDialog(gesture); break;
                    default: applyGesture(gesture, "NONE"); break;
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void openPresetInAppActionsPicker(final String gesture) {
        final List<ActionOption> opts = new ArrayList<>();
        opts.add(new ActionOption("Alma · 直接语音对话 (Voice Chat)", "唤醒 Alma 并立即进入语音输入模式", "ALMA_VOICE"));
        opts.add(new ActionOption("Alma · 新建对话 (New Chat)", "唤醒 Alma 并开启新会话", "ALMA_NEW"));
        opts.add(new ActionOption("Alma · Agents 面板", "直达 alma://widget/agents", "ALMA_AGENTS"));
        opts.add(new ActionOption("相机 · 智能拍照 / 快门", "未开相机则启动拍照；已在相机内则直接按下快门拍照", "CAM_CAPTURE"));
        opts.add(new ActionOption("相机 · 启动拍照模式", "STILL_IMAGE_CAMERA（支持锁屏相机）", "CAM_PHOTO"));
        opts.add(new ActionOption("相机 · 启动录像模式", "VIDEO_CAMERA", "CAM_VIDEO"));
        opts.add(new ActionOption("支付宝 · 打开首页", "com.eg.android.AlipayGphone", "APP:com.eg.android.AlipayGphone"));
        opts.add(new ActionOption("支付宝 · 扫一扫", "alipays://platformapi/startapp?appId=10000007", "URI:alipays://platformapi/startapp?appId=10000007"));
        opts.add(new ActionOption("支付宝 · 付款码", "alipays://platformapi/startapp?appId=20000056", "URI:alipays://platformapi/startapp?appId=20000056"));
        opts.add(new ActionOption("支付宝 · 乘车码", "alipays://platformapi/startapp?appId=200011235", "URI:alipays://platformapi/startapp?appId=200011235"));
        opts.add(new ActionOption("微信 · 扫一扫", "直达微信扫码页", "WECHAT_SCAN"));
        opts.add(new ActionOption("系统语音指令 (VOICE_COMMAND)", "触发语音助手 / 语音搜索（无则回退 Alma 语音）", "VOICE_CMD"));
        opts.add(new ActionOption("系统默认 AI 助手 (ACTION_ASSIST)", "触发系统当前默认数字助理", "ASSIST"));

        showActionOptionsDialog("选择应用内快捷动作", opts, chosen -> applyGesture(gesture, chosen.code));
    }

    private void openHardwareSystemActionsPicker(final String gesture) {
        final List<ActionOption> opts = new ArrayList<>();
        opts.add(new ActionOption("开关后置手电筒", "支持息屏直接盲按开关", "TORCH"));
        opts.add(new ActionOption("开关背部白光灯带", "支持息屏直接盲按开关", "LEDBELT"));
        opts.add(new ActionOption("立即截屏", "亮屏时触发系统截屏", "SCREENSHOT"));
        opts.add(new ActionOption("媒体播放 / 暂停", "支持息屏盲按控制音乐/播客", "MEDIA_PLAY_PAUSE"));
        opts.add(new ActionOption("媒体下一曲", "支持息屏盲按切歌", "MEDIA_NEXT"));
        opts.add(new ActionOption("响铃 / 振动模式切换", "一键切换静音振动与正常响铃", "RINGER_CYCLE"));

        showActionOptionsDialog("硬件与系统快捷控制", opts, chosen -> applyGesture(gesture, chosen.code));
    }

    private List<AppItem> queryAllInstalledApps() {
        PackageManager pm = getPackageManager();
        Map<String, AppItem> unique = new LinkedHashMap<>();

        // 1. All apps with MAIN/LAUNCHER activities
        Intent q = new Intent(Intent.ACTION_MAIN);
        q.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> launchables = pm.queryIntentActivities(q, 0);
        for (ResolveInfo ri : launchables) {
            if (ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            if (unique.containsKey(pkg)) continue;
            CharSequence l = ri.loadLabel(pm);
            String label = (l != null && l.length() > 0) ? l.toString() : pkg;
            boolean isSys = (ri.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                && (ri.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0;
            unique.put(pkg, new AppItem(label, pkg, isSys));
        }

        // 2. Also scan getInstalledApplications so user-installed APKs without standard LAUNCHER category are never missed
        List<ApplicationInfo> installed = pm.getInstalledApplications(0);
        for (ApplicationInfo ai : installed) {
            if (ai == null || unique.containsKey(ai.packageName)) continue;
            boolean isUserApp = (ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0
                || (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
            Intent launch = pm.getLaunchIntentForPackage(ai.packageName);
            if (isUserApp || launch != null) {
                CharSequence l = pm.getApplicationLabel(ai);
                String label = (l != null && l.length() > 0) ? l.toString() : ai.packageName;
                unique.put(ai.packageName, new AppItem(label, ai.packageName, !isUserApp));
            }
        }

        List<AppItem> allApps = new ArrayList<>(unique.values());
        Collections.sort(allApps, (a, b) -> {
            int pa = appSortPriority(a), pb = appSortPriority(b);
            if (pa != pb) return Integer.compare(pa, pb);
            return a.label.compareToIgnoreCase(b.label);
        });
        return allApps;
    }

    private static int appSortPriority(AppItem item) {
        String p = item.pkg.toLowerCase(Locale.ROOT);
        if (p.equals("me.yetone.alma")) return 0;
        if (!item.isSystem) return 1; // User-installed apps (Alipay, WeChat, etc.) right at the top!
        return 2;
    }

    private void openFullAppPicker(final String gesture, final boolean inspectAppActions) {
        final List<AppItem> allApps = queryAllInstalledApps();

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(8), dp(12), dp(8));

        EditText search = new EditText(this);
        search.setHint("搜索全部 " + allApps.size() + " 个应用名称或包名...");
        search.setSingleLine(true);
        box.addView(search);

        ListView lv = new ListView(this);
        final List<AppItem> filtered = new ArrayList<>(allApps);
        final ArrayAdapter<AppItem> adapter = new ArrayAdapter<>(
            this, android.R.layout.simple_list_item_1, filtered);
        lv.setAdapter(adapter);
        box.addView(lv, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(330)));

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                String kw = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                filtered.clear();
                for (AppItem it : allApps) {
                    if (kw.isEmpty()
                            || it.label.toLowerCase(Locale.ROOT).contains(kw)
                            || it.pkg.toLowerCase(Locale.ROOT).contains(kw)) {
                        filtered.add(it);
                    }
                }
                adapter.notifyDataSetChanged();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        AlertDialog dlg = new AlertDialog.Builder(this)
            .setTitle(inspectAppActions ? "选择应用以读取其快捷动作" : "选择要启动的应用 (" + allApps.size() + ")")
            .setView(box)
            .setNegativeButton("取消", null)
            .create();
        lv.setOnItemClickListener((parent, view, position, id) -> {
            AppItem chosen = filtered.get(position);
            dlg.dismiss();
            if (inspectAppActions) {
                openSingleAppActionsDialog(gesture, chosen);
            } else {
                applyGesture(gesture, "APP:" + chosen.pkg);
            }
        });
        dlg.show();
    }

    private void openSingleAppActionsDialog(final String gesture, final AppItem app) {
        List<ActionOption> opts = new ArrayList<>();
        opts.add(new ActionOption("直接打开 " + app.label, app.pkg, "APP:" + app.pkg));

        // Known rich shortcuts for popular apps
        if ("me.yetone.alma".equals(app.pkg)) {
            opts.add(new ActionOption("Alma · 语音对话 (Voice Chat)", "me.yetone.alma.action.VOICE_CHAT", "ALMA_VOICE"));
            opts.add(new ActionOption("Alma · 新建对话 (New Chat)", "me.yetone.alma.action.NEW_CHAT", "ALMA_NEW"));
            opts.add(new ActionOption("Alma · Agents 面板", "alma://widget/agents", "ALMA_AGENTS"));
        } else if ("com.eg.android.AlipayGphone".equals(app.pkg)) {
            opts.add(new ActionOption("支付宝 · 扫一扫", "alipays://platformapi/startapp?appId=10000007", "URI:alipays://platformapi/startapp?appId=10000007"));
            opts.add(new ActionOption("支付宝 · 付款码", "alipays://platformapi/startapp?appId=20000056", "URI:alipays://platformapi/startapp?appId=20000056"));
            opts.add(new ActionOption("支付宝 · 乘车码", "alipays://platformapi/startapp?appId=200011235", "URI:alipays://platformapi/startapp?appId=200011235"));
        } else if ("com.tencent.mm".equals(app.pkg)) {
            opts.add(new ActionOption("微信 · 扫一扫", "LauncherUI.From.Scaner.Shortcut", "WECHAT_SCAN"));
        } else if (app.pkg.toLowerCase(Locale.ROOT).contains("camera")) {
            opts.add(new ActionOption("相机 · 智能拍照 / 快门", "未开相机则打开，已在相机内则按快门", "CAM_CAPTURE"));
            opts.add(new ActionOption("相机 · 拍照模式", "STILL_IMAGE_CAMERA", "CAM_PHOTO"));
            opts.add(new ActionOption("相机 · 录像模式", "VIDEO_CAMERA", "CAM_VIDEO"));
        }

        // Dynamically parse AndroidManifest android.app.shortcuts XML from this APK!
        opts.addAll(parseStaticShortcutsForPackage(app.pkg, app.label));

        // Also list exported Activities of this APK
        try {
            PackageManager pm = getPackageManager();
            PackageInfo pi = pm.getPackageInfo(app.pkg, PackageManager.GET_ACTIVITIES);
            if (pi.activities != null) {
                for (ActivityInfo ai : pi.activities) {
                    if (ai == null || !ai.exported) continue;
                    if (ai.permission != null && !ai.permission.isEmpty()) continue;
                    String comp = ai.packageName + "/" + ai.name;
                    CharSequence cs = ai.loadLabel(pm);
                    String actLabel = (cs != null && cs.length() > 0 && !cs.toString().equals(app.label))
                        ? cs.toString()
                        : ai.name.substring(ai.name.lastIndexOf('.') + 1);
                    opts.add(new ActionOption("页面 · " + actLabel, comp, "ACT:" + comp));
                }
            }
        } catch (Exception ignored) {}

        showActionOptionsDialog(app.label + " 动作列表", opts, chosen -> applyGesture(gesture, chosen.code));
    }

    private List<ActionOption> parseStaticShortcutsForPackage(String pkg, String appLabel) {
        List<ActionOption> found = new ArrayList<>();
        PackageManager pm = getPackageManager();
        try {
            PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES | PackageManager.GET_META_DATA);
            Resources res = pm.getResourcesForApplication(pkg);
            List<Integer> xmlResIds = new ArrayList<>();
            if (pi.activities != null) {
                for (ActivityInfo ai : pi.activities) {
                    if (ai.metaData != null) {
                        int id = ai.metaData.getInt("android.app.shortcuts", 0);
                        if (id != 0 && !xmlResIds.contains(id)) {
                            xmlResIds.add(id);
                        }
                    }
                }
            }
            for (int xmlId : xmlResIds) {
                try (XmlResourceParser xpp = res.getXml(xmlId)) {
                    String curLabel = null;
                    String curId = null;
                    int ev = xpp.getEventType();
                    while (ev != XmlPullParser.END_DOCUMENT) {
                        if (ev == XmlPullParser.START_TAG) {
                            String tag = xpp.getName();
                            if ("shortcut".equals(tag)) {
                                curId = xpp.getAttributeValue(ANDROID_NS, "shortcutId");
                                int labelRes = xpp.getAttributeResourceValue(ANDROID_NS, "shortcutShortLabel", 0);
                                if (labelRes == 0) {
                                    labelRes = xpp.getAttributeResourceValue(ANDROID_NS, "shortcutLongLabel", 0);
                                }
                                if (labelRes != 0) {
                                    try { curLabel = res.getString(labelRes); } catch (Exception e) { curLabel = curId; }
                                } else {
                                    curLabel = xpp.getAttributeValue(ANDROID_NS, "shortcutShortLabel");
                                    if (curLabel == null) curLabel = curId;
                                }
                            } else if ("intent".equals(tag) && curId != null) {
                                String act = xpp.getAttributeValue(ANDROID_NS, "action");
                                String tPkg = xpp.getAttributeValue(ANDROID_NS, "targetPackage");
                                String tCls = xpp.getAttributeValue(ANDROID_NS, "targetClass");
                                String data = xpp.getAttributeValue(ANDROID_NS, "data");
                                String code = null;
                                if (data != null && data.contains("://") && !data.contains(" ") && !data.contains("|")) {
                                    code = "URI:" + data;
                                } else if (tCls != null) {
                                    String usePkg = (tPkg != null && !tPkg.isEmpty()) ? tPkg : pkg;
                                    String fullCls = tCls.startsWith(".") ? (usePkg + tCls) : tCls;
                                    String comp = usePkg + "/" + fullCls;
                                    if (act != null && !act.isEmpty() && !Intent.ACTION_VIEW.equals(act) && !Intent.ACTION_MAIN.equals(act)) {
                                        code = "ACTA:" + comp + ";" + act;
                                    } else {
                                        code = "ACT:" + comp;
                                    }
                                }
                                if (code != null) {
                                    String title = "快捷方式 · " + (curLabel != null ? curLabel : curId);
                                    found.add(new ActionOption(title, code, code));
                                    curId = null; // take primary intent of shortcut
                                }
                            }
                        }
                        ev = xpp.next();
                    }
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
        return found;
    }

    private void openCustomUriDialog(final String gesture) {
        EditText input = new EditText(this);
        input.setHint("例如 alipays://platformapi/startapp?appId=10000007");
        input.setSingleLine(true);
        String cur = "SHORT".equals(gesture) ? curShort : "DOUBLE".equals(gesture) ? curDouble : curLong;
        if (cur != null && cur.startsWith("URI:")) {
            input.setText(cur.substring(4));
        }
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(16), dp(10), dp(16), dp(4));
        box.addView(input, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this)
            .setTitle("自定义 Deep Link / URI")
            .setView(box)
            .setPositiveButton("保存", (d, w) -> {
                String u = input.getText() == null ? "" : input.getText().toString().trim();
                if (!u.contains("://") || u.contains(" ") || u.contains("|")) {
                    Toast.makeText(this, "请输入合法的 scheme:// 链接（不含空格）", Toast.LENGTH_SHORT).show();
                    return;
                }
                applyGesture(gesture, "URI:" + u);
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private interface OptionConsumer {
        void onChosen(ActionOption opt);
    }

    private void showActionOptionsDialog(String title, List<ActionOption> options, OptionConsumer cb) {
        ListView lv = new ListView(this);
        ArrayAdapter<ActionOption> adapter = new ArrayAdapter<>(
            this, android.R.layout.simple_list_item_1, options);
        lv.setAdapter(adapter);
        AlertDialog dlg = new AlertDialog.Builder(this)
            .setTitle(title)
            .setView(lv)
            .setNegativeButton("取消", null)
            .create();
        lv.setOnItemClickListener((parent, view, pos, id) -> {
            dlg.dismiss();
            cb.onChosen(options.get(pos));
        });
        dlg.show();
    }

    private TextView addKeyRow(LinearLayout parent, String label, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(9), dp(10), dp(9));
        row.setBackground(pillBg(0xFF242B3A));
        row.setOnClickListener(v -> onClick.run());

        TextView left = new TextView(this);
        left.setText(label);
        left.setTextColor(Color.WHITE);
        left.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        left.setTypeface(null, Typeface.BOLD);
        row.addView(left, new LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView val = new TextView(this);
        val.setText("...");
        val.setTextColor(0xFFB3E5FC);
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        val.setSingleLine(true);
        row.addView(val, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView arrow = new TextView(this);
        arrow.setText("修改 ›");
        arrow.setTextColor(0xFF90A4AE);
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        row.addView(arrow);

        parent.addView(row);
        return val;
    }

    private void updateDaemonBadge(boolean ok) {
        if (ok) {
            statusBadge.setText("硬件服务正常");
            statusBadge.setTextColor(0xFFB9F6CA);
            statusBadge.setBackground(pillBg(0xFF1B5E20));
        } else {
            statusBadge.setText("硬件服务未连");
            statusBadge.setTextColor(0xFFFFCCBC);
            statusBadge.setBackground(pillBg(0xFFBF360C));
        }
    }

    private void scheduleApply() {
        handler.removeCallbacks(debouncedApply);
        handler.postDelayed(debouncedApply, 100);
    }

    private TextView makePillButton(String text, int bgColor, int textColor) {
        TextView btn = new TextView(this);
        btn.setText(text);
        btn.setGravity(Gravity.CENTER);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        btn.setTextColor(textColor);
        btn.setBackground(pillBg(bgColor));
        btn.setPadding(dp(6), dp(8), dp(6), dp(8));
        return btn;
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1B202C);
        bg.setCornerRadius(dp(14));
        card.setBackground(bg);
        return card;
    }

    private GradientDrawable pillBg(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(10));
        return d;
    }

    private TextView makeTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    private TextView makeSub(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFF9AA5B8);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        return tv;
    }

    private void addSpacer(LinearLayout parent, int dpVal) {
        View v = new View(this);
        parent.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(dpVal)));
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private interface IntConsumer { void accept(int v); }

    private static class SimpleSeek implements SeekBar.OnSeekBarChangeListener {
        private final IntConsumer cb;
        SimpleSeek(IntConsumer cb) { this.cb = cb; }
        @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) { cb.accept(p); }
        @Override public void onStartTrackingTouch(SeekBar s) {}
        @Override public void onStopTrackingTouch(SeekBar s) {}
    }
}
