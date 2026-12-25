package com.tools.myvpnopen.v2ray;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.net.VpnService;
import android.util.Base64;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.tools.myvpnopen.vpn.VpnEngine;
import com.tools.myvpnopen.vpn.VpnState;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.OutputStream;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.cert.CertificateFactory;

import libv2ray.CoreCallbackHandler;
import libv2ray.CoreController;
import libv2ray.Libv2ray;

/** Sends a request through a real Xray server that runs on the phone itself, once for each kind of link. */
@RunWith(AndroidJUnit4.class)
public class V2rayCoreTest {

    private static final String ID = "b831381d-6324-4d53-ad4f-8cda48b30811";
    // Made for this test only.
    private static final String CERTIFICATE = "{\"certificate\":[\"-----BEGIN CERTIFICATE-----\", \"MIIBnjCCAUSgAwIBAgIUKbQ8MUPcfYYrNFS4vqQl9FnSPW4wCgYIKoZIzj0EAwIw\", \"FzEVMBMGA1UEAwwMdGVzdC5pbnZhbGlkMCAXDTI2MTIyNTIyMDI0MVoYDzIxMjYx\", \"MjAxMjIwMjQxWjAXMRUwEwYDVQQDDAx0ZXN0LmludmFsaWQwWTATBgcqhkjOPQIB\", \"BggqhkjOPQMBBwNCAASvZkoIqi27VsLfCKQiP59wgt7syPm+7vATF+qH5Dg5JbL/\", \"gr4D9jRNS5x1vbZAJFc0Ijmz5QiUG5whu/SMwoOYo2wwajAdBgNVHQ4EFgQUdT04\", \"UHs0BO/ZUbW62v7l9aXfdTYwHwYDVR0jBBgwFoAUdT04UHs0BO/ZUbW62v7l9aXf\", \"dTYwDwYDVR0TAQH/BAUwAwEB/zAXBgNVHREEEDAOggx0ZXN0LmludmFsaWQwCgYI\", \"KoZIzj0EAwIDSAAwRQIgGrJgMGqY9PpUU1c1nCWTOTbTIJ2oJbdUq/EDj8jBq4sC\", \"IQC5TBbfHzrldVkcsQOSMwU7W9D5Pa2vIS83OqoXpLlYpA==\", \"-----END CERTIFICATE-----\"],\"key\":[\"-----BEGIN PRIVATE KEY-----\", \"MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgTIAt5RZYumIHmQXy\", \"sbt36cci/dkaM7lmktG0ekceGlGhRANCAASvZkoIqi27VsLfCKQiP59wgt7syPm+\", \"7vATF+qH5Dg5JbL/gr4D9jRNS5x1vbZAJFc0Ijmz5QiUG5whu/SMwoOY\", \"-----END PRIVATE KEY-----\"]}";
    private static final String REALITY_PRIVATE = "oGp4hcPZ5SULF6aRL4en99CDeD0uvsCiBVBQidlnPVU";
    private static final String REALITY_PUBLIC = "2c5Ree7pCByg67XpGSuCm7lbsPnClP9qG7naFbm0WG8";

    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private CoreController server;
    private ServerSocket web;
    private int port;

    @Before
    public void startWeb() throws Exception {
        V2rayCore.init(context);
        InetAddress local = InetAddress.getByName("127.0.0.1");
        web = new ServerSocket(0, 5, local);
        try (DatagramSocket free = new DatagramSocket(0, local)) {
            port = free.getLocalPort();
        }
        new Thread(() -> {
            while (!web.isClosed()) {
                try (Socket s = web.accept()) {
                    s.getInputStream().read(new byte[4096]);
                    OutputStream out = s.getOutputStream();
                    out.write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".getBytes());
                    out.flush();
                } catch (Exception ignored) {
                    // The next request, or the end of the test.
                }
            }
        }).start();
    }

    @After
    public void stop() throws Exception {
        if (server != null) server.stopLoop();
        web.close();
    }

    private static CoreCallbackHandler callback() {
        return new CoreCallbackHandler() {
            @Override
            public long startup() {
                return 0;
            }

            @Override
            public long shutdown() {
                return 0;
            }

            @Override
            public long onEmitStatus(long code, String message) {
                return 0;
            }
        };
    }

    private static String tls(String alpn) {
        return "\"security\":\"tls\",\"tlsSettings\":{\"alpn\":[" + alpn + "],\"certificates\":[" + CERTIFICATE + "]}";
    }

    private void serve(String protocol, String settings, String stream) throws Exception {
        server = Libv2ray.newCoreController(callback());
        server.startLoop("{\"log\":{\"loglevel\":\"info\"},\"inbounds\":[{\"listen\":\"127.0.0.1\",\"port\":" + port
                + ",\"protocol\":\"" + protocol + "\",\"settings\":" + settings
                + (stream == null ? "" : ",\"streamSettings\":{" + stream + "}") + "}],"
                + "\"outbounds\":[{\"protocol\":\"freedom\",\"settings\":{\"finalRules\":[{\"action\":\"allow\"}]}}]}", 0);
    }

    private long request(String link, String pin) throws Exception {
        return request(link, pin, "");
    }

    private long request(String link, String pin, String path) throws Exception {
        link = link.replace("@@", "@127.0.0.1:" + port);
        String url = "http://127.0.0.1:" + web.getLocalPort() + "/";
        long ms = V2rayCore.delay(context, link, pin, path, url);
        // What other apps get must work as well.
        V2rayCore.delay(context, V2rayExport.link(link, "x", path), pin, "", url);
        V2rayCore.delay(context, V2rayExport.json(link, "x", path), pin, "", url);
        return ms;
    }

    private String pin() throws Exception {
        return V2rayCore.certificate(V2rayLink.parse("trojan://x@127.0.0.1:" + port));
    }

    private static final String VLESS = "{\"clients\":[{\"id\":\"" + ID + "\"}],\"decryption\":\"none\"}";

    @Test
    public void vless() throws Exception {
        serve("vless", VLESS, null);
        assertTrue(request("vless://" + ID + "@@", "") >= 0);
        try {
            request("vless://" + ID.replace('b', 'a') + "@@", "");
            fail("another id must not work");
        } catch (Exception expected) {
            // The server hangs up.
        }
    }

    @Test
    public void vlessWebSocketWithConfirmedCertificate() throws Exception {
        serve("vless", VLESS, "\"network\":\"ws\",\"wsSettings\":{\"path\":\"/a\"}," + tls("\"http/1.1\""));
        String link = "vless://" + ID + "@@?type=ws&path=%2Fa&security=tls&sni=test.invalid&allowInsecure=1";
        String pin = pin();
        assertTrue(request(link, pin) >= 0);
        try {
            request(link, pin.replaceFirst("..", pin.startsWith("00") ? "11" : "00"));
            fail("another certificate must not be accepted");
        } catch (Exception expected) {
            // That is what the pin is for.
        }
        VpnEngine.Result r = new V2rayEngine(context, link.replace("@@", "@127.0.0.1:" + port), "", "").run(new NoHost());
        assertEquals("the user is asked first", pin, r.untrustedCertificate);
    }

    @Test
    public void vlessReality() throws Exception {
        // REALITY borrows the handshake of a real TLS server; a second server plays that part.
        CoreController site = Libv2ray.newCoreController(callback());
        int sitePort;
        try (ServerSocket free = new ServerSocket(0)) {
            sitePort = free.getLocalPort();
        }
        site.startLoop("{\"inbounds\":[{\"listen\":\"127.0.0.1\",\"port\":" + sitePort + ",\"protocol\":\"trojan\","
                + "\"settings\":{\"clients\":[{\"password\":\"x\"}]},\"streamSettings\":{"
                + tls("\"h2\",\"http/1.1\"") + "}}],\"outbounds\":[{\"protocol\":\"blackhole\"}]}", 0);
        try {
            serve("vless", VLESS.replace("\"}]", "\",\"flow\":\"xtls-rprx-vision\"}]"),
                    "\"network\":\"raw\",\"security\":\"reality\",\"realitySettings\":{\"target\":\"127.0.0.1:" + sitePort
                            + "\",\"serverNames\":[\"test.invalid\"],\"privateKey\":\"" + REALITY_PRIVATE
                            + "\",\"shortIds\":[\"ab12\"]}");
            assertTrue(request("vless://" + ID + "@@?security=reality&flow=xtls-rprx-vision&sni=test.invalid&sid=ab12&pbk="
                    + REALITY_PUBLIC + "&fp=chrome", "") >= 0);
        } finally {
            site.stopLoop();
        }
    }

    @Test
    public void vmessGrpc() throws Exception {
        serve("vmess", "{\"clients\":[{\"id\":\"" + ID + "\"}]}",
                "\"network\":\"grpc\",\"grpcSettings\":{\"serviceName\":\"svc\"}");
        String json = "{\"add\":\"127.0.0.1\",\"port\":\"" + port + "\",\"id\":\"" + ID
                + "\",\"net\":\"grpc\",\"type\":\"gun\",\"path\":\"svc\"}";
        assertTrue(request("vmess://" + Base64.encodeToString(json.getBytes(), Base64.NO_WRAP), "") >= 0);
    }

    @Test
    public void trojanXhttp() throws Exception {
        serve("trojan", "{\"clients\":[{\"password\":\"pw\"}]}",
                "\"network\":\"xhttp\",\"xhttpSettings\":{\"path\":\"/x\"}," + tls("\"h2\""));
        assertTrue(request("trojan://pw@@?type=xhttp&path=%2Fx&alpn=h2&sni=test.invalid&pcs=" + pin(), "") >= 0);
    }

    @Test
    public void shadowsocks() throws Exception {
        serve("shadowsocks", "{\"method\":\"aes-256-gcm\",\"password\":\"pw\"}", null);
        assertTrue(request("ss://aes-256-gcm:pw@@", "") >= 0);
    }

    @Test
    public void vlessHttpHeaderAndKcp() throws Exception {
        serve("vless", VLESS, "\"network\":\"raw\",\"rawSettings\":{\"header\":{\"type\":\"http\"}}");
        assertTrue(request("vless://" + ID + "@@?type=tcp&headerType=http&host=a.com", "") >= 0);
        server.stopLoop();
        serve("vless", VLESS, "\"network\":\"kcp\",\"finalmask\":{\"udp\":[{\"type\":\"mkcp-legacy\",\"settings\":"
                + "{\"header\":\"wechat\"}},{\"type\":\"mkcp-legacy\",\"settings\":{\"value\":\"seed\"}}]}");
        assertTrue(request("vless://" + ID + "@@?type=kcp&headerType=wechat-video&seed=seed", "") >= 0);
    }

    @Test
    public void linkWithoutThePathTheServerWants() throws Exception {
        serve("vless", VLESS, "\"network\":\"raw\",\"rawSettings\":{\"header\":{\"type\":\"http\",\"request\":{\"path\":[\"/p\"]}}}");
        String link = "vless://" + ID + "@@?type=tcp&headerType=http";
        try {
            request(link, "");
            fail("the server insists on its path");
        } catch (Exception e) {
            assertTrue(e.getMessage(), e.getMessage().contains("EOF") || e.getMessage().contains("closed")
                    || e.getMessage().contains("reset"));
        }
        assertTrue(request(link, "", "/p") >= 0);
    }

    @Test
    public void hysteria2() throws Exception {
        serve("hysteria", "{\"version\":2,\"clients\":[{\"auth\":\"pw\"}]}",
                "\"network\":\"hysteria\",\"hysteriaSettings\":{\"version\":2,\"auth\":\"pw\"}," + tls("\"h3\""));
        V2rayLink link = V2rayLink.parse("hy2://pw@127.0.0.1:" + port + "?insecure=1&sni=test.invalid");
        assertTrue(request("hy2://pw@@?insecure=1&sni=test.invalid", V2rayCore.certificate(link)) >= 0);
    }

    @Test
    public void fingerprintIsThatOfTheCertificate() throws Exception {
        serve("trojan", "{\"clients\":[{\"password\":\"pw\"}]}", tls("\"h2\""));
        String pem = CERTIFICATE.substring(CERTIFICATE.indexOf('[') + 1, CERTIFICATE.indexOf(']'))
                .replace("\", \"", "\n").replace("\"", "");
        byte[] der = CertificateFactory.getInstance("X.509")
                .generateCertificate(new java.io.ByteArrayInputStream(pem.getBytes())).getEncoded();
        StringBuilder expected = new StringBuilder();
        for (byte b : java.security.MessageDigest.getInstance("SHA-256").digest(der)) {
            expected.append(expected.length() == 0 ? "" : ":").append(String.format("%02X", b));
        }
        assertEquals(expected.toString(), pin());
    }

    private static final class NoHost implements VpnEngine.Host {
        @Override
        public boolean protectSocket(int fd) {
            return true;
        }

        @Override
        public boolean protectSocket(Socket socket) {
            return true;
        }

        @Override
        public VpnService.Builder newTunnel() throws Exception {
            throw new Exception("no tunnel before the certificate is confirmed");
        }

        @Override
        public void onPhase(VpnState.Phase phase, String detail) {
        }

        @Override
        public void onLog(String line) {
        }
    }
}
