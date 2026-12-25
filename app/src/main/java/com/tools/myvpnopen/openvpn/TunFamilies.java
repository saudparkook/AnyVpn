package com.tools.myvpnopen.openvpn;

/**
 * Decides whether IPv4 or IPv6 traffic may go around the tunnel.
 *
 * The core allows both unless the profile says "block-ipv6". That would let
 * all IPv6 traffic leave unprotected when a VPN that is meant to carry
 * everything only has an IPv4 address, so a full tunnel blocks the other
 * family; a tunnel for a few networks does not.
 */
final class TunFamilies {

    private static final int V4 = 0;
    private static final int V6 = 1;

    private final boolean[] used = new boolean[2];
    private final boolean[] allowed = new boolean[2];
    private boolean fullTunnel;

    void reset() {
        used[V4] = used[V6] = allowed[V4] = allowed[V6] = fullTunnel = false;
    }

    void address(boolean ipv6) {
        used[ipv6 ? V6 : V4] = true;
    }

    void route(int prefix, boolean ipv6) {
        address(ipv6);
        // The core splits 0.0.0.0/0 when it has to leave addresses out, and one
        // half always survives. Redirects by hand use two /1 routes.
        if (prefix <= 1) fullTunnel = true;
    }

    void allow(boolean ipv6, boolean allow) {
        allowed[ipv6 ? V6 : V4] = allow;
    }

    /** True when traffic of a family the tunnel does not use may bypass it. */
    boolean bypass(boolean ipv6) {
        int i = ipv6 ? V6 : V4;
        return !used[i] && allowed[i] && !fullTunnel;
    }
}
