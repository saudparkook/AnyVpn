package com.tools.myvpnopen.v2ray;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Writes a server for other V2Ray apps: the reverse of {@link V2rayLink}. */
public final class V2rayExport {

    private V2rayExport() {
    }

    /**
     * @param path HTTP path for a link that came without one, or empty
     * @return null when a link cannot express this configuration
     */
    public static String link(String config, String name, String path) {
        try {
            return link(V2rayLink.parse(config).withPath(path), name);
        } catch (V2rayLink.BadLinkException | JSONException e) {
            return null;
        }
    }

    /** A complete configuration in the older format, which most apps read; null when it is unusable. */
    public static String json(String config, String name, String path) {
        try {
            if (config.startsWith("{")) return new JSONObject(config).put("remarks", name).toString(2).replace("\\/", "/");
            return json(V2rayLink.parse(config).withPath(path), name);
        } catch (V2rayLink.BadLinkException | JSONException e) {
            return null;
        }
    }

    // ---- link ----

    private static String link(V2rayLink l, String name) throws JSONException {
        JSONObject s = l.outbound.optJSONObject("settings");
        JSONObject stream = l.outbound.optJSONObject("streamSettings");
        if (s == null || l.host.isEmpty() || l.port == 0) return null;
        if (stream == null) stream = new JSONObject();
        JSONObject socket = stream.optJSONObject("sockopt");
        // A chain of servers does not fit into one link.
        if (socket != null && !socket.optString("dialerProxy").isEmpty()) return null;
        String end = "#" + encode(name);
        String protocol = l.outbound.optString("protocol");
        if (protocol.equals("hysteria")) {
            String query = hysteria(l, stream);
            return query == null ? null : "hysteria2://" + encode(stream.getJSONObject("hysteriaSettings").optString("auth"))
                    + "@" + l.address() + "/?" + query + end;
        }
        Map<String, String> q = query(l, stream);
        if (q == null) return null;
        switch (protocol) {
            case "vless":
                put(q, "flow", s.optString("flow"));
                q.put("encryption", s.optString("encryption", "none"));
                return "vless://" + encode(s.optString("id")) + "@" + l.address() + "?" + join(q) + end;
            case "trojan":
                return "trojan://" + encode(s.optString("password")) + "@" + l.address() + "?" + join(q) + end;
            case "vmess":
                return vmess(l, s, q, name);
            case "shadowsocks":
                return !plain(q) ? null : "ss://" + base64(s.optString("method") + ":" + s.optString("password"), true)
                        + "@" + l.address() + end;
            case "socks":
                return !plain(q) ? null : "socks://" + (s.optString("user").isEmpty() ? ""
                        : base64(s.optString("user") + ":" + s.optString("pass"), true) + "@") + l.address() + end;
            default:
                return null;
        }
    }

    private static boolean plain(Map<String, String> q) {
        return "tcp".equals(q.get("type")) && "none".equals(q.get("security")) && q.size() == 2;
    }

    private static String vmess(V2rayLink l, JSONObject s, Map<String, String> q, String name) throws JSONException {
        String net = q.get("type");
        String security = q.get("security");
        boolean fits = !security.equals("reality") && !q.containsKey("extra") && !q.containsKey("fm")
                && !q.containsKey("pcs") && !q.containsKey("vcn") && !q.containsKey("ech");
        if (!fits) {
            q.put("encryption", s.optString("security", "auto"));
            return "vmess://" + encode(s.optString("id")) + "@" + l.address() + "?" + join(q) + "#" + encode(name);
        }
        // The JSON form is what every app reads.
        JSONObject o = new JSONObject().put("v", "2").put("ps", name).put("add", l.host).put("port", "" + l.port)
                .put("id", s.optString("id")).put("aid", "0").put("scy", s.optString("security", "auto")).put("net", net)
                .put("tls", security.equals("none") ? "" : security);
        String type = get(q, "headerType");
        String host = get(q, "host");
        String path = get(q, "path");
        if (net.equals("grpc")) {
            type = get(q, "mode");
            host = get(q, "authority");
            path = get(q, "serviceName");
        } else if (net.equals("kcp")) {
            path = get(q, "seed");
        } else if (net.equals("xhttp")) {
            type = get(q, "mode");
        }
        o.put("type", type.isEmpty() ? "none" : type).put("host", host).put("path", path)
                .put("sni", get(q, "sni")).put("alpn", get(q, "alpn")).put("fp", get(q, "fp"));
        if (q.containsKey("allowInsecure")) o.put("insecure", "1");
        return "vmess://" + base64(o.toString(), false);
    }

    private static String hysteria(V2rayLink l, JSONObject stream) throws JSONException {
        Map<String, String> q = new LinkedHashMap<>();
        JSONObject tls = object(stream, "tlsSettings");
        put(q, "sni", tls.optString("serverName"));
        put(q, "pinSHA256", tls.optString("pinnedPeerCertSha256"));
        if (l.insecure) q.put("insecure", "1");
        JSONArray masks = object(stream, "finalmask").optJSONArray("udp");
        for (int i = 0; masks != null && i < masks.length(); i++) {
            JSONObject m = masks.getJSONObject(i);
            JSONObject s = object(m, "settings");
            switch (m.optString("type")) {
                case "salamander":
                    q.put("obfs", "salamander");
                    q.put("obfs-password", s.optString("password"));
                    break;
                case "udphop":
                    q.put("mport", s.optString("remotePorts"));
                    break;
                default:
                    return null;
            }
        }
        return join(q);
    }

    /** Transport and security as parameters, or null when there are none for them. */
    private static Map<String, String> query(V2rayLink l, JSONObject stream) throws JSONException {
        Map<String, String> q = new LinkedHashMap<>();
        String net = stream.optString("network", "raw");
        boolean kcpMask = false;
        switch (net) {
            case "":
            case "raw":
            case "tcp":
                q.put("type", "tcp");
                JSONObject request = l.headerRequest();
                if (request != null) {
                    q.put("headerType", "http");
                    put(q, "host", text(object(request, "headers").opt("Host")));
                    if (!l.pathMissing || !text(request.opt("path")).equals("/")) put(q, "path", text(request.opt("path")));
                }
                break;
            case "ws":
            case "websocket":
            case "httpupgrade":
                boolean ws = !net.equals("httpupgrade");
                JSONObject w = object(stream, ws ? "wsSettings" : "httpupgradeSettings");
                q.put("type", ws ? "ws" : "httpupgrade");
                put(q, "path", w.optString("path"));
                String host = w.optString("host");
                put(q, "host", host.isEmpty() ? text(object(w, "headers").opt("Host")) : host);
                break;
            case "xhttp":
            case "splithttp":
                JSONObject x = object(stream, stream.has("xhttpSettings") ? "xhttpSettings" : "splithttpSettings");
                q.put("type", "xhttp");
                put(q, "path", x.optString("path"));
                put(q, "host", x.optString("host"));
                put(q, "mode", x.optString("mode"));
                JSONObject extra = new JSONObject(object(x, "extra").toString());
                JSONArray names = x.names();
                for (int i = 0; names != null && i < names.length(); i++) {
                    String n = names.getString(i);
                    if (!n.equals("path") && !n.equals("host") && !n.equals("mode") && !n.equals("extra")) extra.put(n, x.get(n));
                }
                if (extra.length() > 0) q.put("extra", extra.toString());
                break;
            case "grpc":
                JSONObject g = object(stream, "grpcSettings");
                q.put("type", "grpc");
                put(q, "serviceName", g.optString("serviceName"));
                put(q, "authority", g.optString("authority"));
                q.put("mode", g.optBoolean("multiMode") ? "multi" : "gun");
                break;
            case "kcp":
            case "mkcp":
                q.put("type", "kcp");
                String[] old = OldFormat.kcpHeaderAndSeed(stream);
                if (old != null) {
                    kcpMask = true;
                    put(q, "headerType", old[0]);
                    put(q, "seed", old[1]);
                }
                break;
            default:
                return null;
        }
        if (stream.has("finalmask") && !kcpMask) q.put("fm", stream.getJSONObject("finalmask").toString());

        String security = stream.optString("security", "none");
        q.put("security", security.isEmpty() ? "none" : security);
        if (security.equals("tls")) {
            JSONObject t = object(stream, "tlsSettings");
            put(q, "sni", t.optString("serverName"));
            put(q, "fp", t.optString("fingerprint"));
            put(q, "alpn", text(t.opt("alpn")));
            put(q, "ech", t.optString("echConfigList"));
            put(q, "vcn", text(t.opt("verifyPeerCertByName")));
            put(q, "pcs", t.optString("pinnedPeerCertSha256"));
            if (l.insecure) q.put("allowInsecure", "1");
        } else if (security.equals("reality")) {
            JSONObject r = object(stream, "realitySettings");
            put(q, "sni", r.optString("serverName"));
            put(q, "fp", r.optString("fingerprint"));
            put(q, "pbk", r.optString(r.has("publicKey") ? "publicKey" : "password"));
            put(q, "sid", r.optString("shortId"));
            put(q, "spx", r.optString("spiderX"));
            put(q, "pqv", r.optString("mldsa65Verify"));
        } else if (!security.isEmpty() && !security.equals("none")) {
            return null;
        }
        return q;
    }

    // ---- JSON ----

    private static String json(V2rayLink l, String name) throws JSONException {
        JSONObject proxy = new JSONObject(l.outbound.toString());
        OldFormat.restore(proxy);
        if (l.insecure) proxy.getJSONObject("streamSettings").getJSONObject("tlsSettings").put("allowInsecure", true);
        JSONObject sniffing = new JSONObject().put("enabled", true)
                .put("destOverride", new JSONArray().put("http").put("tls").put("quic"));
        return new JSONObject().put("remarks", name)
                .put("log", new JSONObject().put("loglevel", "warning"))
                .put("dns", new JSONObject().put("servers", new JSONArray().put("1.1.1.1").put("8.8.8.8")))
                .put("inbounds", new JSONArray()
                        .put(new JSONObject().put("tag", "socks").put("listen", "127.0.0.1").put("port", 10808)
                                .put("protocol", "socks").put("sniffing", sniffing)
                                .put("settings", new JSONObject().put("auth", "noauth").put("udp", true)))
                        .put(new JSONObject().put("tag", "http").put("listen", "127.0.0.1").put("port", 10809)
                                .put("protocol", "http").put("sniffing", sniffing).put("settings", new JSONObject())))
                .put("outbounds", new JSONArray().put(proxy)
                        .put(new JSONObject().put("tag", "direct").put("protocol", "freedom"))
                        .put(new JSONObject().put("tag", "block").put("protocol", "blackhole")))
                .put("routing", new JSONObject().put("domainStrategy", "AsIs").put("rules", new JSONArray()))
                .toString(2).replace("\\/", "/");
    }

    // ---- helpers ----

    private static JSONObject object(JSONObject o, String key) {
        JSONObject v = o.optJSONObject(key);
        return v == null ? new JSONObject() : v;
    }

    /** One value, or the items of a list separated by commas. */
    private static String text(Object value) {
        if (!(value instanceof JSONArray)) return value == null ? "" : value.toString();
        StringBuilder b = new StringBuilder();
        JSONArray a = (JSONArray) value;
        for (int i = 0; i < a.length(); i++) b.append(i == 0 ? "" : ",").append(a.optString(i));
        return b.toString();
    }

    private static void put(Map<String, String> q, String key, String value) {
        if (!value.isEmpty()) q.put(key, value);
    }

    private static String get(Map<String, String> q, String key) {
        String v = q.get(key);
        return v == null ? "" : v;
    }

    private static String join(Map<String, String> q) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : q.entrySet()) {
            b.append(b.length() == 0 ? "" : "&").append(e.getKey()).append('=').append(encode(e.getValue()));
        }
        return b.toString();
    }

    private static String encode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }

    static String base64(String s, boolean url) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789" + (url ? "-_" : "+/");
        byte[] in = s.getBytes(StandardCharsets.UTF_8);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < in.length; i += 3) {
            int left = Math.min(3, in.length - i);
            int v = (in[i] & 255) << 16 | (left > 1 ? (in[i + 1] & 255) << 8 : 0) | (left > 2 ? in[i + 2] & 255 : 0);
            for (int k = 0; k <= left; k++) b.append(alphabet.charAt(v >> 18 - 6 * k & 63));
            for (int k = left; k < 3 && !url; k++) b.append('=');
        }
        return b.toString();
    }
}
