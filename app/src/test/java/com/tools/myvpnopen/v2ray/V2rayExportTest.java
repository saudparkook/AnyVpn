package com.tools.myvpnopen.v2ray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.TreeMap;

public class V2rayExportTest {

    private static final String ID = "b831381d-6324-4d53-ad4f-8cda48b30811";

    private static final String[] LINKS = {
            "vless://" + ID + "@[2001:db8::1]:443?type=tcp&security=reality&flow=xtls-rprx-vision&pbk=K_-y&sid=ab&sni=w.com&spx=%2Fa",
            "vless://" + ID + "@a.com:8443?type=ws&security=tls&host=c.com&path=%2Fa%3Fed%3D2048%26b%3D1&alpn=h2%2Chttp%2F1.1&allowInsecure=1",
            "vless://" + ID + "@a.com:1211?type=tcp&headerType=http&host=x.com%2Cy.com&path=%2Fp&security=tls&sni=s.com",
            "vless://" + ID + "@a.com:1?type=xhttp&path=%2Fx&mode=stream-up&extra=%7B%22xmux%22%3A%7B%22a%22%3A1%7D%7D&security=tls&fp=chrome",
            "vless://" + ID + "@a.com:1?type=kcp&headerType=wechat-video&seed=s%26d",
            "vless://" + ID + "@a.com:1?type=kcp",
            "vless://" + ID + "@a.com:1?type=httpupgrade&path=%2Fu&host=h.com&encryption=mlkem768x25519plus.native.0rtt.abc",
            "vmess://" + V2rayExport.base64("{\"ps\":\"n\",\"add\":\"vm.com\",\"port\":443,\"id\":\"" + ID
                    + "\",\"net\":\"grpc\",\"type\":\"multi\",\"path\":\"svc\",\"host\":\"au\",\"tls\":\"tls\",\"insecure\":\"1\"}", false),
            "vmess://" + ID + "@vm.com:443?type=ws&path=%2Fw&security=reality&pbk=K&sni=r.com",
            "vmess://" + V2rayExport.base64("{\"add\":\"vm.com\",\"port\":\"80\",\"id\":\"" + ID
                    + "\",\"net\":\"tcp\",\"type\":\"http\",\"path\":\"/v\",\"host\":\"h.com\"}", false),
            "trojan://p%40s%2Bs%25@t.com:443?type=grpc&serviceName=a%2Fb&pcs=AABB",
            "ss://" + V2rayExport.base64("2022-blake3-aes-128-gcm:a+/b==:c?~", true) + "@s.com:8388",
            "socks://" + V2rayExport.base64("u:p:1", true) + "@s.com:1080",
            "socks://s.com:1080",
            "hy2://le%3At@h.com:443?obfs=salamander&obfs-password=x%20y&insecure=1&sni=q.com&mport=5000-6000",
    };

    /** The same text for the same content, whatever the order of the keys. */
    private static String sorted(Object o) throws Exception {
        if (o instanceof JSONArray) {
            StringBuilder b = new StringBuilder("[");
            for (int i = 0; i < ((JSONArray) o).length(); i++) b.append(sorted(((JSONArray) o).get(i))).append(',');
            return b.append(']').toString();
        }
        if (!(o instanceof JSONObject)) return String.valueOf(o);
        TreeMap<String, String> all = new TreeMap<>();
        JSONArray names = ((JSONObject) o).names();
        for (int i = 0; names != null && i < names.length(); i++) {
            // Two names for the same thing.
            String n = names.getString(i);
            String v = sorted(((JSONObject) o).get(n));
            all.put(n.equals("tcpSettings") ? "rawSettings" : n, n.equals("network") && v.equals("tcp") ? "raw" : v);
        }
        return all.toString();
    }

    private static void assertSame(String what, V2rayLink a, V2rayLink b) throws Exception {
        assertEquals(what, sorted(a.outbound), sorted(b.outbound));
        assertEquals(what, a.address(), b.address());
        assertEquals(what, a.insecure, b.insecure);
        assertEquals(what, a.serverName, b.serverName);
        assertEquals(what, a.quic, b.quic);
        assertEquals("نام + 1#&", b.name);
    }

    @Test
    public void everyLinkSurvivesBothFormats() throws Exception {
        for (String link : LINKS) {
            V2rayLink original = V2rayLink.parse(link);
            String again = V2rayExport.link(link, "نام + 1#&", "");
            assertSame(link + " -> " + again, original, V2rayLink.parse(again));
            assertEquals("one line in a list", 1, V2rayConfig.find(again + "\n").servers.size());

            String json = V2rayExport.json(link, "نام + 1#&", "");
            assertSame(link + " -> " + json, original, V2rayLink.parse(json));
            assertSame("and back", original, V2rayLink.parse(V2rayExport.link(json, "نام + 1#&", "")));
        }
    }

    @Test
    public void jsonIsInTheFormatOthersRead() throws Exception {
        JSONObject o = new JSONObject(V2rayExport.json(LINKS[2], "n", "")).getJSONArray("outbounds").getJSONObject(0);
        JSONObject server = o.getJSONObject("settings").getJSONArray("vnext").getJSONObject(0);
        assertEquals("a.com", server.getString("address"));
        assertEquals(ID, server.getJSONArray("users").getJSONObject(0).getString("id"));
        assertEquals("tcp", o.getJSONObject("streamSettings").getString("network"));
        assertTrue(o.getJSONObject("streamSettings").has("tcpSettings"));
    }

    @Test
    public void aMissingPathIsFilledIn() {
        String link = "vless://" + ID + "@a.com:1?type=tcp&headerType=http";
        assertTrue(V2rayExport.link(link, "n", "/p").contains("path=%2Fp"));
        assertFalse("a guess is not written down", V2rayExport.link(link, "n", "").contains("path="));
    }

    @Test
    public void whatDoesNotFitIntoALinkIsNotCutShort() {
        String chain = "{\"outbounds\":[{\"protocol\":\"vless\",\"settings\":{\"address\":\"a.com\",\"port\":1,\"id\":\"x\"},"
                + "\"streamSettings\":{\"sockopt\":{\"dialerProxy\":\"b\"}}},{\"tag\":\"b\",\"protocol\":\"freedom\"}]}";
        assertNull(V2rayExport.link(chain, "n", ""));
        assertTrue(V2rayExport.json(chain, "n", "").contains("dialerProxy"));
    }
}
