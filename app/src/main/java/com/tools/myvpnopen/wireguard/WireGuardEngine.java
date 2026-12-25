package com.tools.myvpnopen.wireguard;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.net.VpnService;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.os.SystemClock;
import android.system.OsConstants;

import com.tools.myvpnopen.vpn.VpnEngine;
import com.tools.myvpnopen.vpn.VpnState;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.BooleanSupplier;

/** Runs the official WireGuard core in {@link WgCoreService}; it reads the tunnel by itself. */
public final class WireGuardEngine implements VpnEngine {

    /** The core repeats an unanswered handshake every 5 seconds. */
    private static final int HANDSHAKE_MS = 20_000;
    /** Keys are renewed every 2 minutes and expire after 3. */
    private static final int SILENCE_MS = 200_000;
    private static final int RETRY_MS = 5000;
    private static final int SERVICE_MS = 10_000;

    private static final String NO_CORE = "the WireGuard core did not start";

    private final Context context;
    private final WgConfig config;
    private final String name;
    private final String noAnswer;

    // Of the cores that have ended, and of the running one.
    private long oldReceived;
    private long oldSent;
    private volatile long received;
    private volatile long sent;
    private String handshake = "0";

    // Guarded by "this".
    private boolean stopRequested;
    private boolean noNetwork;
    private boolean restart;
    /** Null until the process of the core is there, and again when it has died. */
    private IWgCore service;

    /** @param noAnswer what to tell the user when the server stays silent */
    public WireGuardEngine(Context context, WgConfig config, String name, String noAnswer) {
        this.context = context;
        this.config = config;
        this.name = name;
        this.noAnswer = noAnswer;
    }

    @Override
    public Result run(Host host) {
        ParcelFileDescriptor tun = null;
        context.bindService(new Intent(context, WgCoreService.class), connection,
                Context.BIND_AUTO_CREATE | Context.BIND_IMPORTANT);
        try {
            IWgCore wg = awaitService();
            if (wg != null) host.onLog("wireguard-go " + wg.version());
            host.onLog("WireGuard " + config.address());
            boolean first = true;
            while (awaitNetwork(host)) {
                host.onPhase(VpnState.Phase.CONNECTING, first ? "RESOLVE" : "RECONNECTING");
                Map<WgConfig.Peer, InetAddress> servers;
                try {
                    servers = resolve();
                } catch (UnknownHostException e) {
                    host.onLog("cannot find " + e.getMessage());
                    if (first && !isInterrupted()) return new Result("cannot find " + e.getMessage(), null);
                    pause(RETRY_MS);
                    continue;
                }
                // Null: interrupted.
                if (servers == null) continue;
                if (tun == null) {
                    host.onPhase(VpnState.Phase.CONNECTING, "ASSIGN_IP");
                    tun = establish(host);
                    if (tun == null) return new Result("VPN permission was revoked", null);
                }
                if (first) host.onPhase(VpnState.Phase.CONNECTING, "WAIT");
                wg = awaitService();
                if (wg == null) {
                    if (first && !isInterrupted()) return new Result(NO_CORE, null);
                    continue;
                }
                IWgCore current = wg;
                int core;
                try {
                    core = start(current, tun, servers);
                } catch (RemoteException e) {
                    host.onLog("the core has died");
                    pause(RETRY_MS);
                    continue;
                }
                try {
                    boolean answered = sleep(HANDSHAKE_MS, () -> readState(current, core));
                    if (answered) {
                        first = false;
                        host.onLog("handshake done");
                        host.onPhase(VpnState.Phase.CONNECTED, "");
                        watch(current, core);
                        if (!isInterrupted()) host.onLog("connection lost");
                    } else if (!isInterrupted()) {
                        host.onLog("no answer to the handshake");
                        if (first) return new Result(noAnswer, null);
                    }
                } finally {
                    turnOff(current, core);
                    oldReceived = received;
                    oldSent = sent;
                }
            }
            return new Result(null, null);
        } catch (Exception e) {
            if (isStopped()) return new Result(null, null);
            host.onLog(String.valueOf(e.getMessage()));
            return new Result(e.getMessage() == null ? e.toString() : e.getMessage(), null);
        } finally {
            try {
                if (tun != null) tun.close();
            } catch (IOException ignored) {
                // It is gone either way.
            }
            context.unbindService(connection);
        }
    }

    private ParcelFileDescriptor establish(Host host) throws Exception {
        VpnService.Builder b = host.newTunnel();
        b.setSession(name).setMtu(config.mtu).setBlocking(true);
        for (WgConfig.Subnet s : config.addresses) b.addAddress(s.address, s.prefix);
        for (WgConfig.Peer p : config.peers) {
            for (WgConfig.Subnet s : p.allowed) b.addRoute(s.network(), s.prefix);
        }
        for (InetAddress a : config.dns) b.addDnsServer(a);
        for (String domain : config.searchDomains) b.addSearchDomain(domain);
        if (config.isFullTunnel()) {
            // Names would be looked up outside of the tunnel otherwise.
            if (config.dns.isEmpty()) b.addDnsServer("1.1.1.1").addDnsServer("8.8.8.8");
        } else {
            // A tunnel for a few networks must not block the family it does not use.
            b.allowFamily(OsConstants.AF_INET);
            b.allowFamily(OsConstants.AF_INET6);
        }
        return b.establish();
    }

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            setService(IWgCore.Stub.asInterface(binder));
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            // Android starts the process again and reports it above.
            setService(null);
        }
    };

    private synchronized void setService(IWgCore s) {
        service = s;
        notifyAll();
    }

    private synchronized boolean hasService() {
        return service != null && service.asBinder().isBinderAlive();
    }

    /** Null when interrupted, or when Android takes too long to start the process. */
    private IWgCore awaitService() throws InterruptedException {
        if (!sleep(SERVICE_MS, this::hasService)) return null;
        synchronized (this) {
            return service;
        }
    }

    private int start(IWgCore wg, ParcelFileDescriptor tun, Map<WgConfig.Peer, InetAddress> servers)
            throws IOException, RemoteException {
        handshake = "0";
        // The core gets a copy; ours keeps the tunnel up while it restarts, so nothing leaks.
        int core = wg.turnOn(tun, config.settings(servers));
        if (core < 0) throw new IOException(NO_CORE);
        return core;
    }

    private static void turnOff(IWgCore wg, int core) {
        try {
            wg.turnOff(core);
        } catch (RemoteException ignored) {
            // Its process is gone, and the core with it.
        }
    }

    /** Null when interrupted. */
    private Map<WgConfig.Peer, InetAddress> resolve() throws UnknownHostException, InterruptedException {
        // A lookup cannot be cancelled, only left behind.
        FutureTask<Map<WgConfig.Peer, InetAddress>> task = new FutureTask<>(() -> {
            Map<WgConfig.Peer, InetAddress> found = new HashMap<>();
            for (WgConfig.Peer p : config.peers) {
                if (p.host.isEmpty()) continue;
                InetAddress[] all;
                try {
                    all = InetAddress.getAllByName(p.host);
                } catch (UnknownHostException e) {
                    throw new UnknownHostException(p.host);
                }
                InetAddress best = all[0];
                for (InetAddress a : all) {
                    if (a instanceof Inet4Address) {
                        best = a;
                        break;
                    }
                }
                found.put(p, best);
            }
            return found;
        });
        new Thread(task, "wg-resolve").start();
        if (!sleep(Integer.MAX_VALUE, task::isDone)) return null;
        try {
            return task.get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof UnknownHostException) throw (UnknownHostException) e.getCause();
            throw new IllegalStateException(e.getCause());
        }
    }

    /** Updates the counters; true when there has been another handshake since the last call. */
    private boolean readState(IWgCore wg, int core) {
        String state;
        try {
            state = wg.state(core);
        } catch (RemoteException e) {
            return false;
        }
        if (state == null) return false;
        long in = oldReceived;
        long out = oldSent;
        StringBuilder times = new StringBuilder();
        for (String line : state.split("\n")) {
            if (line.startsWith("rx_bytes=")) in += Long.parseLong(line.substring(9));
            else if (line.startsWith("tx_bytes=")) out += Long.parseLong(line.substring(9));
            else if (line.startsWith("last_handshake_time_") && !line.endsWith("=0")) times.append(line);
        }
        received = in;
        sent = out;
        if (times.length() == 0 || times.toString().equals(handshake)) return false;
        handshake = times.toString();
        return true;
    }

    /** Returns when the server has fallen silent, the core has died, or it has to stop. */
    private void watch(IWgCore wg, int core) throws InterruptedException {
        // Time in deep sleep does not count: the core sleeps then, too.
        long last = SystemClock.uptimeMillis();
        while (!isInterrupted() && wg.asBinder().isBinderAlive()
                && SystemClock.uptimeMillis() - last < SILENCE_MS) {
            pause(1000);
            if (readState(wg, core)) last = SystemClock.uptimeMillis();
        }
    }

    /** False when it is time to stop. */
    private synchronized boolean awaitNetwork(Host host) throws InterruptedException {
        if (noNetwork) host.onPhase(VpnState.Phase.WAITING_NETWORK, "");
        while (noNetwork && !stopRequested) wait();
        restart = false;
        return !stopRequested;
    }

    /** True as soon as the condition holds; false after the time, or when interrupted. */
    private synchronized boolean sleep(int ms, BooleanSupplier until) throws InterruptedException {
        long end = SystemClock.uptimeMillis() + ms;
        while (!isInterrupted()) {
            if (until.getAsBoolean()) return true;
            long left = end - SystemClock.uptimeMillis();
            if (left <= 0) return false;
            wait(Math.min(left, 100));
        }
        return false;
    }

    /** Unlike {@link #sleep}, does not wake up in between: this runs for as long as the VPN is on. */
    private synchronized void pause(int ms) throws InterruptedException {
        if (!isInterrupted()) wait(ms);
    }

    private synchronized boolean isStopped() {
        return stopRequested;
    }

    private synchronized boolean isInterrupted() {
        return stopRequested || noNetwork || restart;
    }

    @Override
    public synchronized void stop() {
        stopRequested = true;
        notifyAll();
    }

    @Override
    public synchronized void onNetworkLost() {
        noNetwork = true;
        notifyAll();
    }

    @Override
    public synchronized void onNetworkChanged() {
        noNetwork = false;
        restart = true;
        notifyAll();
    }

    @Override
    public long[] traffic() {
        return new long[]{received, sent};
    }
}
