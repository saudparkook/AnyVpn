package com.tools.myvpnopen.wireguard;

import java.io.UnsupportedEncodingException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** A WireGuard configuration: the text of a .conf file, or of the QR code made from it. */
public final class WgConfig {

    public static final class BadConfigException extends Exception {
        BadConfigException(String message) {
            super(message);
        }
    }

    /** An address with its prefix length. */
    static final class Subnet {
        final InetAddress address;
        final int prefix;

        Subnet(InetAddress address, int prefix) {
            this.address = address;
            this.prefix = prefix;
        }

        /** Android refuses routes that have bits set behind the prefix. */
        InetAddress network() {
            byte[] b = address.getAddress();
            for (int i = prefix; i < b.length * 8; i++) b[i / 8] &= (byte) ~(0x80 >> i % 8);
            try {
                return InetAddress.getByAddress(b);
            } catch (UnknownHostException e) {
                throw new AssertionError(e);
            }
        }

        @Override
        public String toString() {
            return address.getHostAddress() + "/" + prefix;
        }
    }

    static final class Peer {
        String publicKey = "";
        String presharedKey = "";
        String host = "";
        int port;
        int keepalive;
        final List<Subnet> allowed = new ArrayList<>();

        String endpoint() {
            return (host.contains(":") ? "[" + host + "]" : host) + ":" + port;
        }
    }

    static final int DEFAULT_MTU = 1280;
    /**
     * Seconds. Without regular packets nothing would show whether the server is
     * there, and routers on the way would forget the connection.
     */
    static final int DEFAULT_KEEPALIVE = 25;

    private static final Pattern START = Pattern.compile("(?im)^[\\s\uFEFF]*\\[Interface]");
    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
    private static final Pattern IPV6 = Pattern.compile("[0-9a-fA-F:.]*:[0-9a-fA-F:.]*");

    private String privateKey = "";
    final List<Subnet> addresses = new ArrayList<>();
    final List<InetAddress> dns = new ArrayList<>();
    final List<String> searchDomains = new ArrayList<>();
    final List<Peer> peers = new ArrayList<>();
    int mtu = DEFAULT_MTU;

    private WgConfig() {
    }

    public static boolean isConfig(String text) {
        return START.matcher(text).find();
    }

    public static boolean isLink(String text) {
        String s = text.trim().toLowerCase(Locale.ROOT);
        return s.startsWith("wireguard://") || s.startsWith("wg://");
    }

    public static WgConfig parse(String text) throws BadConfigException {
        WgConfig c = new WgConfig();
        Peer peer = null;
        boolean inInterface = false;
        for (String line : text.replace("\uFEFF", "").split("[\\r\\n]+")) {
            int comment = line.indexOf('#');
            line = (comment < 0 ? line : line.substring(0, comment)).trim();
            if (line.isEmpty() || line.startsWith(";")) continue;
            if (line.equalsIgnoreCase("[Interface]")) {
                inInterface = true;
                peer = null;
                continue;
            }
            if (line.equalsIgnoreCase("[Peer]")) {
                inInterface = false;
                peer = new Peer();
                c.peers.add(peer);
                continue;
            }
            int eq = line.indexOf('=');
            if (eq < 0) throw new BadConfigException("a line without \"=\"");
            String key = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(eq + 1).trim();
            if (inInterface) c.interfaceLine(key, value);
            else if (peer != null) peerLine(peer, key, value);
            else throw new BadConfigException("a line outside of [Interface] and [Peer]");
        }
        c.check();
        return c;
    }

    private void interfaceLine(String key, String value) throws BadConfigException {
        switch (key) {
            case "privatekey":
                privateKey = key(value, "PrivateKey");
                break;
            case "address":
                subnets(value, addresses);
                break;
            case "dns":
                for (String s : split(value)) {
                    InetAddress a = ip(s);
                    if (a != null) dns.add(a);
                    else searchDomains.add(s);
                }
                break;
            case "mtu":
                mtu = number(value, "MTU", 576, 65535);
                break;
            case "jc":
            case "jmin":
            case "jmax":
            case "s1":
            case "s2":
            case "s3":
            case "s4":
                // Zero means "as in plain WireGuard".
                if (!value.equals("0")) throw amnezia();
                break;
            case "h1":
            case "h2":
            case "h3":
            case "h4":
                if (!value.equals(key.substring(1))) throw amnezia();
                break;
            case "i1":
            case "i2":
            case "i3":
            case "i4":
            case "i5":
                if (!value.isEmpty()) throw amnezia();
                break;
            default:
                // ListenPort, Table, PostUp, IncludedApplications and so on: not for this app.
        }
    }

    private static BadConfigException amnezia() {
        return new BadConfigException("this is an AmneziaWG configuration; its server does not speak plain WireGuard");
    }

    private static void peerLine(Peer p, String key, String value) throws BadConfigException {
        switch (key) {
            case "publickey":
                p.publicKey = key(value, "PublicKey");
                break;
            case "presharedkey":
                if (!value.isEmpty()) p.presharedKey = key(value, "PresharedKey");
                break;
            case "endpoint":
                endpoint(p, value);
                break;
            case "allowedips":
                subnets(value, p.allowed);
                break;
            case "persistentkeepalive":
                p.keepalive = value.equalsIgnoreCase("off") ? 0 : number(value, "PersistentKeepalive", 0, 65535);
                break;
            default:
        }
    }

    private void check() throws BadConfigException {
        if (privateKey.isEmpty()) throw new BadConfigException("PrivateKey is missing");
        if (addresses.isEmpty()) throw new BadConfigException("Address is missing");
        if (peers.isEmpty()) throw new BadConfigException("there is no [Peer]");
        boolean reachable = false;
        boolean routes = false;
        for (Peer p : peers) {
            if (p.publicKey.isEmpty()) throw new BadConfigException("PublicKey is missing");
            reachable |= !p.host.isEmpty();
            routes |= !p.allowed.isEmpty();
        }
        if (!reachable) throw new BadConfigException("Endpoint is missing");
        if (!routes) throw new BadConfigException("AllowedIPs is missing");
    }

    // ---- values ----

    private static List<String> split(String value) {
        List<String> all = new ArrayList<>();
        for (String s : value.split(",")) if (!s.trim().isEmpty()) all.add(s.trim());
        return all;
    }

    private static int number(String value, String name, int min, int max) throws BadConfigException {
        try {
            int n = Integer.parseInt(value);
            if (n >= min && n <= max) return n;
        } catch (NumberFormatException ignored) {
            // Reported below.
        }
        throw new BadConfigException(name + " is not valid");
    }

    /** Null when the text is not a numeric address; never asks a name server. */
    private static InetAddress ip(String s) {
        if (!IPV4.matcher(s).matches() && !IPV6.matcher(s).matches()) return null;
        try {
            return InetAddress.getByName(s);
        } catch (UnknownHostException e) {
            return null;
        }
    }

    private static void subnets(String value, List<Subnet> to) throws BadConfigException {
        for (String s : split(value)) {
            int slash = s.indexOf('/');
            InetAddress a = ip(slash < 0 ? s : s.substring(0, slash));
            if (a == null) throw new BadConfigException("\"" + s + "\" is not an IP address");
            int bits = a.getAddress().length * 8;
            to.add(new Subnet(a, slash < 0 ? bits : number(s.substring(slash + 1), "\"" + s + "\"", 0, bits)));
        }
    }

    private static void endpoint(Peer p, String value) throws BadConfigException {
        int colon = value.lastIndexOf(':');
        String host = colon < 0 ? "" : value.substring(0, colon);
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        else if (host.contains(":")) host = "";
        if (host.isEmpty()) throw new BadConfigException("Endpoint needs an address and a port");
        p.host = host;
        p.port = number(value.substring(colon + 1), "the port of Endpoint", 1, 65535);
    }

    /** Checks a key of 32 bytes in base64 and returns it in the hexadecimal form of the core. */
    private static String key(String value, String name) throws BadConfigException {
        StringBuilder hex = new StringBuilder();
        int bits = 0;
        int count = 0;
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        for (char ch : value.replace("=", "").replace('-', '+').replace('_', '/').toCharArray()) {
            int v = alphabet.indexOf(ch);
            if (v < 0) throw new BadConfigException(name + " is not valid");
            bits = bits << 6 | v;
            count += 6;
            while (count >= 4) {
                count -= 4;
                hex.append(Character.forDigit(bits >> count & 15, 16));
            }
            bits &= (1 << count) - 1;
        }
        // 43 characters hold 258 bits: 64 digits and two spare bits.
        if (hex.length() != 64) throw new BadConfigException(name + " is not valid");
        return hex.toString();
    }

    // ---- for the app ----

    /** Host and port of the first server. */
    public String address() {
        for (Peer p : peers) if (!p.host.isEmpty()) return p.endpoint();
        return "";
    }

    /** True when everything is meant to go through the tunnel. */
    boolean isFullTunnel() {
        // Some write 0.0.0.0/0 as two halves.
        for (Peer p : peers) for (Subnet s : p.allowed) if (s.prefix <= 1) return true;
        return false;
    }

    /** The settings for the core. */
    String settings(Map<Peer, InetAddress> servers) {
        StringBuilder b = new StringBuilder("private_key=").append(privateKey).append("\nreplace_peers=true\n");
        for (Peer p : peers) {
            b.append("public_key=").append(p.publicKey).append('\n');
            if (!p.presharedKey.isEmpty()) b.append("preshared_key=").append(p.presharedKey).append('\n');
            InetAddress server = servers.get(p);
            if (server != null) {
                String ip = server.getHostAddress();
                b.append("endpoint=").append(server instanceof Inet6Address ? "[" + ip + "]" : ip)
                        .append(':').append(p.port).append('\n');
                b.append("persistent_keepalive_interval=")
                        .append(p.keepalive == 0 ? DEFAULT_KEEPALIVE : p.keepalive).append('\n');
            }
            for (Subnet s : p.allowed) b.append("allowed_ip=").append(s).append('\n');
        }
        return b.toString();
    }

    // ---- links: wireguard://private-key@host:port?publickey=...&address=...#name ----

    /** The name in a link, or empty. */
    public static String linkName(String link) {
        int hash = link.indexOf('#');
        return hash < 0 ? "" : decode(link.substring(hash + 1)).trim();
    }

    /** Turns a link into the text of a .conf file. */
    public static String fromLink(String link) throws BadConfigException {
        String s = link.trim();
        s = s.substring(s.indexOf("://") + 3);
        int hash = s.indexOf('#');
        if (hash >= 0) s = s.substring(0, hash);
        int question = s.indexOf('?');
        Map<String, String> q = new HashMap<>();
        if (question >= 0) {
            for (String part : s.substring(question + 1).split("&")) {
                int eq = part.indexOf('=');
                // A line break would smuggle in other settings.
                if (eq > 0) q.put(part.substring(0, eq).toLowerCase(Locale.ROOT),
                        decode(part.substring(eq + 1)).replaceAll("[\\r\\n#]", ""));
            }
            s = s.substring(0, question);
        }
        int at = s.lastIndexOf('@');
        if (at < 0) throw new BadConfigException("the private key is missing");
        String allowed = first(q, "allowedips", "allowed_ips");
        StringBuilder b = new StringBuilder("[Interface]\n");
        line(b, "PrivateKey", decode(s.substring(0, at)).replaceAll("[\\r\\n#]", ""));
        line(b, "Address", first(q, "address", "ip"));
        line(b, "DNS", first(q, "dns"));
        line(b, "MTU", first(q, "mtu"));
        b.append("\n[Peer]\n");
        line(b, "PublicKey", first(q, "publickey", "public_key"));
        line(b, "PresharedKey", first(q, "presharedkey", "pre_shared_key"));
        line(b, "AllowedIPs", allowed.isEmpty() ? "0.0.0.0/0, ::/0" : allowed);
        line(b, "Endpoint", s.substring(at + 1).replaceAll("/$", ""));
        line(b, "PersistentKeepalive", first(q, "keepalive", "persistentkeepalive"));
        String text = b.toString();
        parse(text);
        return text;
    }

    private static String first(Map<String, String> q, String... names) {
        for (String n : names) {
            String v = q.get(n);
            if (v != null && !v.isEmpty()) return v;
        }
        return "";
    }

    private static void line(StringBuilder b, String key, String value) {
        if (!value.isEmpty()) b.append(key).append(" = ").append(value).append('\n');
    }

    /** Null when a link cannot hold it, because there is more than one server. */
    public static String toLink(String config, String name) {
        WgConfig c;
        try {
            c = parse(config);
        } catch (BadConfigException e) {
            return null;
        }
        if (c.peers.size() != 1) return null;
        Peer p = c.peers.get(0);
        StringBuilder b = new StringBuilder("wireguard://").append(encode(base64(c.privateKey)))
                .append('@').append(p.endpoint()).append("?publickey=").append(encode(base64(p.publicKey)));
        if (!p.presharedKey.isEmpty()) b.append("&presharedkey=").append(encode(base64(p.presharedKey)));
        b.append("&address=").append(encode(join(c.addresses)));
        List<Object> names = new ArrayList<>(c.searchDomains);
        for (int i = c.dns.size() - 1; i >= 0; i--) names.add(0, c.dns.get(i).getHostAddress());
        if (!names.isEmpty()) b.append("&dns=").append(encode(join(names)));
        b.append("&mtu=").append(c.mtu).append("&allowedips=").append(encode(join(p.allowed)));
        if (p.keepalive > 0) b.append("&keepalive=").append(p.keepalive);
        return b.append('#').append(encode(name)).toString();
    }

    private static String join(List<?> items) {
        StringBuilder b = new StringBuilder();
        for (Object o : items) b.append(b.length() == 0 ? "" : ",").append(o);
        return b.toString();
    }

    private static String base64(String hex) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        StringBuilder b = new StringBuilder();
        // Three digits make two characters; the last single digit is padded.
        for (int i = 0; i < 63; i += 3) {
            int v = Integer.parseInt(hex.substring(i, i + 3), 16);
            b.append(alphabet.charAt(v >> 6)).append(alphabet.charAt(v & 63));
        }
        return b.append(alphabet.charAt(Character.digit(hex.charAt(63), 16) << 2)).append('=').toString();
    }

    private static String encode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }

    /** Percent-decoding that leaves "+" alone: keys contain it. */
    private static String decode(String s) {
        try {
            return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError(e);
        } catch (IllegalArgumentException e) {
            return s;
        }
    }
}
