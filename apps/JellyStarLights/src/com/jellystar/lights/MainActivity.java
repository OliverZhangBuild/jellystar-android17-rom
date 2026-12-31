package com.jellystar.lights;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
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

    // Capacitive key haptic strength controls (Off 0ms / Light 15ms / Crisp 24ms / Strong 36ms)
    private static final int[] HAPTIC_VALUES = {
        Prefs.HAPTIC_OFF, Prefs.HAPTIC_LIGHT, Prefs.HAPTIC_CRISP, Prefs.HAPTIC_STRONG
    };
    private static final String[] HAPTIC_LABELS = {"关闭", "轻柔 15ms", "清脆 24ms", "强劲 36ms"};
    private final TextView[] hapticBtns = new TextView[4];
    private int curHapticMs = Prefs.HAPTIC_CRISP;

    // Rear white LED belt controls (2 real hardware channels, white-only, 2000mAh battery guard)
    private final CheckBox[] zoneBoxes = new CheckBox[2];
    private TextView btnModeAlways, btnModeBreath;
    private SeekBar seekBright;
    private TextView lblBright;
    private TextView ledStatusSub;
    private Switch ledGuardSwitch;
    private boolean curLedGuard = true;
    private String curLedThrottle = "NONE";

    // Hardware side key controls
    private TextView keyHwInfo;
    private TextView keyLiveReadout;
    private TextView valShort, valDouble, valLong;
    private Switch wakeSwitch;
    private String curShort = "APP:me.yetone.alma";
    private String curDouble = "NONE";
    private String curLong = "NONE";
    private boolean curWake = true;

    // NFC Door Access Card & Tap-to-Pay Hub controls
    private ScrollView rootScroll;
    private LinearLayout nfcCard;
    private Switch nfcSwitch;
    private Switch nfcRfGuardSwitch;
    private TextView nfcStatusSub;
    private TextView nfcPaySub;
    private LinearLayout nfcCardsBox;
    private NfcAdapter nfcAdapter;
    private boolean nfcReaderDialogActive = false;
    private int curNfcState = 0;
    private boolean curNfcRfGuard = true;
    private boolean curNfcEmuActive = false;
    private String curNfcActiveUid = "";

    private TextView btnUsbCharging;
    private TextView btnUsbMtp;
    private TextView usbStatusSub;
    private boolean curUsbMtp = false;
    private TextView btnBgFreeze;
    private TextView bgFreezeSub;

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
        if (handleQsTilePreferences(getIntent())) {
            return;
        }
        getWindow().setStatusBarColor(0xFF10131A);
        getWindow().setNavigationBarColor(0xFF10131A);

        ScrollView scroll = new ScrollView(this);
        rootScroll = scroll;
        scroll.setBackgroundColor(0xFF10131A);
        scroll.setFillViewport(true);
        nfcAdapter = NfcAdapter.getDefaultAdapter(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        final int baseHoriz = dp(10);
        final int baseTop = dp(8);
        final int baseBottom = dp(18);
        root.setPadding(baseHoriz, baseTop, baseHoriz, baseBottom);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            scroll.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        scroll.addView(root, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Compact Header for 3.0" 480x854 viewport
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Jelly Star 控制");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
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

        addSpacer(root, 8);

        // Card 1: Capacitive Navigation Key Haptics (Off / Light 15ms / Crisp 24ms / Strong 36ms)
        LinearLayout hapCard = makeCard();
        hapCard.addView(makeTitle("电容三键震感"));
        hapCard.addView(makeSub("返回 / 主页 / 多任务轻触震动 · 关闭后彻底无震感 · 息屏防误触"));
        addSpacer(hapCard, 6);
        LinearLayout hapRow = new LinearLayout(this);
        hapRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < HAPTIC_VALUES.length; i++) {
            final int msVal = HAPTIC_VALUES[i];
            TextView hBtn = makePillButton(HAPTIC_LABELS[i], 0xFF242B3A, 0xFFB0BEC5);
            hBtn.setOnClickListener(v -> {
                curHapticMs = msVal;
                updateHapticButtons();
                LedBeltClient.setCapHapticAsync(this, msVal, msVal > 0, ok -> {
                    updateDaemonBadge(ok);
                    if (!ok) Toast.makeText(this, "后台服务未响应", Toast.LENGTH_SHORT).show();
                });
            });
            hapticBtns[i] = hBtn;
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            hlp.setMargins(i == 0 ? 0 : dp(2), 0, i == (HAPTIC_VALUES.length - 1) ? 0 : dp(2), 0);
            hapRow.addView(hBtn, hlp);
        }
        hapCard.addView(hapRow);
        root.addView(hapCard);

        addSpacer(root, 8);

        // Card 1B: NFC Door Card & Tap-to-Pay Hub (Alipay / UnionPay / 13.56MHz)
        nfcCard = makeCard();
        LinearLayout nfcHdrRow = new LinearLayout(this);
        nfcHdrRow.setOrientation(LinearLayout.HORIZONTAL);
        nfcHdrRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout nfcHdrText = new LinearLayout(this);
        nfcHdrText.setOrientation(LinearLayout.VERTICAL);
        nfcHdrText.addView(makeTitle("NFC 门禁与贴一贴"));
        nfcStatusSub = makeSub("检测 NFC 状态中...");
        nfcHdrText.addView(nfcStatusSub);
        nfcHdrRow.addView(nfcHdrText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        nfcSwitch = new Switch(this);
        nfcSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (!updatingUi) {
                nfcStatusSub.setText(checked ? "正在开启 NFC..." : "正在关闭 NFC...");
                LedBeltClient.setNfcEnabledAsync(this, checked, ok -> {
                    if (!ok) Toast.makeText(this, "NFC 切换失败", Toast.LENGTH_SHORT).show();
                    handler.postDelayed(this::refreshNfcStatus, 350);
                });
            }
        });
        nfcHdrRow.addView(nfcSwitch);
        nfcCard.addView(nfcHdrRow);

        addSpacer(nfcCard, 5);
        nfcPaySub = makeSub("默认支付: 检测中... · 不拦截支付宝「碰一下」NDEF");
        nfcCard.addView(nfcPaySub);

        addSpacer(nfcCard, 5);
        LinearLayout nfcGuardRow = new LinearLayout(this);
        nfcGuardRow.setOrientation(LinearLayout.HORIZONTAL);
        nfcGuardRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView nfcGuardLbl = makeSub("息屏关闭读卡轮询 (0mA 省电，保留 HCE 监听)");
        nfcGuardRow.addView(nfcGuardLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        nfcRfGuardSwitch = new Switch(this);
        nfcRfGuardSwitch.setChecked(true);
        nfcRfGuardSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (!updatingUi) {
                curNfcRfGuard = checked;
                LedBeltClient.setNfcRfGuardAsync(this, checked, ok -> refreshNfcStatus());
            }
        });
        nfcGuardRow.addView(nfcRfGuardSwitch);
        nfcCard.addView(nfcGuardRow);

        addSpacer(nfcCard, 6);
        LinearLayout nfcBtnRow = new LinearLayout(this);
        nfcBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView btnScanCard = makePillButton("读卡建档", 0xFF00695C, Color.WHITE);
        btnScanCard.setOnClickListener(v -> openNfcScanDialog());
        TextView btnWriteCard = makePillButton("写卡/标签", 0xFF283593, Color.WHITE);
        btnWriteCard.setOnClickListener(v -> openNfcWriteMenuDialog());
        TextView btnStopEmu = makePillButton("停止模拟", 0xFF37474F, 0xFFE0E6F0);
        btnStopEmu.setOnClickListener(v -> stopNfcEmulation());
        TextView btnPaySettings = makePillButton("支付设置", 0xFF263042, 0xFFB3E5FC);
        btnPaySettings.setOnClickListener(v -> openSystemNfcPaymentSettings());
        TextView[] nBtns = {btnScanCard, btnWriteCard, btnStopEmu, btnPaySettings};
        for (int i = 0; i < nBtns.length; i++) {
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            nlp.setMargins(i == 0 ? 0 : dp(2), 0, i == nBtns.length - 1 ? 0 : dp(2), 0);
            nfcBtnRow.addView(nBtns[i], nlp);
        }
        nfcCard.addView(nfcBtnRow);

        addSpacer(nfcCard, 6);
        nfcCardsBox = new LinearLayout(this);
        nfcCardsBox.setOrientation(LinearLayout.VERTICAL);
        nfcCard.addView(nfcCardsBox);
        root.addView(nfcCard);

        addSpacer(root, 8);

        // Card 1.5: USB Mode Quick Toggle (2-option: Charging Only / File Transfer MTP)
        LinearLayout usbCard = makeCard();
        usbCard.addView(makeTitle("USB 连接模式"));
        usbStatusSub = makeSub("正在读取 USB 状态...");
        usbCard.addView(usbStatusSub);
        addSpacer(usbCard, 6);

        LinearLayout usbRow = new LinearLayout(this);
        usbRow.setOrientation(LinearLayout.HORIZONTAL);
        btnUsbCharging = makePillButton("⚡ 仅充电 (无传输)", 0xFF283593, Color.WHITE);
        btnUsbMtp = makePillButton("📁 文件传输 (MTP)", 0xFF283040, 0xFFB0BEC5);
        LinearLayout.LayoutParams uLp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        uLp1.setMargins(0, 0, dp(4), 0);
        LinearLayout.LayoutParams uLp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        uLp2.setMargins(dp(4), 0, 0, 0);
        usbRow.addView(btnUsbCharging, uLp1);
        usbRow.addView(btnUsbMtp, uLp2);
        usbCard.addView(usbRow);

        btnUsbCharging.setOnClickListener(v -> applyUsbMode(false));
        btnUsbMtp.setOnClickListener(v -> applyUsbMode(true));
        root.addView(usbCard);

        addSpacer(root, 8);

        // Card 2: Camera Flashlight (Compact single row)
        LinearLayout torchCard = makeCard();
        LinearLayout torchRow = new LinearLayout(this);
        torchRow.setOrientation(LinearLayout.HORIZONTAL);
        torchRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout torchText = new LinearLayout(this);
        torchText.setOrientation(LinearLayout.VERTICAL);
        torchText.addView(makeTitle("后置手电筒"));
        torchText.addView(makeSub("原生相机闪光灯 · 10 分钟防误触自动熄灭"));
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

        addSpacer(root, 8);

        // Card 2.5: One-Tap Background Resident Freeze (2000mAh / 8GB RAM optimization)
        LinearLayout freezeCard = makeCard();
        freezeCard.addView(makeTitle("后台驻留冻结"));
        bgFreezeSub = makeSub("安全清理缓存及高耗电后台（不影响前台 / 音乐 / 输入法 / NFC）");
        freezeCard.addView(bgFreezeSub);
        addSpacer(freezeCard, 6);
        btnBgFreeze = makePillButton("一键冻结后台驻留 (释放内存/省电)", 0xFF1565C0, Color.WHITE);
        btnBgFreeze.setPadding(dp(8), dp(8), dp(8), dp(8));
        btnBgFreeze.setOnClickListener(v -> runBgFreeze());
        freezeCard.addView(btnBgFreeze);
        root.addView(freezeCard);

        addSpacer(root, 8);

        // Card 3: Rear LED Belt (Monochrome White, 2 channels, Always-On / Breath, 2000mAh guard)
        LinearLayout ledCard = makeCard();
        LinearLayout ledRow = new LinearLayout(this);
        ledRow.setOrientation(LinearLayout.HORIZONTAL);
        ledRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout ledText = new LinearLayout(this);
        ledText.setOrientation(LinearLayout.VERTICAL);
        ledText.addView(makeTitle("背部透明灯带"));
        ledStatusSub = makeSub("单色白光双通道灯带");
        ledText.addView(ledStatusSub);
        ledRow.addView(ledText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ledSwitch = new Switch(this);
        ledSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (!updatingUi) {
                LedBeltClient.applySavedAsync(this, checked, ok -> {
                    updateDaemonBadge(ok);
                    refreshKeyStatus(false);
                });
            }
        });
        ledRow.addView(ledSwitch);
        ledCard.addView(ledRow);

        // 2 hardware channels (bit 0 = 通道1, bit 1 = 通道2)
        addSpacer(ledCard, 6);
        LinearLayout zoneRow = new LinearLayout(this);
        zoneRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] zoneNames = {"通道 1", "通道 2"};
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
        addSpacer(ledCard, 6);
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
        mlp1.setMargins(0, 0, dp(3), 0);
        LinearLayout.LayoutParams mlp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mlp2.setMargins(dp(3), 0, 0, 0);
        modeRow.addView(btnModeAlways, mlp1);
        modeRow.addView(btnModeBreath, mlp2);
        ledCard.addView(modeRow);

        // Brightness slider + presets
        addSpacer(ledCard, 6);
        lblBright = makeSub("亮度: 60%");
        ledCard.addView(lblBright);
        seekBright = new SeekBar(this);
        seekBright.setMax(99);
        seekBright.setOnSeekBarChangeListener(new SimpleSeek(p -> {
            int br = p + 1;
            lblBright.setText("亮度: " + br + "%");
            if (!updatingUi) {
                Prefs.setBrightness(this, br);
                scheduleApply();
            }
        }));
        ledCard.addView(seekBright);

        addSpacer(ledCard, 4);
        LinearLayout brRow = new LinearLayout(this);
        brRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < BRIGHT_PRESETS.length; i++) {
            final int brVal = BRIGHT_PRESETS[i];
            TextView bBtn = makePillButton(brVal + "%", 0xFF263042, 0xFFE3F2FD);
            bBtn.setOnClickListener(v -> {
                Prefs.setBrightness(this, brVal);
                syncUiFromState();
                LedBeltClient.applySavedAsync(this, true, this::updateDaemonBadge);
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            blp.setMargins(i == 0 ? 0 : dp(2), 0, i == (BRIGHT_PRESETS.length - 1) ? 0 : dp(2), 0);
            brRow.addView(bBtn, blp);
        }
        ledCard.addView(brRow);

        // 2000mAh Battery Saver / Low-battery LED belt protection toggle
        addSpacer(ledCard, 6);
        LinearLayout guardRow = new LinearLayout(this);
        guardRow.setOrientation(LinearLayout.HORIZONTAL);
        guardRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView guardLbl = makeSub("省电保护 (≤25%或省电模式降功耗 · ≤15%自动关灯)");
        guardRow.addView(guardLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ledGuardSwitch = new Switch(this);
        ledGuardSwitch.setChecked(true);
        ledGuardSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (!updatingUi) {
                curLedGuard = checked;
                LedBeltClient.setLedBatteryGuardAsync(this, checked, ok -> {
                    updateDaemonBadge(ok);
                    refreshKeyStatus(false);
                });
            }
        });
        guardRow.addView(ledGuardSwitch);
        ledCard.addView(guardRow);
        root.addView(ledCard);

        addSpacer(root, 8);

        // Card 4: Hardware Side Button Mapper
        LinearLayout keyCard = makeCard();
        keyCard.addView(makeTitle("实体侧键映射"));
        keyHwInfo = makeSub("支持整机全部 APK + 语音/拍照/扫码动作");
        keyCard.addView(keyHwInfo);

        addSpacer(keyCard, 5);
        keyLiveReadout = new TextView(this);
        keyLiveReadout.setText("实时检测: 按一下侧键读出键值");
        keyLiveReadout.setTextColor(0xFF90CAF9);
        keyLiveReadout.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        keyLiveReadout.setPadding(dp(8), dp(5), dp(8), dp(5));
        keyLiveReadout.setBackground(pillBg(0xFF141C2B));
        keyCard.addView(keyLiveReadout);

        addSpacer(keyCard, 6);
        valShort = addKeyRow(keyCard, "单击", () -> openGesturePicker("SHORT"));
        addSpacer(keyCard, 5);
        valDouble = addKeyRow(keyCard, "双击", () -> openGesturePicker("DOUBLE"));
        addSpacer(keyCard, 5);
        valLong = addKeyRow(keyCard, "长按", () -> openGesturePicker("LONG"));

        addSpacer(keyCard, 6);
        LinearLayout wakeRow = new LinearLayout(this);
        wakeRow.setOrientation(LinearLayout.HORIZONTAL);
        wakeRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView wakeLbl = makeSub("息屏唤醒触发（手电/灯带/媒体支持息屏盲按）");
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

        addSpacer(keyCard, 6);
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
            tlp.setMargins(i == 0 ? 0 : dp(2), 0, i == 2 ? 0 : dp(2), 0);
            testRow.addView(tBtn, tlp);
        }
        keyCard.addView(testRow);
        root.addView(keyCard);

        addSpacer(root, 6);
        TextView footTip = makeSub("提示：双击保持「无动作」时单击零延迟立即触发；设置双击后连击判定窗口为 300ms。");
        footTip.setPadding(dp(4), 0, dp(4), 0);
        root.addView(footTip);

        setContentView(scroll);
        scroll.requestApplyInsets();
    }

    private boolean handleQsTilePreferences(Intent intent) {
        if (intent == null
                || !"android.service.quicksettings.action.QS_TILE_PREFERENCES".equals(intent.getAction())) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            ComponentName cn = intent.getParcelableExtra(
                Intent.EXTRA_COMPONENT_NAME, ComponentName.class);
            if (cn != null && EdnovasTileService.class.getName().equals(cn.getClassName())) {
                try {
                    Intent launch = getPackageManager().getLaunchIntentForPackage("com.ednovas.clash");
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(launch);
                    } else {
                        Toast.makeText(this, "未找到 Ednovas 应用", Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception e) {
                    Toast.makeText(this, "打开 Ednovas 失败", Toast.LENGTH_SHORT).show();
                }
                finish();
                return true;
            }
        }
        return false;
    }

    @Override
    protected void onResume() {
        super.onResume();
        TorchManager.addListener(this, this);
        LedBeltClient.addListener(this);
        syncUiFromState();
        refreshKeyStatus(true);
        refreshNfcStatus();
        refreshUsbStatus();
        renderNfcCardsList();
        if ("nfc".equals(getIntent().getStringExtra("focus")) && rootScroll != null && nfcCard != null) {
            handler.postDelayed(() -> rootScroll.smoothScrollTo(0, nfcCard.getTop()), 150);
        }
        handler.removeCallbacks(keyPollRunnable);
        handler.postDelayed(keyPollRunnable, 1000);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (handleQsTilePreferences(intent)) {
            return;
        }
        if (intent != null && "nfc".equals(intent.getStringExtra("focus"))
                && rootScroll != null && nfcCard != null) {
            handler.post(() -> rootScroll.smoothScrollTo(0, nfcCard.getTop()));
        }
    }

    @Override
    protected void onPause() {
        stopForegroundNfcReader();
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
        lblBright.setText("亮度: " + br + "%");
        curHapticMs = Prefs.getCapHapticMs(this);
        curLedGuard = Prefs.isLedBatteryGuard(this);
        ledGuardSwitch.setChecked(curLedGuard);
        curNfcRfGuard = Prefs.isNfcRfGuard(this);
        nfcRfGuardSwitch.setChecked(curNfcRfGuard);
        updateModeButtons();
        updateHapticButtons();
        updateLedThrottleLabel();
        updatingUi = false;
    }

    private void refreshNfcStatus() {
        LedBeltClient.getNfcStatusAsync(this, st -> {
            if (!st.daemonOk) {
                nfcStatusSub.setText(nfcAdapter == null ? "未检测到 NFC 硬件" : "服务未连，等待硬件守护进程");
                return;
            }
            curNfcState = st.state;
            curNfcRfGuard = st.rfGuard;
            curNfcEmuActive = st.emulateActive;
            curNfcActiveUid = st.activeUid;

            updatingUi = true;
            nfcSwitch.setChecked(st.state == 3 || st.state == 2);
            nfcRfGuardSwitch.setChecked(st.rfGuard);
            updatingUi = false;

            if (st.state == 3) {
                if (st.emulateActive && !st.activeUid.isEmpty()) {
                    NfcCardStore.CardProfile cp = NfcCardStore.findByUid(this, st.activeUid);
                    String name = (cp != null) ? cp.name : "自定义卡";
                    nfcStatusSub.setText("NFC 已开启 · THN31 模拟中: " + name + " (" + st.activeUid + ")");
                    nfcStatusSub.setTextColor(0xFFB9F6CA);
                } else if (st.pausedReader) {
                    nfcStatusSub.setText("NFC 已开启 · 息屏读卡轮询休眠中");
                    nfcStatusSub.setTextColor(0xFFFFE082);
                } else {
                    nfcStatusSub.setText("NFC 已开启 · 13.56MHz 门禁 / 贴一贴就绪");
                    nfcStatusSub.setTextColor(0xFF9AA5B8);
                }
            } else if (st.state == 2 || st.state == 4) {
                nfcStatusSub.setText("NFC 状态切换中...");
                nfcStatusSub.setTextColor(0xFFFFE082);
            } else {
                nfcStatusSub.setText("NFC 已关闭（点击开关开启）");
                nfcStatusSub.setTextColor(0xFF9AA5B8);
            }

            String payText = describePayPackage(st.preferredPayPkg);
            boolean hasAlipay = isPackageInstalled("com.eg.android.AlipayGphone");
            boolean hasUnionPay = isPackageInstalled("com.unionpay");
            StringBuilder pb = new StringBuilder();
            pb.append("默认 HCE 支付: ").append(payText);
            if (hasAlipay) pb.append(" · 支付宝碰一下已就绪");
            if (hasUnionPay) pb.append(" · 云闪付已安装");
            nfcPaySub.setText(pb.toString());
            renderNfcCardsList();
        });
    }

    private void refreshUsbStatus() {
        LedBeltClient.getUsbStatusAsync(st -> {
            updateUsbModeButtons(st.daemonOk, st.isMtp);
        });
    }

    private void applyUsbMode(boolean mtp) {
        updateUsbModeButtons(true, mtp);
        usbStatusSub.setText("切换中: " + (mtp ? "文件传输 (MTP)..." : "仅充电..."));
        usbStatusSub.setTextColor(0xFFFFE082);
        LedBeltClient.setUsbModeAsync(this, mtp, ok -> {
            if (!ok) {
                Toast.makeText(this, "USB 模式切换失败（请检查硬件守护进程）", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, mtp ? "已切换为文件传输 (MTP)" : "已切换为仅充电", Toast.LENGTH_SHORT).show();
            }
            refreshUsbStatus();
        });
    }

    private void updateUsbModeButtons(boolean daemonOk, boolean isMtp) {
        curUsbMtp = isMtp;
        if (!daemonOk) {
            usbStatusSub.setText("服务未连，等待硬件守护进程");
            usbStatusSub.setTextColor(0xFFFFCCBC);
        } else if (isMtp) {
            usbStatusSub.setText("当前: 文件传输 (MTP)");
            usbStatusSub.setTextColor(0xFFB9F6CA);
        } else {
            usbStatusSub.setText("当前: 仅充电 (无数据传输)");
            usbStatusSub.setTextColor(0xFF9AA5B8);
        }
        btnUsbCharging.setBackground(pillBg(!isMtp ? 0xFF1565C0 : 0xFF283040));
        btnUsbCharging.setTextColor(!isMtp ? Color.WHITE : 0xFF9AA5B8);
        btnUsbMtp.setBackground(pillBg(isMtp ? 0xFF1B5E20 : 0xFF283040));
        btnUsbMtp.setTextColor(isMtp ? Color.WHITE : 0xFF9AA5B8);
    }

    private void runBgFreeze() {
        btnBgFreeze.setEnabled(false);
        btnBgFreeze.setText("正在冻结后台...");
        btnBgFreeze.setBackground(pillBg(0xFF37474F));
        LedBeltClient.freezeBackgroundAsync(res -> {
            btnBgFreeze.setEnabled(true);
            btnBgFreeze.setText("一键冻结后台驻留 (释放内存/省电)");
            btnBgFreeze.setBackground(pillBg(0xFF1565C0));
            if (!res.daemonOk) {
                updateDaemonBadge(false);
                bgFreezeSub.setText("服务未响应，请稍后重试");
                bgFreezeSub.setTextColor(0xFFFFCCBC);
                Toast.makeText(this, "后台服务未响应", Toast.LENGTH_SHORT).show();
                return;
            }
            updateDaemonBadge(true);
            String msg = String.format(Locale.US,
                "已释放 %d MB 内存 · 冻结 %d 个高耗电后台 · 当前可用 %d MB",
                res.reclaimedMb, res.stoppedCount, res.availMb);
            bgFreezeSub.setText(msg);
            bgFreezeSub.setTextColor(0xFFB9F6CA);
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        });
    }

    private String describePayPackage(String pkg) {
        if (pkg == null || pkg.isEmpty() || "none".equals(pkg)) return "未设置(仅保留 HCE 门禁)";
        if ("com.eg.android.AlipayGphone".equals(pkg)) return "支付宝";
        if ("com.unionpay".equals(pkg)) return "云闪付";
        String lbl = lookupAppLabel(pkg);
        return lbl != null ? lbl : pkg;
    }

    private boolean isPackageInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void renderNfcCardsList() {
        nfcCardsBox.removeAllViews();
        List<NfcCardStore.CardProfile> cards = NfcCardStore.loadAll(this);
        if (cards.isEmpty()) {
            TextView empty = makeSub("暂无保存的门禁卡/标签，点击「读卡建档」贴在手机背面即可录入。");
            empty.setPadding(dp(4), dp(4), dp(4), dp(2));
            nfcCardsBox.addView(empty);
            return;
        }
        String activeId = Prefs.getActiveNfcCardId(this);
        for (int i = 0; i < cards.size(); i++) {
            final NfcCardStore.CardProfile cp = cards.get(i);
            final boolean isActive = (curNfcEmuActive && cp.uidHex.equalsIgnoreCase(curNfcActiveUid))
                || (!curNfcEmuActive && cp.id.equals(activeId) && !activeId.isEmpty());

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), dp(6), dp(8), dp(6));
            row.setBackground(pillBg(isActive ? 0xFF163322 : 0xFF242B3A));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(0, i == 0 ? 0 : dp(4), 0, 0);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView t1 = new TextView(this);
            t1.setText((isActive ? "[模拟中] " : "") + cp.name);
            t1.setTextColor(isActive ? 0xFFB9F6CA : Color.WHITE);
            t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            t1.setTypeface(null, Typeface.BOLD);
            t1.setSingleLine(true);
            t1.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(t1);

            TextView t2 = new TextView(this);
            t2.setText("UID " + cp.formattedUid() + " · ATQA " + cp.atqaHex + " · SAK " + cp.sakHex);
            t2.setTextColor(0xFF90CAF9);
            t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            t2.setSingleLine(true);
            t2.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(t2);

            row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView actBtn = makePillButton(isActive ? "停用" : "启用",
                isActive ? 0xFF455A64 : 0xFF1565C0, Color.WHITE);
            actBtn.setPadding(dp(8), dp(5), dp(8), dp(5));
            actBtn.setOnClickListener(v -> {
                if (isActive) {
                    stopNfcEmulation();
                } else {
                    activateNfcCard(cp);
                }
            });
            row.addView(actBtn);

            row.setOnClickListener(v -> openNfcCardOptionsDialog(cp));
            nfcCardsBox.addView(row, rlp);
        }
    }

    private void activateNfcCard(NfcCardStore.CardProfile cp) {
        Prefs.setActiveNfcCardId(this, cp.id);
        if (curNfcState != 3) {
            LedBeltClient.setNfcEnabledAsync(this, true, ok -> {
                if (ok) {
                    handler.postDelayed(() -> doEmulateCard(cp), 450);
                } else {
                    Toast.makeText(this, "请先开启系统 NFC", Toast.LENGTH_SHORT).show();
                }
            });
        } else {
            doEmulateCard(cp);
        }
    }

    private void doEmulateCard(NfcCardStore.CardProfile cp) {
        LedBeltClient.setNfcEmulateAsync(this, true, cp.uidHex, cp.atqaHex, cp.sakHex, ok -> {
            refreshNfcStatus();
            if (ok) {
                Toast.makeText(this,
                    "已激活「" + cp.name + "」UID 硬件模拟 + ISO-DEP HCE", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this,
                    "硬件 UID 模拟未响应（仅启用 ISO-DEP HCE；加密 M1 卡请写入 CUID 空白卡）",
                    Toast.LENGTH_LONG).show();
            }
        });
    }

    private void stopNfcEmulation() {
        Prefs.setActiveNfcCardId(this, "");
        LedBeltClient.setNfcEmulateAsync(this, false, "", "0400", "08", ok -> {
            refreshNfcStatus();
            Toast.makeText(this, "已停止门禁卡模拟", Toast.LENGTH_SHORT).show();
        });
    }

    private void openSystemNfcPaymentSettings() {
        Intent[] intents = {
            new Intent("android.settings.NFC_PAYMENT_SETTINGS"),
            new Intent(Settings.ACTION_NFC_SETTINGS),
            new Intent(Settings.ACTION_WIRELESS_SETTINGS)
        };
        for (Intent i : intents) {
            try {
                startActivity(i);
                return;
            } catch (Exception ignored) {}
        }
        Toast.makeText(this, "无法打开系统 NFC 设置", Toast.LENGTH_SHORT).show();
    }

    private void stopForegroundNfcReader() {
        if (nfcReaderDialogActive && nfcAdapter != null) {
            try {
                nfcAdapter.disableReaderMode(this);
            } catch (Exception ignored) {}
        }
        nfcReaderDialogActive = false;
    }

    private void startForegroundNfcReader(NfcAdapter.ReaderCallback cb) {
        if (nfcAdapter == null) return;
        stopForegroundNfcReader();
        int flags = NfcAdapter.FLAG_READER_NFC_A
            | NfcAdapter.FLAG_READER_NFC_B
            | NfcAdapter.FLAG_READER_NFC_F
            | NfcAdapter.FLAG_READER_NFC_V
            | NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS;
        Bundle extras = new Bundle();
        extras.putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 250);
        try {
            nfcAdapter.enableReaderMode(this, cb, flags, extras);
            nfcReaderDialogActive = true;
        } catch (Exception e) {
            Toast.makeText(this, "启动读卡模式失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void openNfcScanDialog() {
        if (nfcAdapter == null) {
            Toast.makeText(this, "本机未检测到 NFC 硬件", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!nfcAdapter.isEnabled()) {
            Toast.makeText(this, "请先打开上方 NFC 开关", Toast.LENGTH_SHORT).show();
            return;
        }
        TextView msg = makeSub("请将 13.56MHz 门禁卡或 NFC 标签贴在手机背面摄像头下方...\n\n"
            + "仅在当前窗口打开时接管读卡，关闭后不拦截支付宝「碰一下」。");
        msg.setTextColor(Color.WHITE);
        msg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        msg.setPadding(dp(16), dp(12), dp(16), dp(8));

        AlertDialog dlg = new AlertDialog.Builder(this)
            .setTitle("读卡建档 (13.56MHz)")
            .setView(msg)
            .setNegativeButton("取消", (d, w) -> stopForegroundNfcReader())
            .create();
        dlg.setOnDismissListener(d -> stopForegroundNfcReader());

        startForegroundNfcReader((Tag tag) -> {
            NfcCardStore.CardProfile scanned = NfcCardStore.readTag(tag);
            handler.post(() -> {
                stopForegroundNfcReader();
                if (dlg.isShowing()) dlg.dismiss();
                if (scanned == null) {
                    Toast.makeText(this, "未读出有效 UID", Toast.LENGTH_SHORT).show();
                    return;
                }
                openSaveScannedCardDialog(scanned);
            });
        });
        dlg.show();
    }

    private void openSaveScannedCardDialog(final NfcCardStore.CardProfile cp) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(8), dp(14), dp(4));

        StringBuilder info = new StringBuilder();
        info.append("UID: ").append(cp.formattedUid()).append("\n");
        info.append("ATQA: ").append(cp.atqaHex).append(" · SAK: ").append(cp.sakHex).append("\n");
        info.append("协议: ").append(cp.techSummary);
        if (!cp.sector0Hex.isEmpty()) {
            info.append("\n扇区0/页0(明文): ").append(cp.sector0Hex);
        } else if (cp.techSummary.contains("MifareClassic")) {
            info.append("\n说明: 扇区 0 非默认密钥加密；本机支持 THN31 卡号 UID 模拟或写入 CUID 空白卡，Android 标准 HCE 仅支持 ISO-DEP APDU。");
        }
        if (!cp.ndefText.isEmpty()) {
            info.append("\nNDEF 内容: ").append(cp.ndefText);
        }
        TextView detail = makeSub(info.toString());
        detail.setTextColor(0xFFB3E5FC);
        box.addView(detail);
        addSpacer(box, 8);

        EditText nameEt = new EditText(this);
        nameEt.setText(cp.name);
        nameEt.setHint("输入卡片名称（如 小区门禁）");
        nameEt.setSingleLine(true);
        box.addView(nameEt);

        new AlertDialog.Builder(this)
            .setTitle("已读取卡片信息")
            .setView(box)
            .setPositiveButton("保存卡片", (d, w) -> {
                String n = nameEt.getText() == null ? "" : nameEt.getText().toString().trim();
                if (!n.isEmpty()) cp.name = n;
                List<NfcCardStore.CardProfile> list = NfcCardStore.loadAll(this);
                list.add(0, cp);
                NfcCardStore.saveAll(this, list);
                renderNfcCardsList();
                Toast.makeText(this, "已保存「" + cp.name + "」", Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("放弃", null)
            .show();
    }

    private void openNfcCardOptionsDialog(final NfcCardStore.CardProfile cp) {
        String[] items = {
            "设为当前模拟门禁卡 (THN31 UID + HCE)",
            "写入空白 CUID/FUID 门禁卡 (Block 0)...",
            "重命名卡片...",
            "删除卡片"
        };
        new AlertDialog.Builder(this)
            .setTitle(cp.name + " (" + cp.uidHex + ")")
            .setItems(items, (d, which) -> {
                if (which == 0) {
                    activateNfcCard(cp);
                } else if (which == 1) {
                    openWriteCuidCardDialog(cp);
                } else if (which == 2) {
                    EditText et = new EditText(this);
                    et.setText(cp.name);
                    et.setSingleLine(true);
                    LinearLayout bx = new LinearLayout(this);
                    bx.setPadding(dp(16), dp(8), dp(16), dp(4));
                    bx.addView(et, new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    new AlertDialog.Builder(this)
                        .setTitle("重命名门禁卡")
                        .setView(bx)
                        .setPositiveButton("保存", (dd, ww) -> {
                            String nn = et.getText() == null ? "" : et.getText().toString().trim();
                            if (!nn.isEmpty()) {
                                List<NfcCardStore.CardProfile> all = NfcCardStore.loadAll(this);
                                for (NfcCardStore.CardProfile item : all) {
                                    if (item.id.equals(cp.id)) item.name = nn;
                                }
                                NfcCardStore.saveAll(this, all);
                                renderNfcCardsList();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
                } else if (which == 3) {
                    List<NfcCardStore.CardProfile> all = NfcCardStore.loadAll(this);
                    all.removeIf(item -> item.id.equals(cp.id));
                    NfcCardStore.saveAll(this, all);
                    if (cp.id.equals(Prefs.getActiveNfcCardId(this))) {
                        stopNfcEmulation();
                    } else {
                        renderNfcCardsList();
                    }
                }
            })
            .setNegativeButton("关闭", null)
            .show();
    }

    private void openNfcWriteMenuDialog() {
        List<NfcCardStore.CardProfile> list = NfcCardStore.loadAll(this);
        String[] opts = new String[]{
            "写已保存门禁卡 UID 到空白 CUID/FUID 卡...",
            "写 NDEF 文本 / Deep Link 到空白 NFC 标签..."
        };
        new AlertDialog.Builder(this)
            .setTitle("写卡 / 写标签")
            .setItems(opts, (d, which) -> {
                if (which == 0) {
                    if (list.isEmpty()) {
                        Toast.makeText(this, "请先「读卡建档」再写入 CUID 卡", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String[] names = new String[list.size()];
                    for (int i = 0; i < list.size(); i++) {
                        names[i] = list.get(i).name + " (" + list.get(i).uidHex + ")";
                    }
                    new AlertDialog.Builder(this)
                        .setTitle("选择要写入的门禁卡档案")
                        .setItems(names, (dd, idx) -> openWriteCuidCardDialog(list.get(idx)))
                        .setNegativeButton("取消", null)
                        .show();
                } else {
                    openWriteNdefTagDialog();
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void openWriteCuidCardDialog(final NfcCardStore.CardProfile cp) {
        if (nfcAdapter == null || !nfcAdapter.isEnabled()) {
            Toast.makeText(this, "请先开启系统 NFC", Toast.LENGTH_SHORT).show();
            return;
        }
        TextView msg = makeSub("即将把「" + cp.name + "」UID (" + cp.uidHex + ") + BCC 校验写入空白 MIFARE CUID/FUID 卡 Block 0。\n\n请将空白 CUID 卡贴在手机背面...");
        msg.setTextColor(Color.WHITE);
        msg.setPadding(dp(16), dp(12), dp(16), dp(8));

        AlertDialog dlg = new AlertDialog.Builder(this)
            .setTitle("写入 CUID 空白卡")
            .setView(msg)
            .setNegativeButton("取消", (d, w) -> stopForegroundNfcReader())
            .create();
        dlg.setOnDismissListener(d -> stopForegroundNfcReader());

        startForegroundNfcReader((Tag tag) -> {
            final String res = NfcCardStore.writeUidToCuidCard(tag, cp);
            handler.post(() -> {
                stopForegroundNfcReader();
                if (dlg.isShowing()) dlg.dismiss();
                Toast.makeText(this, "OK".equals(res) ? "写入 CUID 成功！" : res, Toast.LENGTH_LONG).show();
            });
        });
        dlg.show();
    }

    private void openWriteNdefTagDialog() {
        if (nfcAdapter == null || !nfcAdapter.isEnabled()) {
            Toast.makeText(this, "请先开启系统 NFC", Toast.LENGTH_SHORT).show();
            return;
        }
        EditText input = new EditText(this);
        input.setHint("输入文本或链接（如 https://... 或 alipays://...）");
        input.setSingleLine(true);
        LinearLayout bx = new LinearLayout(this);
        bx.setPadding(dp(16), dp(10), dp(16), dp(4));
        bx.addView(input, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this)
            .setTitle("写入 NDEF 标签")
            .setView(bx)
            .setPositiveButton("贴卡写入", (d, w) -> {
                String txt = input.getText() == null ? "" : input.getText().toString().trim();
                if (txt.isEmpty()) return;
                TextView msg = makeSub("请将可写 NDEF 空白标签贴在手机背面...\n内容: " + txt);
                msg.setTextColor(Color.WHITE);
                msg.setPadding(dp(16), dp(12), dp(16), dp(8));
                AlertDialog wDlg = new AlertDialog.Builder(this)
                    .setTitle("等待贴卡写入 NDEF")
                    .setView(msg)
                    .setNegativeButton("取消", (dd, ww) -> stopForegroundNfcReader())
                    .create();
                wDlg.setOnDismissListener(dd -> stopForegroundNfcReader());
                startForegroundNfcReader((Tag tag) -> {
                    final String res = NfcCardStore.writeNdefToTag(tag, txt);
                    handler.post(() -> {
                        stopForegroundNfcReader();
                        if (wDlg.isShowing()) wDlg.dismiss();
                        Toast.makeText(this, "OK".equals(res) ? "NDEF 写入成功！" : res, Toast.LENGTH_LONG).show();
                    });
                });
                wDlg.show();
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private void updateHapticButtons() {
        int bestIdx = 2; // Crisp 24ms fallback highlight if custom value
        if (curHapticMs <= 0) bestIdx = 0;
        else if (curHapticMs <= 18) bestIdx = 1;
        else if (curHapticMs <= 29) bestIdx = 2;
        else bestIdx = 3;
        for (int i = 0; i < hapticBtns.length; i++) {
            boolean active = (i == bestIdx);
            hapticBtns[i].setBackground(pillBg(active ? 0xFF1565C0 : 0xFF242B3A));
            hapticBtns[i].setTextColor(active ? Color.WHITE : 0xFFB0BEC5);
            hapticBtns[i].setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    private void updateLedThrottleLabel() {
        if ("SAVER".equals(curLedThrottle)) {
            ledStatusSub.setText("省电保护生效中（已降为低功耗呼吸）");
            ledStatusSub.setTextColor(0xFFFFE082);
        } else if ("LOW_OFF".equals(curLedThrottle)) {
            ledStatusSub.setText("电量 ≤15% 已自动关闭灯带保护电池");
            ledStatusSub.setTextColor(0xFFFFAB91);
        } else {
            ledStatusSub.setText("单色白光双通道灯带");
            ledStatusSub.setTextColor(0xFF9AA5B8);
        }
    }

    private void updateModeButtons() {
        boolean isBreath = Prefs.getLedMode(this) == Prefs.MODE_BREATH;
        btnModeAlways.setBackground(pillBg(isBreath ? 0xFF263042 : 0xFF1565C0));
        btnModeAlways.setTextColor(isBreath ? 0xFFB0BEC5 : Color.WHITE);
        btnModeBreath.setBackground(pillBg(isBreath ? 0xFF1565C0 : 0xFF263042));
        btnModeBreath.setTextColor(isBreath ? Color.WHITE : 0xFFB0BEC5);
    }

    private void refreshKeyStatus(boolean syncConfig) {
        LedBeltClient.getKeyStatusAsync(this, st -> {
            updateDaemonBadge(st.daemonOk);
            if (!st.daemonOk) return;
            curLedThrottle = st.ledThrottleState;
            updateLedThrottleLabel();
            if (syncConfig) {
                updatingUi = true;
                curShort = st.shortAction;
                curDouble = st.doubleAction;
                curLong = st.longAction;
                curWake = st.wakeOnPress;
                curHapticMs = st.capHapticMs;
                curLedGuard = st.ledBatteryGuard;
                wakeSwitch.setChecked(curWake);
                ledGuardSwitch.setChecked(curLedGuard);
                ledSwitch.setChecked(Prefs.isLedOn(this));
                updateKeyLabels();
                updateHapticButtons();
                updatingUi = false;
            }
            if (st.watchedDevices != null && !"none".equals(st.watchedDevices)) {
                keyHwInfo.setText("已挂载: " + st.watchedDevices + " (键值 249/250)");
            }
            if (st.pressCount > 0 && st.lastScancode > 0) {
                String gText = "SHORT".equals(st.lastGesture) ? "单击"
                    : "DOUBLE".equals(st.lastGesture) ? "双击"
                    : "LONG".equals(st.lastGesture) ? "长按" : st.lastGesture;
                keyLiveReadout.setText(String.format(Locale.US,
                    "已读取: %s · code %d · %s (#%d)",
                    st.lastDevice, st.lastScancode, gText, st.pressCount));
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
            case "NFC_TOGGLE": return "开关 NFC";
            case "NFC_HUB": return "打开 NFC 门禁/卡包";
            case "USB_TOGGLE": return "切换 USB 模式 (仅充电 / MTP)";
            case "ALIPAY_SCAN": return "支付宝 · 扫一扫";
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
        opts.add(new ActionOption("开关 NFC (息屏可用)", "快速启停 NFC 门禁与贴一贴", "NFC_TOGGLE"));
        opts.add(new ActionOption("打开 NFC 门禁/卡包中心", "一键进入 Jelly Star 门禁模拟与读卡面板", "NFC_HUB"));
        opts.add(new ActionOption("切换 USB 模式 (仅充电 / 文件传输)", "一键在仅充电与 MTP 文件传输间切换", "USB_TOGGLE"));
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
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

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
        row.setPadding(dp(9), dp(7), dp(9), dp(7));
        row.setBackground(pillBg(0xFF242B3A));
        row.setOnClickListener(v -> onClick.run());

        TextView left = new TextView(this);
        left.setText(label);
        left.setTextColor(Color.WHITE);
        left.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        left.setTypeface(null, Typeface.BOLD);
        row.addView(left, new LinearLayout.LayoutParams(dp(38), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView val = new TextView(this);
        val.setText("...");
        val.setTextColor(0xFFB3E5FC);
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        val.setSingleLine(true);
        val.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(val, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView arrow = new TextView(this);
        arrow.setText("修改 ›");
        arrow.setTextColor(0xFF90A4AE);
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        arrow.setPadding(dp(4), 0, 0, 0);
        row.addView(arrow);

        parent.addView(row);
        return val;
    }

    private void updateDaemonBadge(boolean ok) {
        if (ok) {
            statusBadge.setText("服务正常");
            statusBadge.setTextColor(0xFFB9F6CA);
            statusBadge.setBackground(pillBg(0xFF1B5E20));
        } else {
            statusBadge.setText("服务未连");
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
        btn.setSingleLine(true);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        btn.setTextColor(textColor);
        btn.setBackground(pillBg(bgColor));
        btn.setPadding(dp(4), dp(7), dp(4), dp(7));
        return btn;
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(10), dp(10), dp(10), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1B202C);
        bg.setCornerRadius(dp(12));
        card.setBackground(bg);
        return card;
    }

    private GradientDrawable pillBg(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(8));
        return d;
    }

    private TextView makeTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    private TextView makeSub(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFF9AA5B8);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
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
