package com.tools.myvpnopen.wireguard;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;

import com.wireguard.android.backend.GoBackend;

import java.util.HashSet;
import java.util.Set;

/**
 * Runs the WireGuard core in a process of its own (see the manifest).
 *
 * Both it and the Xray core are written in Go, and two Go runtimes in one process
 * crash it: they share signal handlers and a thread-local slot. So nothing but this
 * class may touch {@link GoBackend}.
 *
 * The core's sockets need no protection here: SplitTunnel never lets this app, which
 * includes all of its processes, into its own tunnel.
 */
public final class WgCoreService extends Service {

    private final Set<Integer> running = new HashSet<>();

    private final IWgCore.Stub core = new IWgCore.Stub() {
        @Override
        public String version() {
            return GoBackend.wgVersion();
        }

        @Override
        public int turnOn(ParcelFileDescriptor tun, String settings) {
            synchronized (running) {
                int handle = GoBackend.wgTurnOn("wg", tun.detachFd(), settings);
                if (handle >= 0) running.add(handle);
                return handle;
            }
        }

        @Override
        public void turnOff(int handle) {
            synchronized (running) {
                if (running.remove(handle)) GoBackend.wgTurnOff(handle);
            }
        }

        @Override
        public String state(int handle) {
            String all;
            synchronized (running) {
                all = running.contains(handle) ? GoBackend.wgGetConfig(handle) : null;
            }
            if (all == null) return null;
            // The rest includes the private key.
            StringBuilder b = new StringBuilder();
            for (String line : all.split("\n")) {
                if (line.startsWith("rx_bytes=") || line.startsWith("tx_bytes=")
                        || line.startsWith("last_handshake_time_")) b.append(line).append('\n');
            }
            return b.toString();
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return core;
    }

    /** Also when the other process is gone. */
    @Override
    public void onDestroy() {
        synchronized (running) {
            for (int handle : running) GoBackend.wgTurnOff(handle);
            running.clear();
        }
        super.onDestroy();
    }
}
