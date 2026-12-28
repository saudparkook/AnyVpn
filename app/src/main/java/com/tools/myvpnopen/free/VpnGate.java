package com.tools.myvpnopen.free;

import com.tools.myvpnopen.v2ray.V2rayLink;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** Servers of volunteers, listed by the University of Tsukuba. Each one speaks SSTP and OpenVPN on the same port. */
public final class VpnGate {

    public static final String LIST = "https://www.vpngate.net/api/iphone/";
    /** Published by VPN Gate, the same for everyone. */
    public static final String LOGIN = "vpn";

    private static final int TIMEOUT_MS = 6_000;
    private static final Pattern REMOTE = Pattern.compile("(?m)^\\s*remote\\s+(\\S+)\\s+(\\d{1,5})\\s*$");
    private static final Pattern TCP = Pattern.compile("(?m)^\\s*proto\\s+tcp\\S*\\s*$");

    public static final class Entry {
        public final String country;
        public final String host;
        public final String ip;
        public final int port;
        /** The OpenVPN profile. */
        public final String profile;

        Entry(String country, String host, String ip, int port, String profile) {
            this.country = country;
            this.host = host;
            this.ip = ip;
            this.port = port;
            this.profile = profile;
        }
    }

    private VpnGate() {
    }

    /** The best servers first. Those that only use UDP are left out: they cannot be tried beforehand. */
    public static List<Entry> parse(String csv) {
        List<Entry> all = new ArrayList<>();
        for (String line : csv.split("[\\r\\n]+")) {
            // HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,...,OpenVPN_ConfigData_Base64
            String[] f = line.split(",", 8);
            if (line.startsWith("*") || line.startsWith("#") || f.length < 8 || !f[0].matches("[\\w-]+")) continue;
            String profile;
            try {
                profile = V2rayLink.base64(line.substring(line.lastIndexOf(',') + 1));
            } catch (IllegalArgumentException e) {
                continue;
            }
            Matcher remote = REMOTE.matcher(profile);
            if (!TCP.matcher(profile).find() || !remote.find()) continue;
            int port = Integer.parseInt(remote.group(2));
            if (port < 1 || port > 65535) continue;
            all.add(new Entry(f[5].trim(), f[0] + ".opengw.net", remote.group(1), port, profile));
        }
        return all;
    }

    /** Whether an SSTP server with a valid certificate answers. */
    public static boolean speaksSstp(Entry e) {
        try (Socket raw = open(e.host, e.port);
             SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                     .createSocket(raw, e.host, e.port, true)) {
            SSLParameters p = tls.getSSLParameters();
            // The handshake fails unless the certificate is for this host.
            p.setEndpointIdentificationAlgorithm("HTTPS");
            tls.setSSLParameters(p);
            tls.startHandshake();
            tls.getOutputStream().write(("SSTP_DUPLEX_POST /sra_{BA195980-CD49-458b-9E23-C84EE0ADCD75}/ HTTP/1.1\r\n"
                    + "Host: " + e.host + "\r\nContent-Length: 18446744073709551615\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            byte[] answer = read(tls.getInputStream(), 12);
            return new String(answer, StandardCharsets.US_ASCII).matches("HTTP/1\\.\\d 200");
        } catch (IOException | RuntimeException x) {
            return false;
        }
    }

    /** Whether an OpenVPN server answers the first packet of a session. */
    public static boolean speaksOpenVpn(Entry e) {
        try (Socket s = open(e.ip, e.port)) {
            s.getOutputStream().write(hello());
            // Length, then P_CONTROL_HARD_RESET_SERVER_V2.
            return (read(s.getInputStream(), 3)[2] & 0xff) >> 3 == 8;
        } catch (IOException | RuntimeException x) {
            return false;
        }
    }

    /** P_CONTROL_HARD_RESET_CLIENT_V2 with a random session id, nothing to acknowledge, packet 0. */
    static byte[] hello() {
        byte[] id = new byte[8];
        new SecureRandom().nextBytes(id);
        byte[] p = new byte[16];
        p[1] = 14;
        p[2] = 7 << 3;
        System.arraycopy(id, 0, p, 3, id.length);
        return p;
    }

    private static Socket open(String host, int port) throws IOException {
        Socket s = new Socket();
        try {
            s.setSoTimeout(TIMEOUT_MS);
            s.connect(new InetSocketAddress(host, port), TIMEOUT_MS);
            return s;
        } catch (IOException | RuntimeException e) {
            s.close();
            throw e;
        }
    }

    private static byte[] read(InputStream in, int length) throws IOException {
        byte[] b = new byte[length];
        for (int at = 0; at < length; ) {
            int n = in.read(b, at, length - at);
            if (n < 0) throw new IOException("closed");
            at += n;
        }
        return b;
    }
}
