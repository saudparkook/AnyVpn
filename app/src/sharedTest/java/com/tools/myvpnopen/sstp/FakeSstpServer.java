package com.tools.myvpnopen.sstp;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Plays the server side of one SSTP call, strictly enough to notice a client
 * that breaks the protocol. After the login it echoes IP packets.
 */
final class FakeSstpServer {

    static final byte[] ADDRESS = {10, 9, 8, 7};
    static final byte[] DNS = {10, 9, 8, 1};

    final String user;
    final String password;
    boolean pap;
    boolean sha1Only;
    /** Offers EAP first, like Windows does, and an option nobody knows. */
    boolean awkward;
    volatile boolean bindingVerified;
    volatile boolean disconnectSeen;

    private DataInputStream in;
    private OutputStream out;
    private byte[] certificate;
    private final byte[] nonce = new byte[32];
    private byte[] hlak = new byte[32];
    private MsChapV2 chap;
    private final byte[] challenge = new byte[16];

    FakeSstpServer(String user, String password) {
        this.user = user;
        this.password = password;
        Arrays.fill(nonce, (byte) 0x5A);
        Arrays.fill(challenge, (byte) 0x33);
    }

    void serve(InputStream rawIn, OutputStream rawOut, byte[] certificate) throws Exception {
        this.in = new DataInputStream(rawIn);
        this.out = rawOut;
        this.certificate = certificate;

        StringBuilder http = new StringBuilder();
        while (http.indexOf("\r\n\r\n") < 0) http.append((char) in.readUnsignedByte());
        check(http.toString().startsWith("SSTP_DUPLEX_POST /sra_{BA195980-CD49-458b-9E23-C84EE0ADCD75}/ HTTP/1.1\r\n"), "request line");
        check(http.indexOf("Content-Length: 18446744073709551615\r\n") > 0, "content length");
        out.write("HTTP/1.1 200\r\nContent-Length: 18446744073709551615\r\nServer: test\r\n\r\n".getBytes(StandardCharsets.US_ASCII));

        byte[] connect = packet();
        check(Arrays.equals(connect, new byte[]{0x10, 1, 0, 14, 0, 1, 0, 1, 0, 1, 0, 6, 0, 1}), "call connect request");
        ByteBuffer ack = ByteBuffer.allocate(48);
        ack.put((byte) 0x10).put((byte) 1).putShort((short) 48).putShort((short) 2).putShort((short) 1);
        ack.put((byte) 0).put((byte) 4).putShort((short) 40).putInt(sha1Only ? 1 : 3).put(nonce);
        out.write(ack.array());

        if (awkward) lcpRequest(1, new byte[]{3, 4, (byte) 0xC2, 0x27, 13, 3, 6});
        else lcpRequest(1, auth());
        while (true) {
            byte[] p = packet();
            if ((p[1] & 1) != 0) control(p);
            else ppp(Arrays.copyOfRange(p, 4, p.length));
        }
    }

    private byte[] auth() {
        return pap ? new byte[]{1, 4, 5, 0x50, 3, 4, (byte) 0xC0, 0x23}
                : new byte[]{1, 4, 5, 0x50, 3, 5, (byte) 0xC2, 0x23, (byte) 0x81};
    }

    private void control(byte[] p) throws Exception {
        int type = p[5];
        if (type == 4) verifyBinding(p);
        else if (type == 8) out.write(new byte[]{0x10, 1, 0, 8, 0, 9, 0, 0});
        else if (type == 6) {
            disconnectSeen = true;
            out.write(new byte[]{0x10, 1, 0, 8, 0, 7, 0, 0});
        }
    }

    /** Written from the specification, independently of CryptoBinding. */
    private void verifyBinding(byte[] p) throws Exception {
        check(p.length == 112, "call connected length");
        int hash = p[15];
        check(hash == (sha1Only ? 1 : 2), "strongest hash");
        int n = hash == 2 ? 32 : 20;
        check(Arrays.equals(nonce, Arrays.copyOfRange(p, 16, 48)), "nonce");
        byte[] certHash = MessageDigest.getInstance(hash == 2 ? "SHA-256" : "SHA-1").digest(certificate);
        check(Arrays.equals(certHash, Arrays.copyOfRange(p, 48, 48 + n)), "certificate hash");
        int macAt = 48 + 32;
        byte[] mac = Arrays.copyOfRange(p, macAt, macAt + n);
        byte[] zeroed = p.clone();
        Arrays.fill(zeroed, 48 + n, macAt, (byte) 0);
        Arrays.fill(zeroed, macAt, 112, (byte) 0);
        String alg = hash == 2 ? "HmacSHA256" : "HmacSHA1";
        Mac m = Mac.getInstance(alg);
        m.init(new SecretKeySpec(hlak, alg));
        m.update("SSTP inner method derived CMK".getBytes(StandardCharsets.US_ASCII));
        m.update((byte) n);
        m.update((byte) 0);
        byte[] cmk = m.doFinal(new byte[]{1});
        m.init(new SecretKeySpec(cmk, alg));
        check(Arrays.equals(mac, m.doFinal(zeroed)), "compound MAC");
        bindingVerified = true;
    }

    private void ppp(byte[] f) throws Exception {
        check((f[0] & 0xFF) == 0xFF && f[1] == 3, "address and control");
        int protocol = (f[2] & 0xFF) << 8 | f[3] & 0xFF;
        if (protocol == 0x0021) {
            check(bindingVerified, "traffic before the binding");
            // Compressed header: the client must understand it.
            byte[] echo = new byte[1 + f.length - 4];
            echo[0] = 0x21;
            System.arraycopy(f, 4, echo, 1, f.length - 4);
            data(echo);
            return;
        }
        int code = f[4];
        int id = f[5];
        byte[] body = Arrays.copyOfRange(f, 8, f.length);
        if (protocol == 0xC021) {
            if (code == 1) frame(0xC021, 2, id, body);
            else if (code == 4) lcpRequest(2, new byte[]{3, 4, (byte) 0xC2, 0x27});
            else if (code == 3) {
                check(Arrays.equals(body, new byte[]{3, 5, (byte) 0xC2, 0x23, (byte) 0x81}), "asks for MS-CHAPv2");
                lcpRequest(3, auth());
            } else if (code == 2 && !pap) {
                byte[] c = new byte[17];
                c[0] = 16;
                System.arraycopy(challenge, 0, c, 1, 16);
                frame(0xC223, 1, 9, c);
            }
        } else if (protocol == 0xC023) {
            int ul = body[0];
            String u = new String(body, 1, ul, StandardCharsets.UTF_8);
            String p = new String(body, 2 + ul, body[1 + ul], StandardCharsets.UTF_8);
            boolean ok = u.equals(user) && p.equals(password);
            frame(0xC023, ok ? 2 : 3, id, new byte[]{0});
            if (ok) ipcpRequest();
        } else if (protocol == 0xC223) {
            check(id == 9 && body[0] == 49, "chap response");
            chap = new MsChapV2(user, password, challenge, Arrays.copyOfRange(body, 1, 17));
            if (!Arrays.equals(chap.ntResponse, Arrays.copyOfRange(body, 25, 49))) {
                frame(0xC223, 4, 9, "E=691 R=0 C=00 V=3 M=Access denied".getBytes(StandardCharsets.US_ASCII));
                return;
            }
            // The server's receive key is the client's send key.
            hlak = Arrays.copyOf(chap.clientSendKey(), 32);
            System.arraycopy(chap.clientReceiveKey(), 0, hlak, 16, 16);
            frame(0xC223, 3, 9, (chap.authenticatorResponse() + " M=OK").getBytes(StandardCharsets.US_ASCII));
            ipcpRequest();
        } else if (protocol == 0x8021 && code == 1) {
            byte[] want = {3, 6, 10, 9, 8, 7, (byte) 129, 6, 10, 9, 8, 1};
            if (awkward && body.length == 18) frame(0x8021, 4, id, Arrays.copyOfRange(body, 12, 18));
            else if (!awkward && body.length == 18 && body[14] == 0) {
                byte[] nak = Arrays.copyOf(want, 18);
                System.arraycopy(new byte[]{(byte) 131, 6, 8, 8, 8, 8}, 0, nak, 12, 6);
                frame(0x8021, 3, id, nak);
            } else if (awkward && !Arrays.equals(body, want)) frame(0x8021, 3, id, want);
            else frame(0x8021, 2, id, body);
        }
    }

    private void ipcpRequest() throws IOException {
        // CCP, which the client has to turn down without giving up.
        frame(0x80FD, 1, 1, new byte[]{18, 6, 1, 0, 0, 64});
        frame(0x8021, 1, 1, new byte[]{3, 6, 10, 9, 8, 1});
    }

    private void lcpRequest(int id, byte[] options) throws IOException {
        frame(0xC021, 1, id, options);
    }

    private void frame(int protocol, int code, int id, byte[] body) throws IOException {
        ByteBuffer f = ByteBuffer.allocate(8 + body.length);
        f.put((byte) 0xFF).put((byte) 3).putShort((short) protocol).put((byte) code).put((byte) id);
        f.putShort((short) (4 + body.length)).put(body);
        data(f.array());
    }

    private void data(byte[] ppp) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(4 + ppp.length);
        b.put((byte) 0x10).put((byte) 0).putShort((short) (4 + ppp.length)).put(ppp);
        out.write(b.array());
        out.flush();
    }

    private byte[] packet() throws IOException {
        byte[] h = new byte[4];
        in.readFully(h);
        byte[] p = Arrays.copyOf(h, (h[2] & 0x0F) << 8 | h[3] & 0xFF);
        in.readFully(p, 4, p.length - 4);
        return p;
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("client got this wrong: " + what);
    }
}
