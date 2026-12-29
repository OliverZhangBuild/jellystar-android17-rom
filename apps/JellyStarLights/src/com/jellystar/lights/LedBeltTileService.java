package com.jellystar.lights;

import android.graphics.drawable.Icon;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class LedBeltTileService extends TileService implements LedBeltClient.Listener {
    @Override
    public void onStartListening() {
        super.onStartListening();
        LedBeltClient.addListener(this);
        updateTile(Prefs.isLedOn(this));
    }

    @Override
    public void onStopListening() {
        LedBeltClient.removeListener(this);
        super.onStopListening();
    }

    @Override
    public void onClick() {
        super.onClick();
        LedBeltClient.toggleAsync(this, null);
    }

    @Override
    public void onLedStateChanged(boolean on, boolean daemonOk) {
        updateTile(on);
    }

    private void updateTile(boolean on) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_ledbelt));
        tile.setLabel(getString(R.string.tile_ledbelt));
        if (on) {
            tile.setState(Tile.STATE_ACTIVE);
            String mode = Prefs.getLedMode(this) == Prefs.MODE_BREATH ? "呼吸" : "常亮";
            tile.setSubtitle(mode + " · " + Prefs.getBrightness(this) + "%");
        } else {
            tile.setState(Tile.STATE_INACTIVE);
            tile.setSubtitle("关闭");
        }
        tile.updateTile();
    }
}
