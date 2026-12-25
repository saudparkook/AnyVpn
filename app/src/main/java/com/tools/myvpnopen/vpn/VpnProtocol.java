package com.tools.myvpnopen.vpn;

public enum VpnProtocol {
    OPENVPN("OpenVPN"), SSTP("SSTP"), V2RAY("V2Ray"), WIREGUARD("WireGuard");

    /** Shown to the user; a proper name in every language. */
    public final String title;

    VpnProtocol(String title) {
        this.title = title;
    }
}
