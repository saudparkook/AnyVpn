package com.tools.myvpnopen.v2ray;

import com.tools.myvpnopen.wireguard.WgConfig;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Reads what the user pasted and writes the configuration of the Xray core. */
public final class V2rayConfig {

    static final String PROXY = "proxy";
    static final int MTU = 1500;
    private static final int MAX_SERVERS = 2000;

    /** One server found in a text. */
    public static final class Entry {
        public final String name;
        public final String address;
        /** A share link, a whole Xray configuration in JSON, or a WireGuard configuration. */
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
        /** What a subscription calls itself, or empty. */
        String title = "";

        public String title() {
            return title;
        }
    }

    private V2rayConfig() {
    }

    /** Finds servers in links, one per line, in base64 of such lines, or in JSON. */
    public static Found find(String text) {
        Found found = new Found();
        text = text.trim();
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        if (text.isEmpty()) return found;
        if (WgConfig.isConfig(text)) {
            wireGuard(text, "", found);
            return found;
        }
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
            boolean wireGuard = WgConfig.isLink(line);
            if (!wireGuard && V2rayLink.typeOf(line) == null) continue;
            if (found.servers.size() >= MAX_SERVERS) break;
            if (wireGuard) {
                wireGuard(line, WgConfig.linkName(line), found);
                continue;
            }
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
                String config = all.getJSONObject(i).toString();
                V2rayLink l = V2rayLink.parse(config);
                found.servers.add(new Entry(l.name, l.address(), config));
            }
        } catch (JSONException | V2rayLink.BadLinkException e) {
            found.problems.add(e.getMessage());
        }
    }

    /** Whether a configuration from a public list may be tried without asking the user. */
    public static boolean isSafe(String config) {
        try {
            return V2rayLink.typeOf(config) != null && V2rayLink.parse(config).isSafe();
        } catch (V2rayLink.BadLinkException e) {
            return false;
        }
    }

    /** Short name of the kind of server, for the list. */
    public static String kind(String config) {
        String type = V2rayLink.typeOf(config);
        return type == null ? "Xray" : type;
    }

    /**
     * The complete configuration: everything that enters the tunnel leaves through the server.
     *
     * @param pin fingerprint of the certificate the user confirmed, or empty
     */
    static String build(V2rayLink link, String pin) throws JSONException {
        JSONObject proxy = new JSONObject(link.outbound.toString());
        if (link.insecure && !pin.isEmpty()) {
            proxy.getJSONObject("streamSettings").getJSONObject("tlsSettings").put("pinnedPeerCertSha256", pin);
        }
        JSONObject c;
        if (link.whole != null) {
            c = new JSONObject(link.whole.toString());
            c.getJSONArray("outbounds").put(0, proxy);
            tunnelRules(c);
            // Nothing on the phone may listen for other apps, whatever the file says.
            c.remove("api");
            c.remove("metrics");
            c.remove("remarks");
        } else {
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

    /** Rules for the local proxy ports of the file now apply to the tunnel that replaces them. */
    private static void tunnelRules(JSONObject c) throws JSONException {
        JSONObject routing = c.optJSONObject("routing");
        JSONArray rules = routing == null ? null : routing.optJSONArray("rules");
        JSONArray inbounds = c.optJSONArray("inbounds");
        if (rules == null || inbounds == null) return;
        Set<String> ports = new HashSet<>();
        for (int i = 0; i < inbounds.length(); i++) {
            JSONObject in = inbounds.getJSONObject(i);
            // The control port is a "dokodemo-door".
            if (!in.optString("protocol").equals("dokodemo-door")) ports.add(in.optString("tag"));
        }
        for (int i = 0; i < rules.length(); i++) {
            JSONObject rule = rules.getJSONObject(i);
            JSONArray tags = rule.optJSONArray("inboundTag");
            if (tags == null && rule.has("inboundTag")) tags = new JSONArray().put(rule.get("inboundTag"));
            for (int t = 0; tags != null && t < tags.length(); t++) {
                if (ports.contains(tags.getString(t))) {
                    rule.put("inboundTag", new JSONArray().put("tun"));
                    break;
                }
            }
        }
    }

    /** Lists and QR codes may hold WireGuard servers next to the others. */
    private static void wireGuard(String text, String name, Found found) {
        try {
            String config = WgConfig.isConfig(text) ? text : WgConfig.fromLink(text);
            String address = WgConfig.parse(config).address();
            found.servers.add(new Entry(name.isEmpty() ? address : name, address, config));
        } catch (WgConfig.BadConfigException e) {
            found.problems.add(e.getMessage());
        }
    }
}
