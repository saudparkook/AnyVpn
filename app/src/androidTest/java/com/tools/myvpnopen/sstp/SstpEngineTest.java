package com.tools.myvpnopen.sstp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.net.VpnService;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.tools.myvpnopen.vpn.Credentials;
import com.tools.myvpnopen.vpn.VpnEngine;
import com.tools.myvpnopen.vpn.VpnState;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.InetAddress;
import java.net.Socket;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.cert.X509Certificate;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;

/** Runs the engine over real TLS on the phone, up to the point where the tun device is needed. */
@RunWith(AndroidJUnit4.class)
public class SstpEngineTest {

    private static final String ALIAS = "sstp-test";

    private SSLServerSocket listening;
    private X509Certificate certificate;
    private volatile FakeSstpServer server;

    @Before
    public void startServer() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
        g.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256,
                        KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512).build());
        g.generateKeyPair();
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        // Only this key: the store also holds the one of the app itself.
        KeyStore only = KeyStore.getInstance(KeyStore.getDefaultType());
        only.load(null);
        certificate = (X509Certificate) ks.getCertificate(ALIAS);
        only.setKeyEntry(ALIAS, ks.getKey(ALIAS, null), null, new X509Certificate[]{certificate});
        KeyManagerFactory f = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        f.init(only, null);
        SSLContext c = SSLContext.getInstance("TLS");
        c.init(f.getKeyManagers(), null, null);
        listening = (SSLServerSocket) c.getServerSocketFactory()
                .createServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
        new Thread(() -> {
            while (!listening.isClosed()) {
                try (Socket s = listening.accept()) {
                    server = new FakeSstpServer("joe", "secret");
                    server.serve(s.getInputStream(), s.getOutputStream(), certificate.getEncoded());
                } catch (Throwable ignored) {
                    // The client hung up, or its handshake failed.
                }
            }
        }).start();
    }

    @After
    public void stopServer() throws Exception {
        listening.close();
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        ks.deleteEntry(ALIAS);
    }

    private VpnEngine.Result connect(String pin, String password) {
        Credentials c = new Credentials();
        c.user = "joe";
        c.password = password;
        SstpAddress address = SstpAddress.parse("127.0.0.1:" + listening.getLocalPort());
        return new SstpEngine(address, pin, c).run(new VpnEngine.Host() {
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
                throw new Exception("reached the tunnel");
            }

            @Override
            public void onPhase(VpnState.Phase phase, String detail) {
            }

            @Override
            public void onLog(String line) {
                android.util.Log.i("SstpEngineTest", line);
            }
        });
    }

    @Test
    public void unknownCertificateIsReportedAndNoPasswordIsSent() throws Exception {
        VpnEngine.Result r = connect("", "secret");
        assertNull(r.error);
        assertEquals(ServerTrust.fingerprint(certificate), r.untrustedCertificate);
        assertTrue(server == null || !server.bindingVerified);
    }

    @Test
    public void anotherPinIsRefused() throws Exception {
        assertEquals(ServerTrust.fingerprint(certificate), connect("AA:BB", "secret").untrustedCertificate);
    }

    @Test
    public void confirmedCertificateConnects() throws Exception {
        VpnEngine.Result r = connect(ServerTrust.fingerprint(certificate), "secret");
        assertEquals("reached the tunnel", r.error);
        assertTrue(server.bindingVerified);
    }

    @Test
    public void wrongPasswordIsReported() throws Exception {
        VpnEngine.Result r = connect(ServerTrust.fingerprint(certificate), "wrong");
        assertNotNull(r.error);
        assertTrue(r.error, r.error.startsWith("AUTH_FAILED"));
    }
}
