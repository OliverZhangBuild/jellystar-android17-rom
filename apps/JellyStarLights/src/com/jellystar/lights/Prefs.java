package com.jellystar.lights;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    private static final String NAME = "jellystar_lights";
    public static final int MODE_ALWAYS_ON = 0;
    public static final int MODE_BREATH = 1;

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

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
