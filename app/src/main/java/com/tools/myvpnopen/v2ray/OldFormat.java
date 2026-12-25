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
}
