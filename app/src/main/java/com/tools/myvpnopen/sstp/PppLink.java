package com.tools.myvpnopen.sstp;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The client side of PPP: LCP (RFC 1661), PAP (RFC 1334) or MS-CHAPv2, and
 * IPCP (RFC 1332, 1877). Frames carry no HDLC framing, as SSTP requires.
 */
final class PppLink {

    interface Listener {
        void sendFrame(byte[] frame) throws IOException;

        /** @param hlak key material for the crypto binding, 32 bytes */
        void onAuthenticated(byte[] hlak) throws IOException;

        void onNetworkUp(InetAddress address, List<InetAddress> dns, int mru) throws IOException;

        void onIpPacket(byte[] buffer, int offset, int length) throws IOException;

        void log(String line);
    }

    static final int LCP = 0xC021;
    static final int PAP = 0xC023;
    static final int CHAP = 0xC223;
    static final int IPCP = 0x8021;
    static final int IP = 0x0021;

    private static final int CONF_REQ = 1;
    private static final int CONF_ACK = 2;
    private static final int CONF_NAK = 3;
    private static final int CONF_REJ = 4;
    private static final int TERM_REQ = 5;
    private static final int TERM_ACK = 6;
    private static final int CODE_REJ = 7;
    private static final int PROTO_REJ = 8;
    private static final int ECHO_REQ = 9;
    private static final int ECHO_REPLY = 10;
    private static final int DISCARD = 11;

    private static final int OPT_MRU = 1;
    private static final int OPT_ACCM = 2;
    private static final int OPT_AUTH = 3;
    private static final int OPT_MAGIC = 5;
    private static final int OPT_PFC = 7;
    private static final int OPT_ACFC = 8;
    private static final int OPT_IP = 3;
    private static final int OPT_DNS1 = 129;
    private static final int OPT_DNS2 = 131;

    private static final int DEFAULT_MRU = 1500;
    private static final int RESEND_TICKS = 3;

    /** One of the two negotiations: our request, and the peer's. */
    private static final class Negotiation {
        final int protocol;
        final Map<Integer, byte[]> wanted = new LinkedHashMap<>();
        int id;
        int ticks;
        boolean started;
        boolean ackedByPeer;
        boolean ackedByUs;

        Negotiation(int protocol) {
            this.protocol = protocol;
        }

        boolean open() {
            return ackedByPeer && ackedByUs;
        }
    }

    private final String user;
    private final String password;
    private final Listener listener;
    private final SecureRandom random = new SecureRandom();

    private final Negotiation lcp = new Negotiation(LCP);
    private final Negotiation ipcp = new Negotiation(IPCP);
    private int auth;
    private int peerMru = DEFAULT_MRU;
    private boolean authenticated;
    private boolean papSent;
    private boolean up;
    private MsChapV2 chap;
    private int rejectId;

    PppLink(String user, String password, Listener listener) {
        this.user = user;
        this.password = password;
        this.listener = listener;
    }

    synchronized void start() throws IOException {
        byte[] magic = new byte[4];
        random.nextBytes(magic);
        lcp.wanted.put(OPT_MAGIC, magic);
        request(lcp);
    }

    /** Called once a second: repeats requests that got no answer. */
    synchronized void tick() throws IOException {
        for (Negotiation n : new Negotiation[]{lcp, ipcp}) {
            if (n.started && !n.ackedByPeer && ++n.ticks >= RESEND_TICKS) request(n);
        }
    }

    synchronized void receive(byte[] b, int off, int len) throws IOException {
        int end = off + len;
        // Address, control and the first protocol byte may be compressed away.
        if (len >= 2 && (b[off] & 0xFF) == 0xFF && b[off + 1] == 3) off += 2;
        if (off >= end) return;
        int protocol = b[off++] & 0xFF;
        if ((protocol & 1) == 0) {
            if (off >= end) return;
            protocol = protocol << 8 | b[off++] & 0xFF;
        }
        if (protocol == IP) {
            if (up) listener.onIpPacket(b, off, end - off);
            return;
        }
        if (end - off < 4) return;
        int code = b[off] & 0xFF;
        int id = b[off + 1] & 0xFF;
        int size = (b[off + 2] & 0xFF) << 8 | b[off + 3] & 0xFF;
        if (size < 4 || size > end - off) return;
        byte[] data = Arrays.copyOfRange(b, off + 4, off + size);
        switch (protocol) {
            case LCP:
                control(lcp, code, id, data);
                break;
            case IPCP:
                // Before the login this belongs to nobody we know.
                if (authenticated) control(ipcp, code, id, data);
                break;
            case PAP:
                pap(code, data);
                break;
            case CHAP:
                chap(code, id, data);
                break;
            default:
                // IPv6, compression, ...: tell the server not to wait for it.
                if (lcp.open()) {
                    ByteBuffer rej = ByteBuffer.allocate(2 + size);
                    rej.putShort((short) protocol).put(b, off, size);
                    send(LCP, PROTO_REJ, ++rejectId, rej.array());
                }
        }
    }

    // ---- option negotiation ----

    private void request(Negotiation n) throws IOException {
        n.started = true;
        n.ticks = 0;
        n.id = n.id + 1 & 0xFF;
        send(n.protocol, CONF_REQ, n.id, encode(n.wanted));
    }

    private void control(Negotiation n, int code, int id, byte[] data) throws IOException {
        switch (code) {
            case CONF_REQ:
                answer(n, id, data);
                break;
            case CONF_ACK:
                if (id == n.id) n.ackedByPeer = true;
                break;
            case CONF_NAK:
            case CONF_REJ:
                if (id != n.id || n.ackedByPeer) break;
                for (Map.Entry<Integer, byte[]> o : decode(data).entrySet()) {
                    if (code == CONF_REJ) n.wanted.remove(o.getKey());
                    else if (n.wanted.containsKey(o.getKey())) n.wanted.put(o.getKey(), o.getValue());
                }
                if (n == ipcp && !n.wanted.containsKey(OPT_IP)) {
                    throw new SstpException("server gives out no IP address");
                }
                request(n);
                break;
            case TERM_REQ:
                send(n.protocol, TERM_ACK, id, new byte[0]);
                throw new IOException("server ended the PPP session");
            case ECHO_REQ:
                if (n == lcp && lcp.open()) {
                    byte[] reply = data.length < 4 ? new byte[4] : data.clone();
                    byte[] magic = lcp.wanted.get(OPT_MAGIC);
                    System.arraycopy(magic == null ? new byte[4] : magic, 0, reply, 0, 4);
                    send(LCP, ECHO_REPLY, id, reply);
                }
                break;
            case PROTO_REJ:
                if (data.length >= 2 && ((data[0] & 0xFF) << 8 | data[1] & 0xFF) == IPCP) {
                    throw new SstpException("server does not support IPv4");
                }
                break;
            case TERM_ACK:
            case CODE_REJ:
            case ECHO_REPLY:
            case DISCARD:
                break;
            default: {
                ByteBuffer rej = ByteBuffer.allocate(4 + data.length);
                rej.put((byte) code).put((byte) id).putShort((short) (4 + data.length)).put(data);
                send(n.protocol, CODE_REJ, ++rejectId, rej.array());
            }
        }
        advance();
    }

    private void answer(Negotiation n, int id, byte[] data) throws IOException {
        Map<Integer, byte[]> rejected = new LinkedHashMap<>();
        Map<Integer, byte[]> better = new LinkedHashMap<>();
        int newAuth = 0;
        int newMru = DEFAULT_MRU;
        for (Map.Entry<Integer, byte[]> o : decode(data).entrySet()) {
            int type = o.getKey();
            byte[] v = o.getValue();
            if (n == ipcp) {
                if (type != OPT_IP || v.length != 4) rejected.put(type, v);
            } else if (type == OPT_AUTH && v.length >= 2) {
                int p = (v[0] & 0xFF) << 8 | v[1] & 0xFF;
                if (p == PAP || p == CHAP && v.length == 3 && (v[2] & 0xFF) == 0x81) newAuth = p;
                else better.put(type, new byte[]{(byte) (CHAP >> 8), (byte) CHAP, (byte) 0x81});
            } else if (type == OPT_MRU && v.length == 2) {
                newMru = (v[0] & 0xFF) << 8 | v[1] & 0xFF;
            } else if (type != OPT_ACCM && type != OPT_MAGIC && type != OPT_PFC && type != OPT_ACFC) {
                rejected.put(type, v);
            }
        }
        if (!rejected.isEmpty()) {
            send(n.protocol, CONF_REJ, id, encode(rejected));
        } else if (!better.isEmpty()) {
            send(n.protocol, CONF_NAK, id, encode(better));
        } else {
            if (n == lcp) {
                auth = newAuth;
                peerMru = newMru;
            }
            n.ackedByUs = true;
            send(n.protocol, CONF_ACK, id, data);
        }
    }

    /** Moves on to the next phase as soon as the current one is complete. */
    private void advance() throws IOException {
        if (!lcp.open()) return;
        if (!authenticated) {
            if (auth == 0) {
                loggedIn(new byte[32]);
            } else if (auth == PAP && !papSent) {
                papSent = true;
                byte[] u = user.getBytes(StandardCharsets.UTF_8);
                byte[] p = password.getBytes(StandardCharsets.UTF_8);
                if (u.length > 255 || p.length > 255) throw new SstpException("user name or password is too long");
                ByteBuffer d = ByteBuffer.allocate(2 + u.length + p.length);
                d.put((byte) u.length).put(u).put((byte) p.length).put(p);
                send(PAP, 1, 1, d.array());
            }
        } else if (ipcp.open() && !up) {
            up = true;
            List<InetAddress> dns = new ArrayList<>();
            for (int o : new int[]{OPT_DNS1, OPT_DNS2}) {
                byte[] a = ipcp.wanted.get(o);
                if (a != null && !Arrays.equals(a, new byte[4])) dns.add(InetAddress.getByAddress(a));
            }
            byte[] ip = ipcp.wanted.get(OPT_IP);
            if (ip == null || ip.length != 4 || Arrays.equals(ip, new byte[4])) {
                throw new SstpException("server gave out no IP address");
            }
            listener.onNetworkUp(InetAddress.getByAddress(ip), dns, peerMru);
        }
    }

    // ---- authentication ----

    private void loggedIn(byte[] hlak) throws IOException {
        authenticated = true;
        // The server ignores network traffic until it has seen the binding.
        listener.onAuthenticated(hlak);
        ipcp.wanted.put(OPT_IP, new byte[4]);
        ipcp.wanted.put(OPT_DNS1, new byte[4]);
        ipcp.wanted.put(OPT_DNS2, new byte[4]);
        request(ipcp);
    }

    private void pap(int code, byte[] data) throws IOException {
        if (authenticated || !papSent) return;
        if (code == 2) {
            loggedIn(new byte[32]);
        } else if (code == 3) {
            String text = data.length > 1 ? new String(data, 1, data.length - 1, StandardCharsets.UTF_8) : "";
            throw new SstpException("AUTH_FAILED: " + text);
        }
    }

    private void chap(int code, int id, byte[] data) throws IOException {
        if (auth != CHAP || !lcp.open()) return;
        try {
            if (code == 1) {
                if (data.length < 17 || data[0] != 16) throw new SstpException("bad MS-CHAPv2 challenge");
                byte[] peer = new byte[16];
                random.nextBytes(peer);
                chap = new MsChapV2(user, password, Arrays.copyOfRange(data, 1, 17), peer);
                byte[] name = user.getBytes(StandardCharsets.UTF_8);
                ByteBuffer r = ByteBuffer.allocate(50 + name.length);
                r.put((byte) 49).put(peer).put(new byte[8]).put(chap.ntResponse).put((byte) 0).put(name);
                send(CHAP, 2, id, r.array());
            } else if (code == 3 && chap != null) {
                String text = new String(data, StandardCharsets.UTF_8);
                if (!text.startsWith(chap.authenticatorResponse())) {
                    throw new SstpException("the server could not prove that it knows the password");
                }
                if (authenticated) return;
                byte[] hlak = Arrays.copyOf(chap.clientSendKey(), 32);
                System.arraycopy(chap.clientReceiveKey(), 0, hlak, 16, 16);
                loggedIn(hlak);
            } else if (code == 4) {
                throw new SstpException(describeFailure(new String(data, StandardCharsets.UTF_8)));
            }
        } catch (GeneralSecurityException e) {
            throw new SstpException("MS-CHAPv2: " + e);
        }
    }

    /** RFC 2759 section 6: "E=691 R=0 C=... V=3 M=text". */
    static String describeFailure(String text) {
        for (String field : text.split(" ")) {
            switch (field) {
                case "E=646":
                    return "Login is not allowed at this time of day (646)";
                case "E=647":
                    return "The account is disabled (647)";
                case "E=648":
                    return "The password has expired (648)";
                case "E=649":
                    return "The account has no dial-in permission (649)";
                default:
            }
        }
        return "AUTH_FAILED: " + text;
    }

    // ---- encoding ----

    private void send(int protocol, int code, int id, byte[] data) throws IOException {
        ByteBuffer f = ByteBuffer.allocate(8 + data.length);
        f.put((byte) 0xFF).put((byte) 3).putShort((short) protocol);
        f.put((byte) code).put((byte) id).putShort((short) (4 + data.length)).put(data);
        listener.sendFrame(f.array());
    }

    private static byte[] encode(Map<Integer, byte[]> options) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Map.Entry<Integer, byte[]> o : options.entrySet()) {
            out.write(o.getKey());
            out.write(2 + o.getValue().length);
            out.write(o.getValue(), 0, o.getValue().length);
        }
        return out.toByteArray();
    }

    private static Map<Integer, byte[]> decode(byte[] data) throws SstpException {
        Map<Integer, byte[]> out = new LinkedHashMap<>();
        for (int i = 0; i < data.length; ) {
            int size = i + 1 < data.length ? data[i + 1] & 0xFF : 0;
            if (size < 2 || i + size > data.length) throw new SstpException("malformed PPP option");
            out.put(data[i] & 0xFF, Arrays.copyOfRange(data, i + 2, i + size));
            i += size;
        }
        return out;
    }
}
