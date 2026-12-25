package com.tools.myvpnopen.v2ray;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Reads what the user pasted and writes the configuration of the Xray core. */
public final class V2rayConfig {

    static final String PROXY = "proxy";
    static final int MTU = 1500;
    private static final int MAX_SERVERS = 2000;

    /** One server found in a text. */
    public static final class Entry {
        public final String name;
        public final String address;
        /** A share link, or a whole Xray configuration in JSON. */
        public final String config;

        Entry(String name, String address, String config) {
            this.name = name;
            this.address = address;
            this.config = config;
        }
    }

    public static final class Found {
        public final List<Entry> servers = new ArrayList<>();
        /** Links that look like servers but cannot be used, with the reason. */
        public final List<String> problems = new ArrayList<>();
    }

    private V2rayConfig() {
    }

    /** Finds servers in links, one per line, in base64 of such lines, or in JSON. */
    public static Found find(String text) {
        Found found = new Found();
        text = text.trim();
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        if (text.isEmpty()) return found;
        if (text.startsWith("{") || text.startsWith("[")) {
            json(text, found);
            return found;
        }
        if (!text.contains("://")) {
            try {
                text = V2rayLink.base64(text);
            } catch (IllegalArgumentException e) {
                return found;
            }
        }
        for (String line : text.split("\\s*[\\r\\n]+\\s*")) {
            line = line.trim();
            if (V2rayLink.typeOf(line) == null) continue;
            if (found.servers.size() >= MAX_SERVERS) break;
            try {
                V2rayLink l = V2rayLink.parse(line);
                found.servers.add(new Entry(l.name, l.address(), line));
            } catch (V2rayLink.BadLinkException e) {
                found.problems.add(e.getMessage());
            }
        }
        return found;
    }

    private static void json(String text, Found found) {
        try {
            JSONArray all = text.startsWith("[") ? new JSONArray(text) : new JSONArray().put(new JSONObject(text));
            for (int i = 0; i < all.length() && i < MAX_SERVERS; i++) {
                JSONObject o = all.getJSONObject(i);
                JSONObject first = o.getJSONArray("outbounds").getJSONObject(0);
                JSONObject s = first.optJSONObject("settings");
                String address = s == null ? "" : s.optString("address");
                String name = o.optString("remarks");
                if (name.isEmpty()) name = address.isEmpty() ? "Xray JSON" : address;
                found.servers.add(new Entry(name, address, o.toString()));
            }
        } catch (JSONException e) {
            found.problems.add(e.getMessage());
        }
    }

    /** Short name of the kind of server, for the list. */
    public static String kind(String config) {
        String type = V2rayLink.typeOf(config);
        return type == null ? "Xray" : type;
    }

    static boolean isJson(String config) {
        return config.startsWith("{");
    }

    /**
     * The complete configuration: everything that enters the tunnel leaves through the server.
     *
     * @param link parsed config, or null when config is JSON
     * @param pin  fingerprint of the certificate the user confirmed, or empty
     */
    static String build(String config, V2rayLink link, String pin) throws JSONException {
        JSONObject c;
        if (link == null) {
            c = new JSONObject(config);
            // Nothing on the phone may listen for other apps, whatever the file says.
            c.remove("api");
            c.remove("metrics");
            c.remove("remarks");
        } else {
            JSONObject proxy = new JSONObject(link.outbound.toString());
            if (link.insecure && !pin.isEmpty()) {
                proxy.getJSONObject("streamSettings").getJSONObject("tlsSettings").put("pinnedPeerCertSha256", pin);
            }
            c = new JSONObject().put("outbounds", new JSONArray().put(proxy)
                    .put(new JSONObject().put("tag", "dns-out").put("protocol", "dns")));
            // DNS over HTTPS inside the tunnel also works with servers that do not carry UDP.
            c.put("dns", new JSONObject().put("queryStrategy", "UseIPv4").put("servers", new JSONArray()
                    .put("https://1.1.1.1/dns-query").put("https://8.8.8.8/dns-query")));
            c.put("routing", new JSONObject().put("domainStrategy", "AsIs").put("rules", new JSONArray()
                    .put(new JSONObject().put("type", "field").put("inboundTag", new JSONArray().put("tun"))
                            .put("port", "53").put("outboundTag", "dns-out"))));
        }
        c.put("log", new JSONObject().put("loglevel", "warning"));
        c.put("stats", new JSONObject());
        JSONObject policy = c.optJSONObject("policy");
        if (policy == null) policy = new JSONObject();
        c.put("policy", policy.put("system", new JSONObject()
                .put("statsOutboundUplink", true).put("statsOutboundDownlink", true)));
        c.put("inbounds", new JSONArray().put(new JSONObject()
                .put("tag", "tun").put("protocol", "tun")
                .put("settings", new JSONObject().put("name", "tun0").put("mtu", MTU))
                .put("sniffing", new JSONObject().put("enabled", true).put("routeOnly", true)
                        .put("destOverride", new JSONArray().put("http").put("tls").put("quic")))));
        return c.toString();
    }
}
