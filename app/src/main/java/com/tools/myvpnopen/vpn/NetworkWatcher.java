package com.tools.myvpnopen.vpn;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Handler;

import java.util.LinkedHashSet;
import java.util.Set;

/** Reports changes of the physical network below the VPN. */
final class NetworkWatcher extends ConnectivityManager.NetworkCallback {

    interface Listener {
        void onLost();

        void onChanged();
    }

    private final ConnectivityManager cm;
    private final Listener listener;
    private final Set<Network> networks = new LinkedHashSet<>();
    private Network active;
    private boolean lost;
    private ConnectivityManager.NetworkCallback registered;

    NetworkWatcher(Context context, Listener listener) {
        this.cm = context.getSystemService(ConnectivityManager.class);
        this.listener = listener;
    }

    /** All callbacks arrive on the handler's thread. */
    void start(Handler handler) {
        NetworkRequest request = new NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build();
        registered = this;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            cm.registerBestMatchingNetworkCallback(request, this, handler);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            cm.registerNetworkCallback(request, this, handler);
        } else {
            registered = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network n) {
                    handler.post(() -> NetworkWatcher.this.onAvailable(n));
                }

                @Override
                public void onLost(Network n) {
                    handler.post(() -> NetworkWatcher.this.onLost(n));
                }
            };
            cm.registerNetworkCallback(request, registered);
        }
    }

    void stop() {
        cm.unregisterNetworkCallback(registered);
    }

    @Override
    public void onAvailable(Network network) {
        boolean bestOnly = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
        if (bestOnly) networks.clear();
        networks.add(network);
        // Below Android 12 every network is reported, not just the best one:
        // mobile data coming up next to a working Wi-Fi is not a change.
        if (active == null) {
            active = network;
            // The first report only describes the network we started on.
            if (lost) listener.onChanged();
            lost = false;
        } else if (bestOnly && !network.equals(active)) {
            active = network;
            listener.onChanged();
        } else if (!bestOnly && !network.equals(active) && isWifi(network) && !isWifi(active)) {
            active = network;
            listener.onChanged();
        }
    }

    @Override
    public void onLost(Network network) {
        networks.remove(network);
        if (!network.equals(active)) return;
        if (networks.isEmpty()) {
            active = null;
            lost = true;
            listener.onLost();
        } else {
            active = networks.iterator().next();
            listener.onChanged();
        }
    }

    private boolean isWifi(Network n) {
        NetworkCapabilities c = cm.getNetworkCapabilities(n);
        return c != null && (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
    }
}
