package com.tools.myvpnopen.sstp;

import android.net.VpnService;
import android.os.ParcelFileDescriptor;

import com.tools.myvpnopen.vpn.Credentials;
import com.tools.myvpnopen.vpn.VpnEngine;
import com.tools.myvpnopen.vpn.VpnState;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLSocket;

/** An SSTP session: keeps the tunnel up and reconnects when the link drops. */
public final class SstpEngine implements VpnEngine {

    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int TLS_TIMEOUT_MS = 20_000;
    private static final int MAX_MTU = 1400;
    private static final int MAX_BACKOFF_SECONDS = 30;
    /** Used like the OpenVPN core does when a full tunnel comes without DNS. */
    private static final byte[][] FALLBACK_DNS = {{8, 8, 8, 8}, {8, 8, 4, 4}};

    private final SstpAddress server;
    private final String pinned;
    private final Credentials credentials;

    // Socket work is not allowed on the main thread, where most calls come from.
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(2,
            r -> new Thread(r, "sstp-timer"));

    private Host host;
    private TunDevice tun;
    private String tunSettings;
    private boolean everConnected;
    private int backoff;

    private volatile long received;
    private volatile long sent;

    // Guarded by "this".
    private boolean stopRequested;
    private boolean noNetwork;
    private boolean restart;
    private Socket raw;
    private SSLSocket tls;
    private SstpSession session;

    /** @param pinned fingerprint of a certificate the user confirmed, or empty */
    public SstpEngine(SstpAddress server, String pinned, Credentials credentials) {
        this.server = server;
        this.pinned = pinned;
        this.credentials = credentials;
    }

    @Override
    public Result run(Host host) {
        this.host = host;
        timer.scheduleWithFixedDelay(this::tick, 1, 1, TimeUnit.SECONDS);
        try {
            while (awaitTurn()) {
                try {
                    connectOnce();
                } catch (ServerTrust.UntrustedException e) {
                    if (isStopped()) break;
                    // Probably the login page of a public Wi-Fi: keep blocking, try again.
                    if (everConnected) continue;
                    host.onLog("certificate: " + e.getMessage() + ", SHA-256 " + e.fingerprint);
                    return Result.untrusted(e.fingerprint);
                } catch (SstpException e) {
                    if (isStopped()) break;
                    host.onLog(String.valueOf(e.getMessage()));
                    // A server that worked before may just be restarting.
                    if (everConnected && !String.valueOf(e.getMessage()).startsWith("AUTH_FAILED")) continue;
                    return new Result(e.getMessage(), null);
                } catch (IOException | GeneralSecurityException e) {
                    if (isStopped()) break;
                    host.onLog("connection lost: " + e);
                    // A first attempt that fails deserves an answer, not a retry loop.
                    if (!everConnected && !isInterrupted()) return new Result(describe(e), null);
                } finally {
                    closeSockets();
                }
            }
            return new Result(null, null);
        } finally {
            timer.shutdown();
            if (tun != null) tun.close();
        }
    }

    private static String describe(Exception e) {
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    /** Waits for the network and between attempts. False when it is time to stop. */
    private synchronized boolean awaitTurn() {
        try {
            if (noNetwork) host.onPhase(VpnState.Phase.WAITING_NETWORK, "");
            while (noNetwork && !stopRequested) wait();
            if (!restart && backoff > 0) {
                host.onPhase(VpnState.Phase.CONNECTING, "RECONNECTING");
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(backoff);
                for (long left; !stopRequested && !restart && (left = until - System.nanoTime()) > 0; ) {
                    TimeUnit.NANOSECONDS.timedWait(this, left);
                }
            }
        } catch (InterruptedException e) {
            return false;
        }
        restart = false;
        backoff = Math.min(MAX_BACKOFF_SECONDS, Math.max(1, backoff * 2));
        return !stopRequested;
    }

    private void connectOnce() throws IOException, GeneralSecurityException {
        host.onPhase(VpnState.Phase.CONNECTING, "RESOLVE");
        InetAddress[] addresses = InetAddress.getAllByName(server.host);
        host.onPhase(VpnState.Phase.CONNECTING, "CONNECTING");
        Socket socket = connect(addresses);
        socket.setTcpNoDelay(true);
        socket.setSoTimeout(TLS_TIMEOUT_MS);

        ServerTrust trust = new ServerTrust(pinned);
        SSLSocket secure = trust.handshake(socket, server.host, server.port);
        synchronized (this) {
            tls = secure;
        }
        host.onLog("TLS: " + secure.getSession().getProtocol() + " " + secure.getSession().getCipherSuite());
        // From here on tick() watches over the connection.
        secure.setSoTimeout(0);
        socket.setSoTimeout(0);

        host.onPhase(VpnState.Phase.CONNECTING, "WAIT");
        SstpSession s = new SstpSession(secure.getInputStream(), secure.getOutputStream(), server.toString(),
                trust.server().getEncoded(), credentials.user, credentials.password, new SessionListener());
        synchronized (this) {
            if (stopRequested) return;
            session = s;
        }
        s.run();
    }

    private Socket connect(InetAddress[] addresses) throws IOException {
        IOException last = new IOException("no address for " + server.host);
        for (InetAddress a : addresses) {
            Socket s = new Socket();
            synchronized (this) {
                if (stopRequested || noNetwork) throw new IOException("interrupted");
                raw = s;
            }
            try {
                // Only a bound socket has a descriptor that can be protected.
                s.bind(null);
                if (!host.protectSocket(s)) throw new SstpException("the socket could not be kept out of the tunnel");
                s.connect(new InetSocketAddress(a, server.port), CONNECT_TIMEOUT_MS);
                host.onLog("connected to " + a.getHostAddress() + ":" + server.port);
                return s;
            } catch (SstpException e) {
                throw e;
            } catch (IOException e) {
                host.onLog(a.getHostAddress() + ": " + e.getMessage());
                close(s);
                last = e;
            }
        }
        throw last;
    }

    private final class SessionListener implements SstpSession.Listener {
        @Override
        public void onNetworkUp(InetAddress address, List<InetAddress> dns, int mru) throws IOException {
            openTun(address, dns, Math.min(MAX_MTU, mru));
            everConnected = true;
            synchronized (SstpEngine.this) {
                backoff = 0;
            }
            host.onPhase(VpnState.Phase.CONNECTED, address.getHostAddress());
        }

        @Override
        public void onIpPacket(byte[] buffer, int offset, int length) throws IOException {
            received += length;
            tun.write(buffer, offset, length);
        }

        @Override
        public void log(String line) {
            host.onLog(line);
        }
    }

    private void openTun(InetAddress address, List<InetAddress> dns, int mtu) throws IOException {
        List<InetAddress> resolvers = new ArrayList<>(dns);
        if (resolvers.isEmpty()) {
            for (byte[] a : FALLBACK_DNS) resolvers.add(InetAddress.getByAddress(a));
        }
        String settings = address + " " + resolvers + " " + mtu;
        if (tun != null && settings.equals(tunSettings)) return;

        ParcelFileDescriptor fd;
        try {
            // Per-app rules are already in the builder. IPv6 is not mentioned,
            // which makes Android block it instead of letting it bypass the VPN.
            VpnService.Builder b = host.newTunnel();
            b.setSession(server.toString()).setMtu(mtu).addAddress(address, 32).addRoute("0.0.0.0", 0);
            for (InetAddress d : resolvers) b.addDnsServer(d);
            fd = b.establish();
        } catch (Exception e) {
            throw new SstpException(describe(e));
        }
        if (fd == null) throw new SstpException("VPN permission was revoked");
        // The new interface replaces the old one without a gap.
        TunDevice old = tun;
        tun = new TunDevice(fd, this::sendPacket);
        tunSettings = settings;
        if (old != null) old.close();
        host.onLog("tunnel: " + settings);
    }

    private void sendPacket(byte[] packet, int length) {
        SstpSession s;
        synchronized (this) {
            s = session;
        }
        if (s == null) return;
        try {
            s.sendIpPacket(packet, length);
            sent += length;
        } catch (IOException e) {
            // The receiving side notices as well and reconnects.
            closeSockets();
        }
    }

    private void tick() {
        SstpSession s;
        synchronized (this) {
            s = session;
        }
        if (s == null) return;
        try {
            s.tick();
        } catch (IOException e) {
            host.onLog(String.valueOf(e.getMessage()));
            closeSockets();
        }
    }

    private synchronized boolean isStopped() {
        return stopRequested;
    }

    private synchronized boolean isInterrupted() {
        return stopRequested || noNetwork || restart;
    }

    private void closeSockets() {
        Socket r;
        SSLSocket t;
        synchronized (this) {
            r = raw;
            t = tls;
            raw = null;
            tls = null;
            session = null;
        }
        // The raw socket first: closing TLS may want to send something.
        close(r);
        close(t);
    }

    private static void close(Closeable c) {
        try {
            if (c != null) c.close();
        } catch (IOException ignored) {
            // It is gone either way.
        }
    }

    @Override
    public void stop() {
        SstpSession s;
        synchronized (this) {
            if (stopRequested) return;
            stopRequested = true;
            s = session;
            notifyAll();
        }
        if (timer.isShutdown()) return;
        timer.execute(() -> {
            try {
                if (s != null) s.disconnect();
            } catch (IOException ignored) {
                // Then the server finds out by itself.
            }
            closeSockets();
        });
        // Saying goodbye must not hang on a dead connection.
        timer.schedule(this::closeSockets, 1, TimeUnit.SECONDS);
    }

    @Override
    public void onNetworkLost() {
        synchronized (this) {
            noNetwork = true;
        }
        if (!timer.isShutdown()) timer.execute(this::closeSockets);
    }

    @Override
    public void onNetworkChanged() {
        synchronized (this) {
            noNetwork = false;
            restart = true;
            notifyAll();
        }
        if (!timer.isShutdown()) timer.execute(this::closeSockets);
    }

    @Override
    public long[] traffic() {
        return new long[]{received, sent};
    }
}
