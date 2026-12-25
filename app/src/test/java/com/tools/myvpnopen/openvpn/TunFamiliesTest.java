package com.tools.myvpnopen.openvpn;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TunFamiliesTest {

    private static TunFamilies ipv4Tunnel(int routePrefix) {
        TunFamilies f = new TunFamilies();
        f.reset();
        f.address(false);
        f.route(routePrefix, false);
        f.allow(false, true);
        f.allow(true, true);
        return f;
    }

    @Test
    public void fullIpv4TunnelBlocksIpv6() {
        assertFalse(ipv4Tunnel(0).bypass(true));
        assertFalse(ipv4Tunnel(1).bypass(true));
    }

    @Test
    public void tunnelForOneNetworkLeavesIpv6Alone() {
        assertTrue(ipv4Tunnel(24).bypass(true));
        assertFalse(ipv4Tunnel(24).bypass(false));
    }

    @Test
    public void blockIpv6IsHonoured() {
        TunFamilies f = ipv4Tunnel(24);
        f.allow(true, false);
        assertFalse(f.bypass(true));
    }
}
