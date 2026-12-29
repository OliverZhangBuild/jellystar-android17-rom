package com.jellystar.lights;

import android.graphics.drawable.Icon;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class TorchTileService extends TileService implements TorchManager.Listener {
    @Override
    public void onStartListening() {
        super.onStartListening();
        TorchManager.addListener(this, this);
        updateTile(TorchManager.isTorchOn(this), TorchManager.isTorchAvailable(this));
    }

    @Override
    public void onStopListening() {
        TorchManager.removeListener(this);
        super.onStopListening();
    }

    @Override
    public void onClick() {
        super.onClick();
        TorchManager.toggleAsync(this, null);
    }

    @Override
    public void onTorchStateChanged(boolean on, boolean available) {
        updateTile(on, available);
    }

    private void updateTile(boolean on, boolean available) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_torch));
        tile.setLabel(getString(R.string.tile_torch));
        if (!available) {
            tile.setState(Tile.STATE_UNAVAILABLE);
            tile.setSubtitle("被占用");
        } else if (on) {
            tile.setState(Tile.STATE_ACTIVE);
            tile.setSubtitle("开启");
        } else {
            tile.setState(Tile.STATE_INACTIVE);
            tile.setSubtitle("关闭");
        }
        tile.updateTile();
    }
}
