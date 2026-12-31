package com.jellystar.lights;

import android.graphics.drawable.Icon;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

public class NfcTileService extends TileService {
    @Override
    public void onStartListening() {
        super.onStartListening();
        refreshFromDaemon();
    }

    @Override
    public void onClick() {
        super.onClick();
        LedBeltClient.toggleNfcAsync(this, ok -> refreshFromDaemon());
    }

    private void refreshFromDaemon() {
        LedBeltClient.getNfcStatusAsync(this, st -> {
            Tile tile = getQsTile();
            if (tile == null) return;
            tile.setIcon(Icon.createWithResource(this, R.drawable.ic_nfc));
            tile.setLabel(getString(R.string.tile_nfc));
            if (st.state == 3) {
                tile.setState(Tile.STATE_ACTIVE);
                if (st.emulateActive && !st.activeUid.isEmpty() && !"none".equals(st.activeUid)) {
                    NfcCardStore.CardProfile cp = NfcCardStore.findByUid(this, st.activeUid);
                    tile.setSubtitle(cp != null ? ("模拟: " + cp.name) : ("模拟: " + st.activeUid));
                } else {
                    tile.setSubtitle(st.rfGuard ? "开启 · 息屏省电" : "开启");
                }
            } else if (st.state == 2 || st.state == 4) {
                tile.setState(Tile.STATE_UNAVAILABLE);
                tile.setSubtitle("切换中...");
            } else {
                tile.setState(Tile.STATE_INACTIVE);
                tile.setSubtitle("已关闭");
            }
            tile.updateTile();
        });
    }
}
