package com.tools.myvpnopen.sstp;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * One SSTP connection ([MS-SSTP]) over an established TLS stream. Knows nothing
 * about Android, so that it can be tested against a server in the same process.
 */
final class SstpSession implements PppLink.Listener {

    interface Listener {
        void onNetworkUp(InetAddress address, List<InetAddress> dns, int mru) throws IOException;

        void onIpPacket(byte[] buffer, int offset, int length) throws IOException;

        void log(String line);
    }

    static final int CALL_CONNECT_REQUEST = 1;
    static final int CALL_CONNECT_ACK = 2;
    static final int CALL_CONNECT_NAK = 3;
    static final int CALL_CONNECTED = 4;
    static final int CALL_ABORT = 5;
    static final int CALL_DISCONNECT = 6;
    static final int CALL_DISCONNECT_ACK = 7;
    static final int ECHO_REQUEST = 8;
    static final int ECHO_RESPONSE = 9;

    static final int ATTR_PROTOCOL_ID = 1;
    static final int ATTR_STATUS = 2;
    static final int ATTR_CRYPTO_BINDING = 3;
    static final int ATTR_CRYPTO_BINDING_REQUEST = 4;

    private static final int NEGOTIATION_SECONDS = 60;
    /** Short enough to keep NAT entries of mobile networks alive. */
    private static final int ECHO_AFTER_SECONDS = 30;
    private static final int DEAD_AFTER_SECONDS = 75;
    private static final int MAX_HTTP_HEADER = 8192;

    private final DataInputStream in;
    private final OutputStream out;
    private final String host;
    private final byte[] certificate;
    private final Listener listener;
    private final PppLink ppp;

    private byte[] nonce;
    private int hashes;

    // Seconds, counted by tick().
    private volatile int age;
    private volatile int silence;
    private volatile boolean up;

    /** @param certificate the server certificate of the TLS connection, DER encoded */
    SstpSession(InputStream in, OutputStream out, String host, byte[] certificate,
                String user, String password, Listener listener) {
        this.in = new DataInputStream(new BufferedInputStream(in, 16384));
        this.out = out;
        this.host = host;
        this.certificate = certificate;
        this.listener = listener;
        this.ppp = new PppLink(user, password, this);
    }

    /** Runs until the connection ends, which is always reported as an exception. */
    void run() throws IOException {
        write(("SSTP_DUPLEX_POST /sra_{BA195980-CD49-458b-9E23-C84EE0ADCD75}/ HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "SSTPCORRELATIONID: {" + UUID.randomUUID().toString().toUpperCase(java.util.Locale.ROOT) + "}\r\n"
                + "Content-Length: 18446744073709551615\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        readHttpResponse();

        ByteBuffer request = ByteBuffer.allocate(14);
        request.put((byte) 0x10).put((byte) 1).putShort((short) 14);
        request.putShort((short) CALL_CONNECT_REQUEST).putShort((short) 1);
        request.put((byte) 0).put((byte) ATTR_PROTOCOL_ID).putShort((short) 6).putShort((short) 1);
        write(request.array());

        byte[] packet = new byte[4096];
        while (true) {
            in.readFully(packet, 0, 4);
            int length = (packet[2] & 0x0F) << 8 | packet[3] & 0xFF;
            if (packet[0] != 0x10 || length < 4) throw new SstpException("this is not an SSTP server");
            in.readFully(packet, 4, length - 4);
            silence = 0;
            if ((packet[1] & 1) != 0) control(ByteBuffer.wrap(packet, 4, length - 4).slice());
            else if (nonce != null) ppp.receive(packet, 4, length - 4);
        }
    }

    private void readHttpResponse() throws IOException {
        StringBuilder header = new StringBuilder();
        while (header.indexOf("\r\n\r\n") < 0) {
            int c = in.read();
            if (c < 0) throw new SstpException("server closed the connection; is SSTP enabled on this port?");
            header.append((char) c);
            if (header.length() > MAX_HTTP_HEADER) throw new SstpException("this is not an SSTP server");
        }
        String status = header.substring(0, header.indexOf("\r\n"));
        listener.log("HTTP: " + status);
        String[] parts = status.split(" ", 3);
        if (!parts[0].startsWith("HTTP/1.")) throw new SstpException("this is not an SSTP server");
        if (parts.length < 2 || !parts[1].equals("200")) {
            throw new SstpException("server refused SSTP: " + status);
        }
    }

    private void control(ByteBuffer m) throws IOException {
        if (m.remaining() < 4) throw new SstpException("malformed SSTP message");
        int type = m.getShort();
        m.getShort();
        switch (type) {
            case CALL_CONNECT_ACK: {
                byte[] a = attribute(m, ATTR_CRYPTO_BINDING_REQUEST);
                if (a == null || a.length != 36) throw new SstpException("server sent no crypto binding request");
                if (nonce != null) return;
                hashes = a[3];
                nonce = Arrays.copyOfRange(a, 4, 36);
                listener.log("SSTP call accepted, starting PPP");
                ppp.start();
                break;
            }
            case CALL_CONNECT_NAK:
                throw new SstpException("server refused the call" + status(m));
            case CALL_ABORT:
                // After the login this is how servers reject the binding.
                throw new IOException("server aborted the call" + status(m));
            case CALL_DISCONNECT:
                sendControl(CALL_DISCONNECT_ACK);
                throw new IOException("server ended the call" + status(m));
            case ECHO_REQUEST:
                sendControl(ECHO_RESPONSE);
                break;
            default:
        }
    }

    private static byte[] attribute(ByteBuffer m, int wanted) throws SstpException {
        while (m.remaining() >= 4) {
            m.get();
            int id = m.get();
            int length = m.getShort() & 0x0FFF;
            if (length < 4 || length - 4 > m.remaining()) throw new SstpException("malformed SSTP attribute");
            byte[] value = new byte[length - 4];
            m.get(value);
            if (id == wanted) return value;
        }
        return null;
    }

    private static String status(ByteBuffer m) throws SstpException {
        byte[] a = attribute(m, ATTR_STATUS);
        return a == null || a.length < 8 ? "" : " (status " + ByteBuffer.wrap(a).getInt(4) + ")";
    }

    /** To be called once a second. Throws when the connection is dead. */
    void tick() throws IOException {
        age++;
        silence++;
        if (!up && age > NEGOTIATION_SECONDS) throw new IOException("the server did not answer in time");
        if (silence > DEAD_AFTER_SECONDS) throw new IOException("the connection went silent");
        if (nonce == null) return;
        if (up && silence >= ECHO_AFTER_SECONDS && silence % 15 == 0) sendControl(ECHO_REQUEST);
        ppp.tick();
    }

    void sendIpPacket(byte[] packet, int length) throws IOException {
        if (!up) return;
        ByteBuffer f = ByteBuffer.allocate(8 + length);
        f.put((byte) 0x10).put((byte) 0).putShort((short) (8 + length));
        f.put((byte) 0xFF).put((byte) 3).putShort((short) PppLink.IP).put(packet, 0, length);
        write(f.array());
    }

    void disconnect() throws IOException {
        sendControl(CALL_DISCONNECT);
    }

    private void sendControl(int type) throws IOException {
        write(ByteBuffer.allocate(8).put((byte) 0x10).put((byte) 1).putShort((short) 8)
                .putShort((short) type).putShort((short) 0).array());
    }

    private void write(byte[] data) throws IOException {
        synchronized (out) {
            out.write(data);
            out.flush();
        }
    }

    // ---- PPP ----

    @Override
    public void sendFrame(byte[] frame) throws IOException {
        ByteBuffer f = ByteBuffer.allocate(4 + frame.length);
        f.put((byte) 0x10).put((byte) 0).putShort((short) (4 + frame.length)).put(frame);
        write(f.array());
    }

    @Override
    public void onAuthenticated(byte[] hlak) throws IOException {
        listener.log("PPP login succeeded");
        try {
            write(CryptoBinding.callConnected(hashes, nonce, certificate, hlak));
        } catch (GeneralSecurityException e) {
            throw new SstpException("crypto binding: " + e);
        }
    }

    @Override
    public void onNetworkUp(InetAddress address, List<InetAddress> dns, int mru) throws IOException {
        listener.onNetworkUp(address, dns, mru);
        up = true;
    }

    @Override
    public void onIpPacket(byte[] buffer, int offset, int length) throws IOException {
        listener.onIpPacket(buffer, offset, length);
    }

    @Override
    public void log(String line) {
        listener.log(line);
    }
}
