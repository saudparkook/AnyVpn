package com.tools.myvpnopen.v2ray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

public class V2rayConfigTest {

    private static final String ID = "b831381d-6324-4d53-ad4f-8cda48b30811";

    private static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static JSONObject stream(V2rayLink l) throws Exception {
        return l.outbound.getJSONObject("streamSettings");
    }

    private static JSONObject settings(V2rayLink l) throws Exception {
        return l.outbound.getJSONObject("settings");
    }

    @Test
    public void vlessReality() throws Exception {
        V2rayLink l = V2rayLink.parse("vless://" + ID + "@[2001:db8::1]:443?type=tcp&security=reality&flow=xtls-rprx-vision"
                + "&pbk=KEY&sid=ab12&sni=www.example.com&fp=firefox&spx=%2F#%D8%A2%D9%84%D9%85%D8%A7%D9%86+1");
        assertEquals("آلمان+1", l.name);
        assertEquals("[2001:db8::1]:443", l.address());
        assertEquals("2001:db8::1", settings(l).getString("address"));
        assertEquals("none", settings(l).getString("encryption"));
        assertEquals("xtls-rprx-vision", settings(l).getString("flow"));
        JSONObject r = stream(l).getJSONObject("realitySettings");
        assertEquals("KEY", r.getString("publicKey"));
        assertEquals("ab12", r.getString("shortId"));
        assertEquals("firefox", r.getString("fingerprint"));
    }

    @Test
    public void vlessWebSocketTls() throws Exception {
        V2rayLink l = V2rayLink.parse("vless://" + ID + "@1.2.3.4:8443/?type=ws&security=tls&host=cdn.example.com"
                + "&path=%2Fa%3Fed%3D2048&alpn=h2%2Chttp%2F1.1&allowInsecure=1");
        assertEquals("/a?ed=2048", stream(l).getJSONObject("wsSettings").getString("path"));
        JSONObject tls = stream(l).getJSONObject("tlsSettings");
        assertEquals("the host stands in for a missing sni", "cdn.example.com", tls.getString("serverName"));
        assertEquals(2, tls.getJSONArray("alpn").length());
        assertFalse("the core refuses this setting", tls.has("allowInsecure"));
        assertTrue(l.insecure);
        assertEquals("1.2.3.4:8443", l.name);
        String json = V2rayConfig.build(l, "AA:BB");
        assertTrue(json.contains("\"pinnedPeerCertSha256\":\"AA:BB\""));
        assertFalse("the link itself is untouched", l.outbound.toString().contains("AA:BB"));
    }

    @Test
    public void oldVmess() throws Exception {
        String json = "{\"v\":\"2\",\"ps\":\"خانه\",\"add\":\"vm.example.com\",\"port\":\"443\",\"id\":\"" + ID
                + "\",\"aid\":0,\"net\":\"grpc\",\"type\":\"multi\",\"path\":\"svc\",\"tls\":\"tls\"}";
        // Without padding, as many panels write it.
        V2rayLink l = V2rayLink.parse("vmess://" + b64(json).replace("=", ""));
        assertEquals("خانه", l.name);
        assertEquals(443, l.port);
        assertEquals("auto", settings(l).getString("security"));
        JSONObject g = stream(l).getJSONObject("grpcSettings");
        assertEquals("svc", g.getString("serviceName"));
        assertTrue(g.getBoolean("multiMode"));
        assertEquals("vm.example.com", stream(l).getJSONObject("tlsSettings").getString("serverName"));
    }

    @Test
    public void otherProtocols() throws Exception {
        V2rayLink t = V2rayLink.parse("trojan://p%40ss@t.example.com:443?type=xhttp&mode=stream-up&extra=%7B%22a%22%3A1%7D");
        assertEquals("p@ss", settings(t).getString("password"));
        assertEquals("trojan means tls", "tls", stream(t).getString("security"));
        assertEquals(1, stream(t).getJSONObject("xhttpSettings").getJSONObject("extra").getInt("a"));

        for (String ss : new String[]{"ss://" + b64("aes-256-gcm:pw:1") + "@s.example.com:8388#x",
                "ss://" + b64("aes-256-gcm:pw:1@s.example.com:8388") + "#x",
                "ss://aes-256-gcm:pw%3A1@s.example.com:8388/#x"}) {
            V2rayLink s = V2rayLink.parse(ss);
            assertEquals(ss, "aes-256-gcm", settings(s).getString("method"));
            assertEquals(ss, "pw:1", settings(s).getString("password"));
            assertEquals(ss, "s.example.com:8388", s.address());
        }

        V2rayLink h = V2rayLink.parse("hy2://let%3Ame@h.example.com:443,5000-6000/?obfs=salamander&obfs-password=x&insecure=1");
        assertEquals("let:me", stream(h).getJSONObject("hysteriaSettings").getString("auth"));
        JSONArray masks = stream(h).getJSONObject("finalmask").getJSONArray("udp");
        assertEquals("salamander", masks.getJSONObject(0).getString("type"));
        assertEquals("443,5000-6000", masks.getJSONObject(1).getJSONObject("settings").getString("remotePorts"));
        assertTrue(h.insecure && h.quic);

        V2rayLink k = V2rayLink.parse("vless://" + ID + "@k.example.com:1?type=kcp&headerType=wechat-video&seed=s");
        assertEquals("[{\"settings\":{\"header\":\"wechat\"},\"type\":\"mkcp-legacy\"},{\"settings\":{\"value\":\"s\"},"
                + "\"type\":\"mkcp-legacy\"}]", stream(k).getJSONObject("finalmask").getJSONArray("udp").toString());
    }

    @Test
    public void manyLinks() {
        String links = "# comment\r\nvless://" + ID + "@a.example.com:1#A\r\n\r\ntrojan://p@b.example.com:2#B\n"
                + "vless://" + ID + "@c.example.com:3?type=quic#C\nss://broken\nREMARKS=x\n";
        for (String text : new String[]{links, b64(links), b64(links).replaceAll("(.{40})", "$1\n")}) {
            V2rayConfig.Found f = V2rayConfig.find(text);
            assertEquals(2, f.servers.size());
            assertEquals("B", f.servers.get(1).name);
            assertEquals("quic is gone and the last one is broken", 2, f.problems.size());
        }
        for (String nothing : new String[]{"", "سلام", "<html></html>", "https://example.com/sub"}) {
            assertTrue(nothing, V2rayConfig.find(nothing).servers.isEmpty());
        }
    }

    @Test
    public void wholeConfiguration() throws Exception {
        String own = "{\"remarks\":\"mine\",\"inbounds\":[{\"port\":10808,\"protocol\":\"socks\"}],\"api\":{},"
                + "\"outbounds\":[{\"protocol\":\"trojan\",\"settings\":{\"address\":\"x.example.com\"}}]}";
        V2rayConfig.Entry e = V2rayConfig.find("[" + own + "]").servers.get(0);
        assertEquals("mine", e.name);
        assertEquals("Xray", V2rayConfig.kind(e.config));
        JSONObject c = new JSONObject(V2rayConfig.build(V2rayLink.parse(e.config), ""));
        assertEquals("no open port on the phone", 1, c.getJSONArray("inbounds").length());
        assertEquals("tun", c.getJSONArray("inbounds").getJSONObject(0).getString("protocol"));
        assertFalse(c.has("api"));
    }

    /** What v2rayNG and most panels export. */
    @Test
    public void oldFormatIsUpdated() throws Exception {
        String own = "{\"remarks\":\"PL\",\"inbounds\":[{\"tag\":\"socks\",\"protocol\":\"socks\"}],\"outbounds\":["
                + "{\"tag\":\"proxy\",\"protocol\":\"vless\",\"mux\":{\"enabled\":false},\"settings\":{\"vnext\":[{"
                + "\"address\":\"x.example.com\",\"port\":1211,\"users\":[{\"id\":\"" + ID + "\",\"encryption\":\"none\"}]}]},"
                + "\"streamSettings\":{\"network\":\"tcp\",\"security\":\"tls\",\"tlsSettings\":{\"allowInsecure\":true}}},"
                + "{\"protocol\":\"trojan\",\"proxySettings\":{\"tag\":\"proxy\"},"
                + "\"settings\":{\"servers\":[{\"address\":\"t\",\"port\":1,\"password\":\"p\"}]}}],"
                + "\"routing\":{\"rules\":[{\"inboundTag\":[\"socks\"],\"port\":53,\"outboundTag\":\"proxy\"}]}}";
        V2rayConfig.Entry e = V2rayConfig.find(own).servers.get(0);
        assertEquals("x.example.com:1211", e.address);
        V2rayLink l = V2rayLink.parse(e.config);
        assertEquals("x.example.com", settings(l).getString("address"));
        assertEquals(1211, settings(l).getInt("port"));
        assertEquals(ID, settings(l).getString("id"));
        assertFalse(settings(l).has("vnext") || settings(l).has("users"));
        assertTrue("the user is asked about the certificate", l.insecure);
        assertEquals("x.example.com", l.serverName);
        JSONObject c = new JSONObject(V2rayConfig.build(l, "AA"));
        JSONArray out = c.getJSONArray("outbounds");
        assertFalse(out.getJSONObject(0).has("mux"));
        JSONObject tls = out.getJSONObject(0).getJSONObject("streamSettings").getJSONObject("tlsSettings");
        assertEquals("{\"pinnedPeerCertSha256\":\"AA\"}", tls.toString());
        assertEquals("p", out.getJSONObject(1).getJSONObject("settings").getString("password"));
        assertEquals("proxy", out.getJSONObject(1).getJSONObject("streamSettings").getJSONObject("sockopt")
                .getString("dialerProxy"));
        assertEquals("[\"tun\"]", c.getJSONObject("routing").getJSONArray("rules").getJSONObject(0)
                .getJSONArray("inboundTag").toString());
    }
}
