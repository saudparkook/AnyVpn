package com.tools.myvpnopen.v2ray;

import android.content.Context;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;

import com.tools.myvpnopen.vpn.VpnEngine;
import com.tools.myvpnopen.vpn.VpnState;

import java.io.IOException;

import libv2ray.CoreCallbackHandler;
import libv2ray.CoreController;
import libv2ray.Libv2ray;

/** Runs the Xray core, which reads the tunnel by itself. */
public final class V2rayEngine implements VpnEngine {

    private static final String TUN_ADDRESS = "172.19.0.1";
    private static final int PROBES = 3;
    private static final int RETRY_MS = 5000;

    private final Context context;
    private final String config;
    private final String pin;
    private final String path;

    private volatile long received;
    private volatile long sent;

    // Guarded by "this".
    private CoreController core;
    private boolean stopRequested;
    private boolean noNetwork;
    private boolean restart;

    /**
     * @param config a share link or a whole configuration in JSON
     * @param pin    fingerprint of a certificate the user confirmed, or empty
     * @param path   HTTP path for a link that came without one, or empty
     */
    public V2rayEngine(Context context, String config, String pin, String path) {
        this.context = context;
        this.config = config;
        this.pin = pin;
        this.path = path;
    }

    @Override
    public Result run(Host host) {
        ParcelFileDescriptor tun = null;
        try {
            V2rayCore.init(context);
            host.onLog(Libv2ray.checkVersionX());
            V2rayLink link = V2rayLink.parse(config).withPath(path);
            if (link.pathMissing) {
                host.onLog(path.isEmpty() ? "the link has no HTTP path" : "HTTP path taken from the server list");
            }
            host.onLog(link.type + " " + link.address());
            if (link.insecure && pin.isEmpty()) {
                host.onPhase(VpnState.Phase.CONNECTING, "WAIT");
                String fingerprint = V2rayCore.certificate(link);
                if (isStopped()) return new Result(null, null);
                host.onLog("certificate: SHA-256 " + fingerprint);
                return Result.untrusted(fingerprint);
            }
            String json = V2rayConfig.build(link, pin);

            host.onPhase(VpnState.Phase.CONNECTING, "ASSIGN_IP");
            // The core's own connections stay outside: SplitTunnel never lets
            // this app into its tunnel. IPv6 is not mentioned, so it is blocked.
            VpnService.Builder b = host.newTunnel();
            b.setSession(link.name).setMtu(V2rayConfig.MTU)
                    .addAddress(TUN_ADDRESS, 30).addRoute("0.0.0.0", 0)
                    .addDnsServer("1.1.1.1").addDnsServer("8.8.8.8");
            tun = b.establish();
            if (tun == null) return new Result("VPN permission was revoked", null);

            boolean first = true;
            while (awaitNetwork(host)) {
                host.onPhase(VpnState.Phase.CONNECTING, first ? "WAIT" : "RECONNECTING");
                if (!start(json, tun.getFd())) break;
                // The core starts whether or not the server answers, so ask through it.
                String problem = probe(host);
                if (problem != null && first && !isInterrupted()) {
                    // A server that answered and hung up; not one that was never reached.
                    boolean hungUp = problem.contains("EOF") || problem.contains("closed") || problem.contains("reset");
                    return link.pathMissing && hungUp ? Result.pathNeeded(problem) : new Result(problem, null);
                }
                if (problem == null) {
                    first = false;
                    watch();
                } else {
                    pause();
                }
                stopCore();
            }
            return new Result(null, null);
        } catch (Exception e) {
            if (isStopped()) return new Result(null, null);
            host.onLog(String.valueOf(e.getMessage()));
            return new Result(e.getMessage() == null ? e.toString() : e.getMessage(), null);
        } finally {
            stopCore();
            close(tun);
        }
    }

    private static void close(ParcelFileDescriptor tun) {
        try {
            if (tun != null) tun.close();
        } catch (IOException ignored) {
            // It is gone either way.
        }
    }

    /** False when it is time to stop. */
    private synchronized boolean awaitNetwork(Host host) throws InterruptedException {
        if (noNetwork) host.onPhase(VpnState.Phase.WAITING_NETWORK, "");
        while (noNetwork && !stopRequested) wait();
        restart = false;
        return !stopRequested;
    }

    private boolean start(String json, int fd) throws Exception {
        CoreController c = Libv2ray.newCoreController(new Callback());
        synchronized (this) {
            if (stopRequested) return false;
            core = c;
        }
        c.startLoop(json, fd);
        // stop() may have come before there was anything to stop.
        return !isStopped();
    }

    /** Null when the server answered, otherwise what went wrong. */
    private String probe(Host host) {
        String problem = "";
        for (int i = 0; i < PROBES && !isInterrupted(); i++) {
            CoreController c;
            synchronized (this) {
                c = core;
            }
            if (c == null) break;
            try {
                long ms = c.measureDelay(V2rayCore.PROBE_URL);
                host.onLog("server answered in " + ms + " ms");
                host.onPhase(VpnState.Phase.CONNECTED, ms + " ms");
                return null;
            } catch (Exception e) {
                problem = String.valueOf(e.getMessage());
                host.onLog("no answer: " + problem);
            }
        }
        return problem;
    }

    /** Before the next attempt; the tunnel stays up, so nothing leaks meanwhile. */
    private synchronized void pause() throws InterruptedException {
        if (!stopRequested && !noNetwork && !restart) wait(RETRY_MS);
    }

    /** Counts traffic until the core has to stop. */
    private void watch() throws InterruptedException {
        while (true) {
            CoreController c;
            synchronized (this) {
                if (stopRequested || noNetwork || restart) return;
                wait(1000);
                c = core;
            }
            if (c == null || !c.getIsRunning()) return;
            count(c.queryAllOutboundTrafficStats());
        }
    }

    /** "tag,uplink,123;tag,downlink,456;" since the last call. */
    private void count(String stats) {
        for (String entry : stats.split(";")) {
            String[] f = entry.split(",");
            if (f.length != 3) continue;
            if (f[1].equals("uplink")) sent += Long.parseLong(f[2]);
            else received += Long.parseLong(f[2]);
        }
    }

    private void stopCore() {
        CoreController c;
        synchronized (this) {
            c = core;
            core = null;
        }
        if (c != null) stop(c);
    }

    /** Returns when the core has let go of the tunnel; harmless when it already has. */
    private static void stop(CoreController c) {
        try {
            c.stopLoop();
        } catch (Exception ignored) {
            // It does not run then.
        }
    }

    private synchronized boolean isStopped() {
        return stopRequested;
    }

    private synchronized boolean isInterrupted() {
        return stopRequested || noNetwork || restart;
    }

    /**
     * Ends a running probe too; off the main thread, as it can take a moment.
     * Stops only the core of this moment, never one that run() starts afterwards.
     */
    private synchronized void interrupt() {
        CoreController c = core;
        if (c != null) new Thread(() -> stop(c), "xray-stop").start();
    }

    @Override
    public void stop() {
        synchronized (this) {
            stopRequested = true;
            notifyAll();
        }
        interrupt();
    }

    @Override
    public void onNetworkLost() {
        synchronized (this) {
            noNetwork = true;
            notifyAll();
        }
        interrupt();
    }

    @Override
    public void onNetworkChanged() {
        synchronized (this) {
            noNetwork = false;
            restart = true;
            notifyAll();
        }
        interrupt();
    }

    @Override
    public long[] traffic() {
        return new long[]{received, sent};
    }

    private static final class Callback implements CoreCallbackHandler {
        @Override
        public long startup() {
            return 0;
        }

        @Override
        public long shutdown() {
            return 0;
        }

        @Override
        public long onEmitStatus(long code, String message) {
            return 0;
        }
    }
}
