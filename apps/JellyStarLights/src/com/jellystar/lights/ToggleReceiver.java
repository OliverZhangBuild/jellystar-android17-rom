package com.jellystar.lights;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.widget.Toast;

public class ToggleReceiver extends BroadcastReceiver {
    public static final String ACTION_TOGGLE_LEDBELT = "com.jellystar.lights.ACTION_TOGGLE_LEDBELT";
    public static final String ACTION_LEDBELT_ON = "com.jellystar.lights.ACTION_LEDBELT_ON";
    public static final String ACTION_LEDBELT_OFF = "com.jellystar.lights.ACTION_LEDBELT_OFF";
    public static final String ACTION_TOGGLE_TORCH = "com.jellystar.lights.ACTION_TOGGLE_TORCH";
    public static final String ACTION_TORCH_ON = "com.jellystar.lights.ACTION_TORCH_ON";
    public static final String ACTION_TORCH_OFF = "com.jellystar.lights.ACTION_TORCH_OFF";
    public static final String ACTION_CYCLE_RINGER = "com.jellystar.lights.ACTION_CYCLE_RINGER";
    public static final String ACTION_TOGGLE_NFC = "com.jellystar.lights.ACTION_TOGGLE_NFC";
    public static final String ACTION_TOGGLE_USB = "com.jellystar.lights.ACTION_TOGGLE_USB";
    public static final String ACTION_TOGGLE_EDNOVAS = "com.jellystar.lights.ACTION_TOGGLE_EDNOVAS";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        final PendingResult pr = goAsync();
        switch (action) {
            case ACTION_TOGGLE_LEDBELT:
                LedBeltClient.toggleAsync(context, ok -> pr.finish());
                break;
            case ACTION_LEDBELT_ON:
                LedBeltClient.applySavedAsync(context, true, ok -> pr.finish());
                break;
            case ACTION_LEDBELT_OFF:
                LedBeltClient.applySavedAsync(context, false, ok -> pr.finish());
                break;
            case ACTION_TOGGLE_TORCH:
                TorchManager.toggleAsync(context, pr::finish);
                break;
            case ACTION_TOGGLE_NFC:
                LedBeltClient.toggleNfcAsync(context, ok -> pr.finish());
                break;
            case ACTION_TOGGLE_USB:
                LedBeltClient.toggleUsbModeAsync(context, (ok, isMtp) -> {
                    if (ok) {
                        Toast.makeText(context,
                            isMtp ? "USB 模式：文件传输 (MTP)" : "USB 模式：仅充电",
                            Toast.LENGTH_SHORT).show();
                    }
                    pr.finish();
                });
                break;
            case ACTION_TOGGLE_EDNOVAS:
                boolean stop = intent.getBooleanExtra("disconnect", false);
                LedBeltClient.toggleEdnovasAsync(context, stop, ok -> pr.finish());
                break;
            case ACTION_TORCH_ON:
                TorchManager.setTorchAsync(context, true, pr::finish);
                break;
            case ACTION_TORCH_OFF:
                TorchManager.setTorchAsync(context, false, pr::finish);
                break;
            case ACTION_CYCLE_RINGER:
                try {
                    AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
                    if (am != null) {
                        int cur = am.getRingerMode();
                        int next = (cur == AudioManager.RINGER_MODE_NORMAL)
                            ? AudioManager.RINGER_MODE_VIBRATE
                            : AudioManager.RINGER_MODE_NORMAL;
                        am.setRingerMode(next);
                        Toast.makeText(context,
                            next == AudioManager.RINGER_MODE_VIBRATE ? "已切换为振动模式" : "已切换为响铃模式",
                            Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception ignored) {}
                pr.finish();
                break;
            default:
                pr.finish();
                break;
        }
    }
}
