package com.jellystar.lights;

import android.graphics.drawable.Icon;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class UsbModeTileService extends TileService {
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override
    public void onStartListening() {
        super.onStartListening();
        refreshFromDaemon();
    }

    @Override
    public void onClick() {
        super.onClick();
        LedBeltClient.toggleUsbModeAsync(this, (ok, isMtp) -> {
            updateTile(ok, isMtp);
            main.postDelayed(this::refreshFromDaemon, 350);
        });
    }

    private void refreshFromDaemon() {
        LedBeltClient.getUsbStatusAsync(st -> updateTile(st.daemonOk, st.isMtp));
    }

    private void updateTile(boolean daemonOk, boolean isMtp) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_usb));
        tile.setLabel(getString(R.string.tile_usb));
        if (!daemonOk) {
            tile.setState(Tile.STATE_UNAVAILABLE);
            tile.setSubtitle("未连接");
        } else if (isMtp) {
            tile.setState(Tile.STATE_ACTIVE);
            tile.setSubtitle("文件传输 (MTP)");
        } else {
            tile.setState(Tile.STATE_INACTIVE);
            tile.setSubtitle("仅充电");
        }
        tile.updateTile();
    }
}
