package com.tools.myvpnopen.v2ray;

import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.vpn.VpnProtocol;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Some apps leave the path of the HTTP header out of the links they share, and the
 * server then hangs up. Another server of the same service in the list often has it.
 */
public final class HttpPaths {

    private static final class Known {
        final V2rayLink link;
        final String path;

        Known(V2rayLink link, String path) {
            this.link = link;
            this.path = path;
        }
    }

    private final List<Server> servers;
    private List<Known> known;

    public HttpPaths(List<Server> servers) {
        this.servers = servers;
    }

    /** The path to use for a link without one; empty when it needs none or none is known. */
    public synchronized String of(Server server) {
        if (!server.path.isEmpty()) return server.path;
        if (server.protocol != VpnProtocol.V2RAY || server.hermit != null) return "";
        V2rayLink link = parse(server);
        if (link == null || !link.pathMissing) return "";
        if (known == null) collect();
        String best = "";
        int bestRank = 0;
        for (Known k : known) {
            int rank = rank(link, k.link);
            if (rank > bestRank) {
                bestRank = rank;
                best = k.path;
            }
        }
        return best;
    }

    private void collect() {
        known = new ArrayList<>();
        for (Server s : servers) {
            // Its path is a secret; what is found here can be exported.
            if (s.hermit != null) continue;
            V2rayLink l = parse(s);
            if (l == null) continue;
            String path = l.pathMissing ? s.path : headerPath(l);
            if (!path.isEmpty()) known.add(new Known(l, path));
        }
    }

    /** How surely both belong to one service; 0 for strangers. */
    private static int rank(V2rayLink a, V2rayLink b) {
        if (a.host.equalsIgnoreCase(b.host)) return a.port == b.port ? 4 : 3;
        String id = id(a);
        if (!id.isEmpty() && id.equals(id(b))) return 2;
        return a.port == b.port && domain(a.host).equalsIgnoreCase(domain(b.host)) ? 1 : 0;
    }

    private static String id(V2rayLink l) {
        JSONObject s = l.outbound.optJSONObject("settings");
        return s == null ? "" : s.optString("id") + s.optString("password");
    }

    /** "de.example.com" and "pl.example.com" share "example.com"; an IP address has only itself. */
    private static String domain(String host) {
        int dot = host.indexOf('.');
        boolean name = dot > 0 && host.indexOf('.', dot + 1) > 0 && !host.matches("[\\d.]+") && host.indexOf(':') < 0;
        return name ? host.substring(dot + 1) : host;
    }

    private static String headerPath(V2rayLink l) {
        JSONObject request = l.headerRequest();
        if (request == null) return "";
        JSONArray paths = request.optJSONArray("path");
        return paths == null ? request.optString("path") : paths.optString(0);
    }

    private static V2rayLink parse(Server s) {
        if (s.protocol != VpnProtocol.V2RAY) return null;
        try {
            return V2rayLink.parse(s.config);
        } catch (V2rayLink.BadLinkException e) {
            return null;
        }
    }
}
