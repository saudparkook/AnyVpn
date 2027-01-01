package com.pashe.vpn.free;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.pashe.vpn.v2ray.V2rayConfig;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class FreeListsTest {

    private static final String ID = "b831381d-6324-4d53-ad4f-8cda48b30811";

    private static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String vless(String host, String query) {
        return "vless://" + ID + "@" + host + ":443?" + query;
    }

    @Test
    public void onlyEncryptedServersOutsideAreTried() {
        assertTrue(V2rayConfig.isSafe(vless("a.example.com", "security=tls&type=ws")));
        assertTrue(V2rayConfig.isSafe(vless("203.0.113.9", "security=reality&pbk=x&sni=b.example")));
        assertTrue(V2rayConfig.isSafe("trojan://pw@a.example.com:443"));
        assertTrue(V2rayConfig.isSafe("ss://" + b64("aes-256-gcm:pw") + "@a.example.com:8388"));
        assertTrue(V2rayConfig.isSafe("hysteria2://pw@a.example.com:443"));

        assertFalse("plain", V2rayConfig.isSafe(vless("a.example.com", "security=none&type=ws")));
        assertFalse("plain", V2rayConfig.isSafe("ss://" + b64("none:pw") + "@a.example.com:8388"));
        assertFalse("plain", V2rayConfig.isSafe("trojan://pw@a.example.com:443?security=none"));
        assertFalse("plain", V2rayConfig.isSafe("socks://a.example.com:1080"));
        assertFalse("plain", V2rayConfig.isSafe("vmess://" + b64("{\"add\":\"a.example.com\",\"port\":80,\"id\":\""
                + ID + "\",\"scy\":\"none\"}")));
        assertFalse("certificate is not checked", V2rayConfig.isSafe(vless("a.example.com", "security=tls&allowInsecure=1")));
        assertFalse("certificate is not checked", V2rayConfig.isSafe("hy2://pw@a.example.com:443?insecure=1"));
        for (String host : new String[]{"127.0.0.1", "10.1.2.3", "192.168.1.1", "172.20.0.1", "100.64.0.1", "localhost",
                "[::1]", "[fd00::1]", "169.254.1.1"}) {
            assertFalse(host, V2rayConfig.isSafe(vless(host, "security=tls")));
        }
        assertTrue(V2rayConfig.isSafe(vless("172.32.0.1", "security=tls")));
        assertFalse("whole configurations", V2rayConfig.isSafe("{\"outbounds\":[]}"));
    }

    @Test
    public void everyListIsNamedOnceAndHasASecondAddress() {
        for (FreeLists.Region r : FreeLists.Region.values()) {
            Set<String> all = new HashSet<>();
            for (List<String> list : FreeLists.of(r)) {
                assertTrue(list.size() > 1);
                for (String address : list) {
                    assertTrue(address, address.startsWith("https://"));
                    assertTrue(address, all.add(address));
                }
            }
        }
        assertEquals(7, FreeLists.of(FreeLists.Region.IRAN).size());
    }

    @Test
    public void aServerUnderAnotherNameIsTriedOnce() {
        Set<String> seen = new HashSet<>();
        String a = vless("a.example.com", "security=tls");
        String b = vless("b.example.com", "security=tls");
        assertEquals(1, FreeLists.candidates(a + "#one\n" + a + "#two\nnoise", seen).size());
        List<V2rayConfig.Entry> next = FreeLists.candidates(b64(a + "#three\n" + b + "#four"), seen);
        assertEquals(1, next.size());
        assertEquals("four", next.get(0).name);
    }

    @Test
    public void everyListHasMoreThanOneAddress() {
        for (FreeLists.Region r : FreeLists.Region.values()) {
            List<List<String>> lists = FreeLists.of(r);
            assertTrue(lists.size() >= 3);
            for (List<String> l : lists) {
                assertTrue(l.size() >= 2);
                for (String address : l) assertTrue(address, address.startsWith("https://"));
            }
        }
        assertTrue(FreeLists.of(FreeLists.Region.IRAN).get(0).get(0).contains("verified-iran"));
        assertTrue(FreeLists.of(FreeLists.Region.RUSSIA).get(0).get(0).contains("RUS"));
    }

    @Test
    public void vpnGateServersComeFromTheTable() {
        String tcp = b64("client\r\nproto tcp\r\nremote 203.0.113.5 995\r\ncipher AES-128-CBC\r\n");
        String udp = b64("proto udp\r\nremote 203.0.113.6 1194\r\n");
        String csv = "*vpn_servers\r\n#HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,x\r\n"
                + "public-vpn-1,203.0.113.5,9,8,7,Japan,JP,1,2,3,4,2weeks,\"Joe, Inc\",hi,there," + tcp + "\r\n"
                + "public-vpn-2,203.0.113.6,9,8,7,Japan,JP,1,2,3,4,2weeks,Joe,," + udp + "\r\n"
                + "evil/../host,203.0.113.7,9,8,7,Japan,JP,1,2,3,4,2weeks,Joe,," + tcp + "\r\n*\r\n";
        List<VpnGate.Entry> all = VpnGate.parse(csv);
        assertEquals(1, all.size());
        VpnGate.Entry e = all.get(0);
        assertEquals("public-vpn-1.opengw.net", e.host);
        assertEquals("203.0.113.5", e.ip);
        assertEquals(995, e.port);
        assertEquals("Japan", e.country);
        assertTrue(e.profile.contains("AES-128-CBC"));
        assertTrue(VpnGate.parse("<html>blocked</html>").isEmpty());
    }

    @Test
    public void theFirstOpenVpnPacketIsAReset() {
        byte[] p = VpnGate.hello();
        assertEquals(14, p[0] << 8 | p[1]);
        assertEquals(16, p.length);
        assertEquals(0x38, p[2]);
    }
}
