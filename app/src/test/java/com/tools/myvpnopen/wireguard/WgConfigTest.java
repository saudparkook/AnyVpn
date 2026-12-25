package com.tools.myvpnopen.wireguard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.tools.myvpnopen.v2ray.V2rayConfig;

import org.junit.Test;

import java.net.InetAddress;
import java.util.Collections;

public class WgConfigTest {

    private static final String KEY = "yAnz5TF+lXXJte14tji3zlMNq+hd2rYUIgJBgB3fBmk=";
    private static final String HEX = "c809f3e5317e9575c9b5ed78b638b7ce530dabe85ddab614220241801ddf0669";
    private static final String FILE = "\uFEFF# my server\r\n[Interface]\r\nPrivateKey = " + KEY
            + "\r\nAddress = 10.8.0.2/24, fd00::2/64\r\nDNS = 1.1.1.1, 2606:4700::1111, corp.lan\r\nMTU=1420\r\nPostUp = a\r\n"
            + "\r\n[peer]\r\nPublicKey=" + KEY + " # note\r\nPresharedKey = " + KEY
            + "\r\nAllowedIPs = 0.0.0.0/0, ::/0\r\nEndpoint = vpn.example.com:51820\r\n";

    private static String minimal(String iface, String peer) {
        return "[Interface]\nPrivateKey=" + KEY + "\nAddress=10.0.0.2\n" + iface + "\n[Peer]\nPublicKey=" + KEY
                + "\n" + peer;
    }

    private static void assertBad(String text, String reason) {
        try {
            WgConfig.parse(text);
            fail("accepted: " + reason);
        } catch (WgConfig.BadConfigException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(reason));
            assertFalse("no keys in messages", e.getMessage().contains(KEY.substring(0, 8)));
        }
    }

    @Test
    public void readsAFile() throws Exception {
        assertTrue(WgConfig.isConfig(FILE));
        WgConfig c = WgConfig.parse(FILE);
        assertEquals("vpn.example.com:51820", c.address());
        assertEquals("[10.8.0.2/24, fd00:0:0:0:0:0:0:2/64]", c.addresses.toString());
        assertEquals(2, c.dns.size());
        assertEquals("[corp.lan]", c.searchDomains.toString());
        assertEquals(1420, c.mtu);
        assertTrue(c.isFullTunnel());
        assertEquals("private_key=" + HEX + "\nreplace_peers=true\npublic_key=" + HEX + "\npreshared_key=" + HEX
                        + "\nendpoint=192.0.2.1:51820\npersistent_keepalive_interval=25\nallowed_ip=0.0.0.0/0\nallowed_ip=0:0:0:0:0:0:0:0/0\n",
                c.settings(Collections.singletonMap(c.peers.get(0), InetAddress.getByName("192.0.2.1"))));
    }

    @Test
    public void routesHaveNoHostBits() throws Exception {
        WgConfig c = WgConfig.parse(minimal("", "Endpoint=[2001:db8::1]:5\nAllowedIPs=10.1.2.3/20,fd00::ffff/113\nPersistentKeepalive=7"));
        assertEquals("[2001:db8::1]:5", c.address());
        assertEquals("10.1.0.0", c.peers.get(0).allowed.get(0).network().getHostAddress());
        assertEquals("fd00:0:0:0:0:0:0:8000", c.peers.get(0).allowed.get(1).network().getHostAddress());
        assertFalse(c.isFullTunnel());
        String s = c.settings(Collections.singletonMap(c.peers.get(0), InetAddress.getByName("2001:db8::1")));
        assertTrue(s, s.contains("endpoint=[2001:db8:0:0:0:0:0:1]:5\npersistent_keepalive_interval=7\n"));
    }

    @Test
    public void saysWhatIsWrong() {
        String peer = "Endpoint=a.com:1\nAllowedIPs=0.0.0.0/0";
        assertBad(minimal("Jc = 4", peer), "AmneziaWG");
        assertBad(minimal("H1 = 77", peer), "AmneziaWG");
        assertBad(minimal("MTU = x", peer), "MTU");
        assertBad(minimal("", "AllowedIPs=0.0.0.0/0"), "Endpoint");
        assertBad(minimal("", "Endpoint=a.com\nAllowedIPs=0.0.0.0/0"), "Endpoint");
        assertBad(minimal("", "Endpoint=a.com:1"), "AllowedIPs");
        assertBad(minimal("", "Endpoint=a.com:1\nAllowedIPs=example.com/3"), "IP address");
        assertBad(minimal("", "Endpoint=a.com:1\nAllowedIPs=1.1.1.1/33"), "not valid");
        assertBad("[Interface]\nPrivateKey=" + KEY.substring(4) + "\n", "PrivateKey");
        assertBad("[Interface]\nAddress=10.0.0.1\n", "PrivateKey is missing");
    }

    @Test
    public void plainValuesOfAmneziaAreFine() throws Exception {
        WgConfig.parse(minimal("Jc = 0\nS1 = 0\nH1 = 1\nH4 = 4", "Endpoint=a.com:1\nAllowedIPs=0.0.0.0/0"));
    }

    @Test
    public void linksThereAndBack() throws Exception {
        String link = WgConfig.toLink(FILE, "خانه #1");
        assertTrue(WgConfig.isLink(link));
        assertEquals("خانه #1", WgConfig.linkName(link));
        WgConfig a = WgConfig.parse(FILE);
        WgConfig b = WgConfig.parse(WgConfig.fromLink(link));
        InetAddress ip = InetAddress.getByName("192.0.2.1");
        assertEquals(a.settings(Collections.singletonMap(a.peers.get(0), ip)),
                b.settings(Collections.singletonMap(b.peers.get(0), ip)));
        assertEquals(a.addresses.toString(), b.addresses.toString());
        assertEquals(a.dns, b.dns);
        assertEquals(a.searchDomains, b.searchDomains);
        assertEquals(a.mtu, b.mtu);
        assertNull(WgConfig.toLink(FILE + "[Peer]\nPublicKey=" + KEY + "\n", "two servers"));
    }

    @Test(expected = WgConfig.BadConfigException.class)
    public void linkCannotAddLines() throws Exception {
        WgConfig.fromLink("wg://" + KEY + "@a.com:1?publickey=" + KEY + "&address=10.0.0.2%0A%5BPeer%5D");
    }

    @Test
    public void foundInListsAndQrCodes() {
        V2rayConfig.Found f = V2rayConfig.find(FILE);
        assertEquals(1, f.servers.size());
        assertTrue(WgConfig.isConfig(f.servers.get(0).config));
        f = V2rayConfig.find("vless://b831381d-6324-4d53-ad4f-8cda48b30811@a.com:1#x\n" + WgConfig.toLink(FILE, "w") + "\nwg://broken");
        assertEquals(2, f.servers.size());
        assertEquals("w", f.servers.get(1).name);
        assertEquals(1, f.problems.size());
    }
}
