package com.tools.myvpnopen.sstp;

/** "host", "host:port" or "[ipv6]:port", with 443 as the default port. */
public final class SstpAddress {

    public static final int DEFAULT_PORT = 443;

    public final String host;
    public final int port;

    private SstpAddress(String host, int port) {
        this.host = host;
        this.port = port;
    }

    /** Null when the text is not an address. */
    public static SstpAddress parse(String text) {
        String s = text.trim();
        if (s.regionMatches(true, 0, "https://", 0, 8)) s = s.substring(8);
        if (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        String port = String.valueOf(DEFAULT_PORT);
        if (s.startsWith("[")) {
            int end = s.indexOf(']');
            if (end < 0) return null;
            String rest = s.substring(end + 1);
            if (rest.startsWith(":")) port = rest.substring(1);
            else if (!rest.isEmpty()) return null;
            s = s.substring(1, end);
        } else {
            int colon = s.indexOf(':');
            // More than one colon without brackets is a bare IPv6 address.
            if (colon >= 0 && colon == s.lastIndexOf(':')) {
                port = s.substring(colon + 1);
                s = s.substring(0, colon);
            }
        }
        if (!s.matches("[\\p{L}\\p{N}._:%-]+")) return null;
        int p = parsePort(port);
        return p == 0 ? null : new SstpAddress(s, p);
    }

    /** 0 when the text is not a port. */
    public static int parsePort(String text) {
        try {
            int p = Integer.parseInt(text.trim());
            return p > 0 && p < 65536 ? p : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** A port pasted along with the address wins over the separate one. */
    public SstpAddress withPort(int separatePort) {
        return port == DEFAULT_PORT ? new SstpAddress(host, separatePort) : this;
    }

    @Override
    public String toString() {
        return (host.indexOf(':') >= 0 ? "[" + host + "]" : host) + (port == DEFAULT_PORT ? "" : ":" + port);
    }
}
