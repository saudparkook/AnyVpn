package com.tools.myvpnopen.sstp;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

public class SstpSessionTest {

    private static final byte[] CERT = {1, 2, 3, 4};

    private ServerSocket listening;
    private Socket socket;
    private final CompletableFuture<Throwable> serverEnd = new CompletableFuture<>();
    private final CompletableFuture<Throwable> clientEnd = new CompletableFuture<>();
    private final CompletableFuture<String> network = new CompletableFuture<>();
    private final LinkedBlockingQueue<byte[]> packets = new LinkedBlockingQueue<>();

    @Before
    public void open() throws Exception {
        listening = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        socket = new Socket(listening.getInetAddress(), listening.getLocalPort());
    }

    @After
    public void close() throws Exception {
        socket.close();
        listening.close();
    }

    private interface Peer {
        void serve(Socket s) throws Exception;
    }

    private SstpSession start(Peer peer, String user, String password) throws Exception {
        Socket accepted = listening.accept();
        new Thread(() -> {
            try (Socket s = accepted) {
                peer.serve(s);
                serverEnd.complete(null);
            } catch (Throwable t) {
                serverEnd.complete(t);
            }
        }).start();
        SstpSession session = new SstpSession(socket.getInputStream(), socket.getOutputStream(), "vpn.test", CERT,
                user, password, new SstpSession.Listener() {
            @Override
            public void onNetworkUp(InetAddress address, List<InetAddress> dns, int mru) {
                network.complete(address.getHostAddress() + " " + dns + " " + mru);
            }

            @Override
            public void onIpPacket(byte[] b, int off, int len) {
                packets.add(Arrays.copyOfRange(b, off, off + len));
            }

            @Override
            public void log(String line) {
            }
        });
        new Thread(() -> {
            try {
                session.run();
            } catch (Throwable t) {
                clientEnd.complete(t);
            }
        }).start();
        return session;
    }

    private void worksWith(FakeSstpServer server, String dns) throws Exception {
        SstpSession session = start(s -> server.serve(s.getInputStream(), s.getOutputStream(), CERT), "joe", "secret");
        CompletableFuture.anyOf(network, serverEnd, clientEnd).get(10, TimeUnit.SECONDS);
        if (serverEnd.isDone() || clientEnd.isDone()) {
            fail("server: " + serverEnd.getNow(null) + ", client: " + clientEnd.getNow(null));
        }
        assertEquals("10.9.8.7 " + dns + " 1360", network.get());

        byte[] packet = new byte[1360];
        Arrays.fill(packet, (byte) 0x45);
        session.sendIpPacket(packet, packet.length);
        byte[] echo = packets.poll(10, TimeUnit.SECONDS);
        assertArrayEquals(String.valueOf(serverEnd.getNow(null)), packet, echo);
        assertTrue(server.bindingVerified);

        session.disconnect();
        for (int i = 0; i < 100 && !server.disconnectSeen; i++) Thread.sleep(20);
        assertTrue(server.disconnectSeen);
    }

    @Test
    public void msChapV2WithSha256() throws Exception {
        worksWith(new FakeSstpServer("joe", "secret"), "[/10.9.8.1, /8.8.8.8]");
    }

    @Test
    public void msChapV2WithSha1() throws Exception {
        FakeSstpServer server = new FakeSstpServer("joe", "secret");
        server.sha1Only = true;
        worksWith(server, "[/10.9.8.1, /8.8.8.8]");
    }

    @Test
    public void pap() throws Exception {
        FakeSstpServer server = new FakeSstpServer("joe", "secret");
        server.pap = true;
        worksWith(server, "[/10.9.8.1, /8.8.8.8]");
    }

    @Test
    public void serverThatPrefersEapAndRejectsOptions() throws Exception {
        FakeSstpServer server = new FakeSstpServer("joe", "secret");
        server.awkward = true;
        worksWith(server, "[/10.9.8.1]");
    }

    private void failsWith(String text) throws Exception {
        Throwable t = clientEnd.get(10, TimeUnit.SECONDS);
        assertTrue(t.toString(), t instanceof SstpException && t.getMessage().contains(text));
    }

    @Test
    public void wrongPassword() throws Exception {
        FakeSstpServer server = new FakeSstpServer("joe", "other");
        start(s -> server.serve(s.getInputStream(), s.getOutputStream(), CERT), "joe", "secret");
        failsWith("AUTH_FAILED");
    }

    @Test
    public void ordinaryWebServer() throws Exception {
        start(s -> {
            s.getInputStream().read();
            s.getOutputStream().write("HTTP/1.1 405 Method Not Allowed\r\n\r\n".getBytes());
            Thread.sleep(500);
        }, "joe", "secret");
        failsWith("405");
    }

    @Test
    public void silentServerIsGivenUp() throws Exception {
        SstpSession session = start(s -> Thread.sleep(3000), "joe", "secret");
        try {
            for (int i = 0; i < 61; i++) session.tick();
            fail("still waiting");
        } catch (IOException e) {
            assertTrue(e.getMessage().contains("did not answer"));
        }
    }

    @Test
    public void explainsAccountProblems() {
        assertTrue(PppLink.describeFailure("E=649 R=0 V=3").contains("dial-in"));
        assertTrue(PppLink.describeFailure("E=691 R=1").startsWith("AUTH_FAILED"));
    }
}
