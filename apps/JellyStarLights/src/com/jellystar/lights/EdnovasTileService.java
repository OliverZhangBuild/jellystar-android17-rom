package com.jellystar.lights;

import android.graphics.drawable.Icon;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import java.util.HashSet;
import java.util.Set;

/**
 * Upgrade-proof Quick Settings proxy tile for stock com.ednovas.clash.
 * Ground-truth VPN tunnel state drives both state and icon:
 *  - Connected (TRANSPORT_VPN active): ACTIVE + Ednovas exact arrow paper-plane.
 *  - Disconnected (cold-boot stopped OR app open & disconnected): INACTIVE + pause bars (||).
 */
public class EdnovasTileService extends TileService {
    private static final Object VPN_LOCK = new Object();
    private static final Set<Long> ACTIVE_VPN_HANDLES = new HashSet<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ConnectivityManager cm;
    private ConnectivityManager.NetworkCallback vpnCallback;
    private final Runnable refreshTask = this::refreshTileNow;
    private volatile boolean listening = false;
    private volatile boolean callbackRegistered = false;

    @Override
    public void onStartListening() {
        super.onStartListening();
        listening = true;
        registerVpnCallback();
        refreshTileNow();
    }

    @Override
    public void onStopListening() {
        listening = false;
        handler.removeCallbacks(refreshTask);
        unregisterVpnCallback();
        super.onStopListening();
    }

    @Override
    public void onClick() {
        super.onClick();
        final boolean connected = isVpnConnected();
        if (isLocked() && !connected) {
            unlockAndRun(() -> performToggle(false));
        } else {
            performToggle(connected);
        }
    }

    private void performToggle(boolean currentlyConnected) {
        final boolean disconnect = currentlyConnected;
        LedBeltClient.toggleEdnovasAsync(this, disconnect, ok -> {
            if (!ok) {
                refreshTileNow();
                return;
            }
            refreshTileNow();
            handler.removeCallbacks(refreshTask);
            handler.postDelayed(refreshTask, 450L);
            handler.postDelayed(refreshTask, 1200L);
            handler.postDelayed(refreshTask, 2200L);
        });
    }

    private boolean isVpnConnected() {
        synchronized (VPN_LOCK) {
            if (!ACTIVE_VPN_HANDLES.isEmpty()) {
                return true;
            }
        }
        try {
            ConnectivityManager c = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (c != null) {
                Network active = c.getActiveNetwork();
                if (active != null) {
                    NetworkCapabilities nc = c.getNetworkCapabilities(active);
                    if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                        return true;
                    }
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    private void registerVpnCallback() {
        if (callbackRegistered) return;
        try {
            cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return;
            NetworkRequest req = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build();
            vpnCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    synchronized (VPN_LOCK) {
                        ACTIVE_VPN_HANDLES.add(network.getNetworkHandle());
                    }
                    handler.post(refreshTask);
                }

                @Override
                public void onLost(Network network) {
                    synchronized (VPN_LOCK) {
                        ACTIVE_VPN_HANDLES.remove(network.getNetworkHandle());
                    }
                    handler.post(refreshTask);
                }

                @Override
                public void onUnavailable() {
                    synchronized (VPN_LOCK) {
                        ACTIVE_VPN_HANDLES.clear();
                    }
                    handler.post(refreshTask);
                }
            };
            cm.registerNetworkCallback(req, vpnCallback);
            callbackRegistered = true;
        } catch (Exception ignored) {
            callbackRegistered = false;
        }
    }

    private void unregisterVpnCallback() {
        synchronized (VPN_LOCK) {
            ACTIVE_VPN_HANDLES.clear();
        }
        if (!callbackRegistered || cm == null || vpnCallback == null) return;
        try {
            cm.unregisterNetworkCallback(vpnCallback);
        } catch (Exception ignored) {}
        callbackRegistered = false;
        vpnCallback = null;
    }

    private void refreshTileNow() {
        if (!listening) return;
        Tile t = getQsTile();
        if (t == null) return;
        boolean connected = isVpnConnected();
        t.setLabel(getString(R.string.tile_ednovas));
        if (connected) {
            t.setState(Tile.STATE_ACTIVE);
            t.setIcon(Icon.createWithResource(this, R.drawable.ic_ednovas_plane));
            t.setSubtitle("已连接");
        } else {
            t.setState(Tile.STATE_INACTIVE);
            t.setIcon(Icon.createWithResource(this, R.drawable.ic_ednovas_pause));
            t.setSubtitle("已暂停");
        }
        t.updateTile();
    }
}
