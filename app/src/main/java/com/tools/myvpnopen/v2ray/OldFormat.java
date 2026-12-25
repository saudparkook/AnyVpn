package com.tools.myvpnopen.v2ray;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Rewrites outbounds in the format that most apps and panels still export.
 * Current Xray cores refuse or silently ignore these settings.
 */
final class OldFormat {

    private OldFormat() {
    }

    static void update(JSONObject outbound) throws JSONException {
        JSONObject settings = outbound.optJSONObject("settings");
        if (settings != null) {
            flatten(settings, "vnext");
            // Only a list of proxies; the "servers" of other protocols mean something else.
            switch (outbound.optString("protocol")) {
                case "trojan":
                case "shadowsocks":
                case "socks":
                case "http":
                    flatten(settings, "servers");
                    break;
                default:
            }
        }
        // The core only warns about it, also when it is switched off.
        outbound.remove("mux");

        JSONObject via = outbound.optJSONObject("proxySettings");
        outbound.remove("proxySettings");
        JSONObject stream = outbound.optJSONObject("streamSettings");
        if (via != null && !via.optString("tag").isEmpty()) {
            if (stream == null) outbound.put("streamSettings", stream = new JSONObject());
            JSONObject socket = stream.optJSONObject("sockopt");
            if (socket == null) stream.put("sockopt", socket = new JSONObject());
            socket.put("dialerProxy", via.getString("tag"));
        }
        if (stream != null) kcp(stream);
    }

    /** {"vnext": [{"address", "port", "users": [{"id"}]}]} becomes {"address", "port", "id"}. */
    private static void flatten(JSONObject settings, String list) throws JSONException {
        JSONArray servers = settings.optJSONArray(list);
        if (servers == null) return;
        settings.remove(list);
        if (servers.length() == 0) return;
        JSONObject server = servers.getJSONObject(0);
        JSONArray users = server.optJSONArray("users");
        copy(server, settings);
        settings.remove("users");
        if (users != null && users.length() > 0) copy(users.getJSONObject(0), settings);
    }

    private static void copy(JSONObject from, JSONObject to) throws JSONException {
        JSONArray names = from.names();
        for (int i = 0; names != null && i < names.length(); i++) {
            to.put(names.getString(i), from.get(names.getString(i)));
        }
    }

    /** Header and seed of mKCP became masks. */
    private static void kcp(JSONObject stream) throws JSONException {
        String network = stream.optString("network");
        JSONObject kcp = stream.optJSONObject("kcpSettings");
        if (!network.endsWith("kcp") || stream.has("finalmask")) return;
        JSONObject header = kcp == null ? null : kcp.optJSONObject("header");
        String seed = kcp == null ? "" : kcp.optString("seed");
        if (kcp != null) {
            kcp.remove("header");
            kcp.remove("seed");
        }
        stream.put("finalmask", kcpMask(header == null ? "" : header.optString("type"), seed));
    }

    static JSONObject kcpMask(String header, String seed) throws JSONException {
        JSONArray masks = new JSONArray();
        if (!header.isEmpty() && !header.equals("none")) {
            if (header.equals("wechat-video")) header = "wechat";
            masks.put(new JSONObject().put("type", "mkcp-legacy")
                    .put("settings", new JSONObject().put("header", header)));
        }
        masks.put(new JSONObject().put("type", "mkcp-legacy")
                .put("settings", new JSONObject().put("value", seed)));
        return new JSONObject().put("udp", masks);
    }

    /** What {@link #kcpMask} was made from, or null when the masks are something else. */
    static String[] kcpHeaderAndSeed(JSONObject stream) throws JSONException {
        JSONObject masks = stream.optJSONObject("finalmask");
        JSONArray udp = masks == null ? null : masks.optJSONArray("udp");
        if (udp == null || masks.length() != 1) return null;
        String[] found = {"", ""};
        for (int i = 0; i < udp.length(); i++) {
            JSONObject m = udp.getJSONObject(i);
            JSONObject s = m.optJSONObject("settings");
            if (!m.optString("type").equals("mkcp-legacy") || s == null) return null;
            if (!s.optString("header").isEmpty()) found[0] = s.getString("header");
            else found[1] = s.optString("value");
        }
        if (found[0].equals("wechat")) found[0] = "wechat-video";
        return found;
    }

    /** The reverse of {@link #update}, for apps with an older core. */
    static void restore(JSONObject outbound) throws JSONException {
        JSONObject s = outbound.getJSONObject("settings");
        String protocol = outbound.getString("protocol");
        JSONObject server = new JSONObject();
        JSONObject user = new JSONObject();
        JSONArray names = s.names();
        boolean login = protocol.equals("vless") || protocol.equals("vmess") || protocol.equals("socks");
        for (int i = 0; names != null && i < names.length(); i++) {
            String n = names.getString(i);
            (login && !n.equals("address") && !n.equals("port") ? user : server).put(n, s.get(n));
        }
        if (user.length() > 0) server.put("users", new JSONArray().put(user));
        switch (protocol) {
            case "vless":
            case "vmess":
                outbound.put("settings", new JSONObject().put("vnext", new JSONArray().put(server)));
                break;
            case "trojan":
            case "shadowsocks":
            case "socks":
                outbound.put("settings", new JSONObject().put("servers", new JSONArray().put(server)));
                break;
            default:
        }
        JSONObject stream = outbound.optJSONObject("streamSettings");
        if (stream == null) return;
        if (stream.optString("network").equals("raw")) stream.put("network", "tcp");
        if (stream.has("rawSettings")) stream.put("tcpSettings", stream.remove("rawSettings"));
        String[] kcp = stream.optString("network").equals("kcp") ? kcpHeaderAndSeed(stream) : null;
        if (kcp != null) {
            stream.remove("finalmask");
            stream.put("kcpSettings", new JSONObject().put("seed", kcp[1])
                    .put("header", new JSONObject().put("type", kcp[0].isEmpty() ? "none" : kcp[0])));
        }
    }
}
