package com.tools.myvpnopen.v2ray;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** One share link (vless, vmess, trojan, ss, hysteria2, socks) or JSON configuration as an Xray outbound. */
public final class V2rayLink {

    /** Why a link cannot be used. */
    public static final class BadLinkException extends Exception {
        BadLinkException(String message) {
            super(message);
        }
    }

    private static final Pattern PRIVATE = Pattern.compile("(?i)localhost|(?:0|10|127)\\..*|169\\.254\\..*|192\\.168\\..*"
            + "|172\\.(?:1[6-9]|2\\d|3[01])\\..*|100\\.(?:6[4-9]|[7-9]\\d|1[01]\\d|12[0-7])\\..*"
            + "|::.*|f[cd][0-9a-f]{2}:.*|fe80:.*");

    public final String type;
    public String name;
    public String host;
    public int port;
    JSONObject outbound = new JSONObject();
    /** The configuration around the outbound; null for a link. */
    JSONObject whole;
    /** The link asks to skip the certificate check: the user has to confirm the certificate instead. */
    boolean insecure;
    /** Name to ask for when looking at the certificate. */
    String serverName = "";
    /** The link promises an HTTP header but not its path, so servers that check it hang up. */
    boolean pathMissing;
    /** TLS runs over QUIC instead of TCP. */
    boolean quic;

    private V2rayLink(String type) {
        this.type = type;
    }

    /** "VLESS" for "vless://...", or null when it is no link that this class reads. */
    public static String typeOf(String link) {
        int i = link.indexOf("://");
        if (i < 0) return null;
        switch (link.substring(0, i).toLowerCase(Locale.ROOT)) {
            case "vless":
                return "VLESS";
            case "vmess":
                return "VMess";
            case "trojan":
                return "Trojan";
            case "ss":
                return "Shadowsocks";
            case "hysteria2":
            case "hy2":
                return "Hysteria2";
            case "socks":
            case "socks5":
                return "SOCKS";
            default:
                return null;
        }
    }

    public static V2rayLink parse(String link) throws BadLinkException {
        link = link.trim();
        if (link.startsWith("{")) return json(link);
        String type = typeOf(link);
        if (type == null) throw new BadLinkException("unknown link type");
        V2rayLink l = new V2rayLink(type);
        try {
            l.read(link.substring(link.indexOf("://") + 3));
        } catch (JSONException | IllegalArgumentException e) {
            throw new BadLinkException("malformed " + type + " link: " + e.getMessage());
        }
        if (l.name.isEmpty()) l.name = l.address();
        return l;
    }

    /** A complete Xray configuration; the first outbound is the one that matters. */
    private static V2rayLink json(String text) throws BadLinkException {
        V2rayLink l = new V2rayLink("Xray");
        try {
            l.whole = new JSONObject(text);
            JSONArray outbounds = l.whole.getJSONArray("outbounds");
            for (int i = 0; i < outbounds.length(); i++) {
                JSONObject o = outbounds.getJSONObject(i);
                OldFormat.update(o);
                JSONObject stream = o.optJSONObject("streamSettings");
                JSONObject tls = stream == null ? null : stream.optJSONObject("tlsSettings");
                Object skip = tls == null ? null : tls.remove("allowInsecure");
                if (i > 0) continue;
                l.outbound = o;
                JSONObject s = o.optJSONObject("settings");
                l.host = s == null ? "" : s.optString("address");
                l.port = s == null ? 0 : s.optInt("port");
                if (tls != null) {
                    l.insecure = isTrue(String.valueOf(skip)) && tls.optString("pinnedPeerCertSha256").isEmpty();
                    l.serverName = or(tls.optString("serverName"), l.host);
                    l.quic = stream.optString("network").equals("hysteria");
                }
            }
        } catch (JSONException e) {
            throw new BadLinkException("malformed JSON: " + e.getMessage());
        }
        l.name = or(l.whole.optString("remarks").trim(), l.host.isEmpty() ? "Xray JSON" : l.address());
        return l;
    }

    /** The request that disguises a raw connection as HTTP, or null. */
    JSONObject headerRequest() {
        JSONObject stream = outbound.optJSONObject("streamSettings");
        if (stream == null) return null;
        JSONObject raw = stream.optJSONObject("rawSettings");
        if (raw == null) raw = stream.optJSONObject("tcpSettings");
        JSONObject header = raw == null ? null : raw.optJSONObject("header");
        return header == null ? null : header.optJSONObject("request");
    }

    /** Fills in the path that the link left out. */
    V2rayLink withPath(String path) throws JSONException {
        if (pathMissing && !path.isEmpty()) headerRequest().put("path", new JSONArray().put(path));
        return this;
    }

    public String address() {
        if (port == 0) return host;
        return (host.indexOf(':') >= 0 ? "[" + host + "]" : host) + ":" + port;
    }

    /**
     * Whether a link from a stranger may be tried without asking: what it carries is encrypted,
     * its certificate is checked, and it leads out of the network the phone is in.
     */
    boolean isSafe() {
        if (whole != null || insecure || pathMissing || PRIVATE.matcher(host).matches()) return false;
        JSONObject s = outbound.optJSONObject("settings");
        JSONObject stream = outbound.optJSONObject("streamSettings");
        if (stream != null && !stream.optString("security").isEmpty()) return true;
        switch (type) {
            case "VLESS":
                return !s.optString("encryption").equals("none");
            case "VMess":
                return !s.optString("security").matches("(?i)none|zero");
            case "Shadowsocks":
                return !s.optString("method").matches("none|plain");
            default:
                return false;
        }
    }

    // ---- the parts of a link ----

    private String userInfo = "";
    private String portText = "";
    private Map<String, String> query = new HashMap<>();

    private void read(String rest) throws BadLinkException, JSONException {
        int hash = rest.indexOf('#');
        name = hash < 0 ? "" : decode(rest.substring(hash + 1)).trim();
        if (hash >= 0) rest = rest.substring(0, hash);
        outbound.put("tag", V2rayConfig.PROXY);

        if (type.equals("VMess") && rest.indexOf('@') < 0) {
            vmessJson(rest);
            return;
        }
        int q = rest.indexOf('?');
        if (q >= 0) {
            query = parameters(rest.substring(q + 1));
            rest = rest.substring(0, q);
        }
        if (type.equals("Shadowsocks") && rest.indexOf('@') < 0) rest = base64(strip(rest));
        authority(strip(rest));

        switch (type) {
            case "VLESS": {
                JSONObject s = server().put("id", decode(userInfo)).put("encryption", or(get("encryption"), "none"));
                if (!get("flow").isEmpty()) s.put("flow", get("flow"));
                finish("vless", s, stream(query, "none"));
                break;
            }
            case "VMess":
                finish("vmess", server().put("id", decode(userInfo))
                        .put("security", or(get("encryption"), "auto")), stream(query, "none"));
                break;
            case "Trojan":
                finish("trojan", server().put("password", decode(userInfo)), stream(query, "tls"));
                break;
            case "Shadowsocks":
                shadowsocks();
                break;
            case "SOCKS": {
                JSONObject s = server();
                String[] login = login(userInfo);
                if (login != null) s.put("user", login[0]).put("pass", login[1]);
                finish("socks", s, null);
                break;
            }
            default:
                hysteria();
        }
    }

    private static String strip(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    private void authority(String s) throws BadLinkException {
        int at = s.lastIndexOf('@');
        if (at >= 0) {
            userInfo = s.substring(0, at);
            s = s.substring(at + 1);
        }
        int colon = s.lastIndexOf(':');
        if (s.startsWith("[")) {
            int end = s.indexOf(']');
            if (end < 0) throw new BadLinkException("malformed address");
            host = s.substring(1, end);
            colon = s.indexOf(':', end);
        } else {
            host = colon < 0 ? s : s.substring(0, colon);
        }
        portText = colon < 0 ? "" : s.substring(colon + 1);
        port(portText.isEmpty() && type.equals("Hysteria2") ? "443" : portText.split("[,-]", 2)[0]);
    }

    private void port(String text) throws BadLinkException {
        try {
            port = Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            port = 0;
        }
        if (host.isEmpty() || port < 1 || port > 65535) throw new BadLinkException("address or port is missing");
    }

    private JSONObject server() throws JSONException {
        return new JSONObject().put("address", host).put("port", port);
    }

    private void finish(String protocol, JSONObject settings, JSONObject stream) throws JSONException {
        outbound.put("protocol", protocol).put("settings", settings);
        if (stream != null) outbound.put("streamSettings", stream);
    }

    private String get(String key) {
        return get(query, key);
    }

    private static String get(Map<String, String> q, String key) {
        String v = q.get(key);
        return v == null ? "" : v;
    }

    private static String or(String a, String b) {
        return a.isEmpty() ? b : a;
    }

    private static boolean isTrue(String s) {
        return s.equals("1") || s.equalsIgnoreCase("true");
    }

    static Map<String, String> parameters(String text) {
        Map<String, String> q = new HashMap<>();
        for (String part : text.split("&")) {
            int eq = part.indexOf('=');
            if (eq > 0) q.put(part.substring(0, eq), decode(part.substring(eq + 1)));
        }
        return q;
    }

    /** Percent-decoding that leaves "+" alone. */
    static String decode(String s) {
        try {
            return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError(e);
        } catch (IllegalArgumentException e) {
            // A stray "%" in a name or password.
            return s;
        }
    }

    /** Either alphabet, with or without padding and line breaks. */
    public static String base64(String s) {
        int bits = 0;
        int count = 0;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (char c : s.toCharArray()) {
            int v;
            if (c >= 'A' && c <= 'Z') v = c - 'A';
            else if (c >= 'a' && c <= 'z') v = c - 'a' + 26;
            else if (c >= '0' && c <= '9') v = c - '0' + 52;
            else if (c == '+' || c == '-') v = 62;
            else if (c == '/' || c == '_') v = 63;
            else if (c == '=' || Character.isWhitespace(c)) continue;
            else throw new IllegalArgumentException("not base64");
            bits = bits << 6 | v;
            count += 6;
            if (count >= 8) {
                count -= 8;
                out.write(bits >> count & 0xff);
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    // ---- protocols ----

    /** The older VMess format: base64 of a JSON object. */
    private void vmessJson(String text) throws BadLinkException, JSONException {
        JSONObject o = new JSONObject(base64(text));
        host = o.optString("add").trim();
        port(o.optString("port"));
        name = o.optString("ps").trim();
        String net = or(o.optString("net"), "tcp");
        Map<String, String> q = new HashMap<>();
        q.put("type", net);
        q.put("security", o.optString("tls"));
        q.put("host", o.optString("host"));
        q.put("path", o.optString("path"));
        q.put("sni", o.optString("sni"));
        q.put("alpn", o.optString("alpn"));
        q.put("fp", o.optString("fp"));
        q.put("allowInsecure", or(o.optString("allowInsecure"), o.optString("insecure")));
        // These two have other meanings with some transports.
        q.put("headerType", o.optString("type"));
        q.put("mode", o.optString("type"));
        if (net.equals("grpc")) {
            q.put("serviceName", o.optString("path"));
            q.put("authority", o.optString("host"));
        } else if (net.endsWith("kcp")) {
            q.put("seed", o.optString("path"));
        }
        finish("vmess", server().put("id", o.optString("id").trim())
                .put("security", or(o.optString("scy"), "auto")), stream(q, "none"));
    }

    private void shadowsocks() throws BadLinkException, JSONException {
        if (!get("plugin").isEmpty()) throw new BadLinkException("Shadowsocks plugins are not supported");
        String[] login = login(userInfo);
        if (login == null) throw new BadLinkException("method or password is missing");
        finish("shadowsocks", server().put("method", login[0].toLowerCase(Locale.ROOT)).put("password", login[1]), null);
    }

    /** "a:b", plain or in base64; null when it is neither. */
    private static String[] login(String s) {
        String plain = decode(s);
        if (plain.indexOf(':') < 0) {
            try {
                plain = base64(plain);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        int colon = plain.indexOf(':');
        return colon < 1 ? null : new String[]{plain.substring(0, colon), plain.substring(colon + 1)};
    }

    private void hysteria() throws BadLinkException, JSONException {
        quic = true;
        insecure = isTrue(get("insecure"));
        serverName = or(get("sni"), host);
        JSONObject tls = new JSONObject().put("serverName", serverName).put("alpn", new JSONArray().put("h3"));
        pin(tls, get("pinSHA256"));
        JSONArray masks = new JSONArray();
        if (get("obfs").equals("salamander")) {
            masks.put(mask("salamander", new JSONObject().put("password", get("obfs-password"))));
        } else if (!get("obfs").isEmpty() && !get("obfs").equals("none")) {
            throw new BadLinkException("unknown obfs " + get("obfs"));
        }
        String hop = or(get("mport"), portText.matches("\\d+|") ? "" : portText);
        if (!hop.isEmpty()) {
            masks.put(mask("udphop", new JSONObject().put("mode", "intervalRemote").put("remotePorts", hop)));
        }
        JSONObject stream = new JSONObject().put("network", "hysteria").put("security", "tls")
                .put("tlsSettings", tls)
                .put("hysteriaSettings", new JSONObject().put("version", 2).put("auth", decode(userInfo)));
        if (masks.length() > 0) stream.put("finalmask", new JSONObject().put("udp", masks));
        finish("hysteria", server().put("version", 2), stream);
    }

    private static JSONObject mask(String type, JSONObject settings) throws JSONException {
        return new JSONObject().put("type", type).put("settings", settings);
    }

    private void pin(JSONObject tls, String fingerprint) throws JSONException {
        if (fingerprint.isEmpty()) return;
        tls.put("pinnedPeerCertSha256", fingerprint);
        // The link itself names the certificate; there is nothing to confirm.
        insecure = false;
    }

    // ---- transport and security ----

    private JSONObject stream(Map<String, String> q, String defaultSecurity) throws BadLinkException, JSONException {
        String net = or(get(q, "type"), "tcp").toLowerCase(Locale.ROOT);
        String http = get(q, "host");
        String path = get(q, "path");
        JSONObject s = new JSONObject();
        JSONObject t = new JSONObject();
        switch (net) {
            case "tcp":
            case "raw":
                s.put("network", "raw");
                if (get(q, "headerType").equals("http")) {
                    pathMissing = path.isEmpty();
                    JSONObject headers = new JSONObject().put("Connection", new JSONArray().put("keep-alive"));
                    if (!http.isEmpty()) headers.put("Host", list(http));
                    t.put("header", new JSONObject().put("type", "http").put("request", new JSONObject()
                            .put("version", "1.1").put("method", "GET")
                            .put("path", list(or(path, "/"))).put("headers", headers)));
                    s.put("rawSettings", t);
                }
                break;
            case "ws":
            case "websocket":
                s.put("network", "ws").put("wsSettings", t.put("path", or(path, "/")).put("host", http));
                break;
            case "httpupgrade":
                s.put("network", "httpupgrade")
                        .put("httpupgradeSettings", t.put("path", or(path, "/")).put("host", http));
                break;
            case "xhttp":
            case "splithttp":
                t.put("path", or(path, "/")).put("host", http).put("mode", or(get(q, "mode"), "auto"));
                if (!get(q, "extra").isEmpty()) t.put("extra", new JSONObject(get(q, "extra")));
                s.put("network", "xhttp").put("xhttpSettings", t);
                break;
            case "grpc":
                s.put("network", "grpc").put("grpcSettings", t.put("serviceName", get(q, "serviceName"))
                        .put("authority", get(q, "authority")).put("multiMode", get(q, "mode").equals("multi")));
                break;
            case "kcp":
            case "mkcp":
                s.put("network", "kcp").put("kcpSettings", t);
                s.put("finalmask", OldFormat.kcpMask(get(q, "headerType"), get(q, "seed")));
                break;
            default:
                throw new BadLinkException("transport \"" + net + "\" was removed from Xray or is unknown");
        }
        if (!get(q, "fm").isEmpty()) s.put("finalmask", new JSONObject(get(q, "fm")));

        String security = or(get(q, "security"), defaultSecurity).toLowerCase(Locale.ROOT);
        String sni = get(q, "sni");
        JSONObject x = new JSONObject();
        switch (security) {
            case "none":
                break;
            case "tls":
                serverName = or(or(sni, http.split(",")[0].trim()), host);
                x.put("serverName", serverName);
                if (!get(q, "fp").isEmpty()) x.put("fingerprint", get(q, "fp"));
                if (!get(q, "alpn").isEmpty()) x.put("alpn", list(get(q, "alpn")));
                if (!get(q, "ech").isEmpty()) x.put("echConfigList", get(q, "ech"));
                if (!get(q, "vcn").isEmpty()) x.put("verifyPeerCertByName", get(q, "vcn"));
                insecure = isTrue(get(q, "allowInsecure")) || isTrue(get(q, "insecure"));
                pin(x, get(q, "pcs"));
                s.put("security", "tls").put("tlsSettings", x);
                break;
            case "reality":
                x.put("serverName", or(sni, host)).put("fingerprint", or(get(q, "fp"), "chrome"))
                        .put("publicKey", get(q, "pbk")).put("shortId", get(q, "sid"))
                        .put("spiderX", get(q, "spx"));
                if (!get(q, "pqv").isEmpty()) x.put("mldsa65Verify", get(q, "pqv"));
                s.put("security", "reality").put("realitySettings", x);
                break;
            default:
                throw new BadLinkException("unknown security \"" + security + "\"");
        }
        return s;
    }

    private static JSONArray list(String commaSeparated) {
        JSONArray a = new JSONArray();
        for (String s : commaSeparated.split(",")) a.put(s.trim());
        return a;
    }
}
