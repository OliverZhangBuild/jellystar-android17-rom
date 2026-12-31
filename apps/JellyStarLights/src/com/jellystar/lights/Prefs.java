package com.jellystar.lights;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    private static final String NAME = "jellystar_lights";
    public static final int MODE_ALWAYS_ON = 0;
    public static final int MODE_BREATH = 1;

    public static final int HAPTIC_OFF = 0;
    public static final int HAPTIC_LIGHT = 15;
    public static final int HAPTIC_CRISP = 24;
    public static final int HAPTIC_STRONG = 36;

    private static SharedPreferences sp(Context ctx) {
        Context app = ctx.getApplicationContext();
        Context dps = app.createDeviceProtectedStorageContext();
        return dps.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static boolean isLedOn(Context ctx) {
        return sp(ctx).getBoolean("led_on", false);
    }

    public static void setLedOn(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("led_on", on).apply();
    }

    // 2 hardware channels on Jelly Star (lampbelt_leds_chs=2): "11" = both, "01" = ch1, "10" = ch2
    public static String getMask(Context ctx) {
        String m = sp(ctx).getString("mask2", null);
        if (m != null && m.matches("[01]{2}")) return m;
        // Migrate old 4-bit pref if present
        String old = sp(ctx).getString("mask", "1111");
        if (old != null && old.length() == 4 && old.matches("[01]{4}")) {
            String migrated = old.substring(2);
            if ("00".equals(migrated)) migrated = "11";
            setMask(ctx, migrated);
            return migrated;
        }
        return "11";
    }

    public static void setMask(Context ctx, String mask) {
        if (mask != null && mask.matches("[01]{2}")) {
            sp(ctx).edit().putString("mask2", mask).apply();
        }
    }

    public static int getLedMode(Context ctx) {
        int m = sp(ctx).getInt("led_mode", MODE_ALWAYS_ON);
        return (m == MODE_BREATH) ? MODE_BREATH : MODE_ALWAYS_ON;
    }

    public static void setLedMode(Context ctx, int mode) {
        sp(ctx).edit().putInt("led_mode", mode == MODE_BREATH ? MODE_BREATH : MODE_ALWAYS_ON).apply();
    }

    public static int getBrightness(Context ctx) {
        return clamp(sp(ctx).getInt("brightness", 60), 1, 100);
    }

    public static void setBrightness(Context ctx, int b) {
        sp(ctx).edit().putInt("brightness", clamp(b, 1, 100)).apply();
    }

    public static boolean isTorchOn(Context ctx) {
        return sp(ctx).getBoolean("torch_on", false);
    }

    public static void setTorchOn(Context ctx, boolean on) {
        sp(ctx).edit().putBoolean("torch_on", on).apply();
    }

    public static int getCapHapticMs(Context ctx) {
        int ms = sp(ctx).getInt("cap_haptic_ms", HAPTIC_CRISP);
        return clamp(ms, 0, 80);
    }

    public static void setCapHapticMs(Context ctx, int ms) {
        sp(ctx).edit().putInt("cap_haptic_ms", clamp(ms, 0, 80)).apply();
    }

    public static boolean isLedBatteryGuard(Context ctx) {
        return sp(ctx).getBoolean("led_battery_guard", true);
    }

    public static void setLedBatteryGuard(Context ctx, boolean enabled) {
        sp(ctx).edit().putBoolean("led_battery_guard", enabled).apply();
    }

    public static boolean isNfcRfGuard(Context ctx) {
        return sp(ctx).getBoolean("nfc_rf_guard", true);
    }

    public static void setNfcRfGuard(Context ctx, boolean enabled) {
        sp(ctx).edit().putBoolean("nfc_rf_guard", enabled).apply();
    }

    public static String getNfcCardsJson(Context ctx) {
        return sp(ctx).getString("nfc_cards_json", "[]");
    }

    public static void setNfcCardsJson(Context ctx, String json) {
        sp(ctx).edit().putString("nfc_cards_json", json == null ? "[]" : json).apply();
    }

    public static String getActiveNfcCardId(Context ctx) {
        return sp(ctx).getString("nfc_active_card_id", "");
    }

    public static void setActiveNfcCardId(Context ctx, String id) {
        sp(ctx).edit().putString("nfc_active_card_id", id == null ? "" : id).apply();
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
