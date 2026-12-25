package com.tools.myvpnopen.openvpn;

import android.net.IpPrefix;
import android.net.ProxyInfo;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.system.OsConstants;

import com.tools.myvpnopen.vpn.Credentials;
import com.tools.myvpnopen.vpn.VpnEngine;
import com.tools.myvpnopen.vpn.VpnState;

import java.net.InetAddress;

/** An OpenVPN session on top of the official OpenVPN 3 core. */
public final class OpenVpnEngine implements VpnEngine, OpenVpnCore.Callbacks {

    private final String config;
    private final boolean legacy;
    private final Credentials credentials;
    private final OpenVpnCore core;

    private volatile boolean stopRequested;
    private volatile boolean paused;
    private Host host;
    private String fatalError;
    private String challengeCookie;

    private VpnService.Builder tun;
    private final TunFamilies families = new TunFamilies();

    public OpenVpnEngine(String config, boolean legacy, Credentials credentials) {
        this.config = config;
        this.legacy = legacy;
        this.credentials = credentials;
        this.core = new OpenVpnCore(this);
    }

    @Override
    public Result run(Host host) {
        this.host = host;
        try {
            if (stopRequested) return new Result(null, null);
            OpenVpnCore.Status s = core.connect(config, legacy, credentials.user, credentials.password,
                    credentials.keyPassword, credentials.response, credentials.challengeCookie);
            if (stopRequested) return new Result(null, null);
            if (challengeCookie != null) return new Result(null, challengeCookie);
            if (fatalError != null) return new Result(fatalError, null);
            if (s.error) return new Result(s.message.isEmpty() ? s.status : s.message, null);
            return new Result(null, null);
        } finally {
            core.close();
        }
    }

    @Override
    public void stop() {
        stopRequested = true;
        core.stop();
    }

    @Override
    public void onNetworkLost() {
        paused = true;
        core.pause("no network");
    }

    @Override
    public void onNetworkChanged() {
        if (paused) {
            paused = false;
            core.resume();
        } else {
            core.reconnect(1);
        }
    }

    @Override
    public long[] traffic() {
        return core.traffic();
    }

    // ---- core callbacks ----

    @Override
    public void onEvent(String name, String info, boolean error, boolean fatal) {
        // A stop() that came before the core was listening would be lost.
        if (stopRequested) core.stop();
        host.onLog("[" + name + "] " + (name.equals("DYNAMIC_CHALLENGE") ? "" : info));
        switch (name) {
            case "CONNECTED": {
                String[] i = core.connectionInfo();
                host.onPhase(VpnState.Phase.CONNECTED, i[0].isEmpty() ? i[1] : i[0]);
                break;
            }
            case "PAUSE":
                host.onPhase(VpnState.Phase.WAITING_NETWORK, "");
                break;
            case "RESOLVE":
            case "WAIT":
            case "CONNECTING":
            case "GET_CONFIG":
            case "ASSIGN_IP":
            case "ADD_ROUTES":
            case "RECONNECTING":
                host.onPhase(VpnState.Phase.CONNECTING, name);
                break;
            case "DYNAMIC_CHALLENGE":
                challengeCookie = info;
                break;
            default:
                if (fatal && fatalError == null) fatalError = info.isEmpty() ? name : name + ": " + info;
        }
    }

    @Override
    public void onLog(String text) {
        host.onLog(text.trim());
    }

    @Override
    public boolean protect(int socket) {
        return host.protectSocket(socket);
    }

    @Override
    public boolean tunNew() {
        try {
            tun = host.newTunnel();
            families.reset();
            return true;
        } catch (Exception e) {
            return fail(e);
        }
    }

    private interface TunCall {
        void run() throws Exception;
    }

    private boolean tun(TunCall c) {
        try {
            c.run();
            return true;
        } catch (Exception e) {
            return fail(e);
        }
    }

    private boolean fail(Exception e) {
        fatalError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        host.onLog("tunnel setup: " + e);
        return false;
    }

    @Override
    public boolean tunAddAddress(String address, int prefix, boolean ipv6) {
        families.address(ipv6);
        return tun(() -> tun.addAddress(address, prefix));
    }

    @Override
    public boolean tunAddRoute(String address, int prefix, boolean ipv6) {
        families.route(prefix, ipv6);
        return tun(() -> tun.addRoute(address, prefix));
    }

    @Override
    public boolean tunExcludeRoute(String address, int prefix, boolean ipv6) {
        // Below Android 13 the core emulates this and never calls it.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false;
        return tun(() -> tun.excludeRoute(new IpPrefix(InetAddress.getByName(address), prefix)));
    }

    @Override
    public boolean tunAddDns(String address) {
        families.address(address.indexOf(':') >= 0);
        return tun(() -> tun.addDnsServer(address));
    }

    @Override
    public boolean tunAddSearchDomain(String domain) {
        return tun(() -> tun.addSearchDomain(domain));
    }

    @Override
    public boolean tunSetMtu(int mtu) {
        return tun(() -> tun.setMtu(mtu));
    }

    @Override
    public boolean tunSetSession(String name) {
        return tun(() -> tun.setSession(name));
    }

    @Override
    public boolean tunAllowFamily(int family, boolean allow) {
        families.allow(family == OsConstants.AF_INET6, allow);
        return true;
    }

    @Override
    public boolean tunSetHttpProxy(String proxyHost, int port) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true;
        return tun(() -> tun.setHttpProxy(ProxyInfo.buildDirectProxy(proxyHost, port)));
    }

    @Override
    public int tunEstablish() {
        try {
            if (families.bypass(false)) tun.allowFamily(OsConstants.AF_INET);
            if (families.bypass(true)) tun.allowFamily(OsConstants.AF_INET6);
            ParcelFileDescriptor fd = tun.establish();
            if (fd == null) {
                fatalError = "VPN permission was revoked";
                return -1;
            }
            return fd.detachFd();
        } catch (Exception e) {
            fail(e);
            return -1;
        }
    }
}
