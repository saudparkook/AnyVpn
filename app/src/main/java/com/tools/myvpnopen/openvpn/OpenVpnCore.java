package com.tools.myvpnopen.openvpn;

import java.nio.charset.StandardCharsets;

/**
 * Thin wrapper around the native OpenVPN 3 client. Method names and signatures
 * of the callbacks are looked up by ovpn_jni.cpp.
 */
final class OpenVpnCore {

    static {
        System.loadLibrary("ovpn");
    }

    /** Callbacks arrive on the thread that runs {@link #connect}. */
    interface Callbacks {
        void onEvent(String name, String info, boolean error, boolean fatal);

        void onLog(String text);

        boolean protect(int socket);

        boolean tunNew();

        boolean tunAddAddress(String address, int prefix, boolean ipv6);

        boolean tunAddRoute(String address, int prefix, boolean ipv6);

        boolean tunExcludeRoute(String address, int prefix, boolean ipv6);

        boolean tunAddDns(String address);

        boolean tunAddSearchDomain(String domain);

        boolean tunSetMtu(int mtu);

        boolean tunSetSession(String name);

        boolean tunAllowFamily(int family, boolean allow);

        boolean tunSetHttpProxy(String host, int port);

        int tunEstablish();
    }

    static final class Status {
        final boolean error;
        final String status;
        final String message;

        Status(String[] f) {
            error = f[0].equals("1");
            status = f[1];
            message = f[2];
        }
    }

    private final Callbacks cb;
    private long handle;

    OpenVpnCore(Callbacks cb) {
        this.cb = cb;
        handle = nCreate();
        if (handle == 0) throw new IllegalStateException("OpenVPN core could not start");
    }

    // ---- calls into the core ----

    /** Blocks until the session is over. */
    Status connect(String config, boolean legacy, String user, String password,
                   String keyPassword, String response, String cookie) {
        long h;
        synchronized (this) {
            h = handle;
        }
        return new Status(strings(nConnect(h, bytes(ProfileInliner.withoutClientCert(config)), legacy, bytes(user), bytes(password),
                bytes(keyPassword), bytes(response), bytes(cookie))));
    }

    // The lock keeps the native object alive while another thread uses it.

    synchronized void close() {
        if (handle != 0) nDestroy(handle);
        handle = 0;
    }

    synchronized void stop() {
        if (handle != 0) nStop(handle);
    }

    synchronized void pause(String reason) {
        if (handle != 0) nPause(handle, bytes(reason));
    }

    synchronized void resume() {
        if (handle != 0) nResume(handle);
    }

    synchronized void reconnect(int seconds) {
        if (handle != 0) nReconnect(handle, seconds);
    }

    synchronized long[] traffic() {
        return handle != 0 ? nStats(handle) : new long[2];
    }

    /** {vpnIp4, vpnIp6, serverHost, serverIp, port, protocol} */
    synchronized String[] connectionInfo() {
        return strings(nInfo(handle));
    }

    static String[] eval(String config, boolean legacy) {
        return strings(nEval(bytes(ProfileInliner.withoutClientCert(config)), legacy));
    }

    /** {challenge, echo, responseRequired}, or null. */
    static String[] parseChallenge(String cookie) {
        byte[][] r = nChallenge(bytes(cookie));
        return r == null ? null : strings(r);
    }

    static String selfTest() {
        return string(nSelfTest());
    }

    private native long nCreate();

    private native void nDestroy(long h);

    private static native byte[][] nEval(byte[] config, boolean legacy);

    private native byte[][] nConnect(long h, byte[] config, boolean legacy, byte[] user, byte[] pass,
                                     byte[] keyPass, byte[] response, byte[] cookie);

    private native void nStop(long h);

    private native void nPause(long h, byte[] reason);

    private native void nResume(long h);

    private native void nReconnect(long h, int seconds);

    private native long[] nStats(long h);

    private native byte[][] nInfo(long h);

    private static native byte[][] nChallenge(byte[] cookie);

    private static native byte[] nSelfTest();

    // ---- called by native code ----

    @SuppressWarnings("unused")
    private void onEvent(byte[] name, byte[] info, boolean error, boolean fatal) {
        cb.onEvent(string(name), string(info), error, fatal);
    }

    @SuppressWarnings("unused")
    private void onLog(byte[] text) {
        cb.onLog(string(text));
    }

    @SuppressWarnings("unused")
    private boolean protect(int socket) {
        return cb.protect(socket);
    }

    @SuppressWarnings("unused")
    private boolean tunNew() {
        return cb.tunNew();
    }

    @SuppressWarnings("unused")
    private boolean tunSetRemote(byte[] address, boolean ipv6) {
        return true;
    }

    @SuppressWarnings("unused")
    private boolean tunAddAddress(byte[] address, int prefix, boolean ipv6) {
        return cb.tunAddAddress(string(address), prefix, ipv6);
    }

    /** Not used while the core emulates routes, but valid for full tunnels. */
    @SuppressWarnings("unused")
    private boolean tunRerouteGateway(boolean ipv4, boolean ipv6) {
        return (!ipv4 || cb.tunAddRoute("0.0.0.0", 0, false))
                && (!ipv6 || cb.tunAddRoute("::", 0, true));
    }

    @SuppressWarnings("unused")
    private boolean tunAddRoute(byte[] address, int prefix, boolean ipv6) {
        return cb.tunAddRoute(string(address), prefix, ipv6);
    }

    @SuppressWarnings("unused")
    private boolean tunExcludeRoute(byte[] address, int prefix, boolean ipv6) {
        return cb.tunExcludeRoute(string(address), prefix, ipv6);
    }

    @SuppressWarnings("unused")
    private boolean tunAddDns(byte[] address) {
        return cb.tunAddDns(string(address));
    }

    @SuppressWarnings("unused")
    private boolean tunAddSearchDomain(byte[] domain) {
        return cb.tunAddSearchDomain(string(domain));
    }

    @SuppressWarnings("unused")
    private boolean tunSetMtu(int mtu) {
        return cb.tunSetMtu(mtu);
    }

    @SuppressWarnings("unused")
    private boolean tunSetSession(byte[] name) {
        return cb.tunSetSession(string(name));
    }

    @SuppressWarnings("unused")
    private boolean tunAllowFamily(int family, boolean allow) {
        return cb.tunAllowFamily(family, allow);
    }

    @SuppressWarnings("unused")
    private boolean tunSetHttpProxy(byte[] host, int port) {
        return cb.tunSetHttpProxy(string(host), port);
    }

    @SuppressWarnings("unused")
    private int tunEstablish() {
        return cb.tunEstablish();
    }

    /** The core owns and closes the descriptor, so there is nothing to do. */
    @SuppressWarnings("unused")
    private void tunTeardown(boolean disconnect) {
    }

    @SuppressWarnings("unused")
    private byte[][] localNetworks(boolean ipv6) {
        return new byte[0][];
    }

    private static byte[] bytes(String s) {
        return (s == null ? "" : s).getBytes(StandardCharsets.UTF_8);
    }

    private static String string(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }

    private static String[] strings(byte[][] b) {
        String[] out = new String[b.length];
        for (int i = 0; i < b.length; i++) out[i] = string(b[i]);
        return out;
    }
}
