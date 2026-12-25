package com.tools.myvpnopen.sstp;

import java.io.IOException;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Locale;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * Checks the server certificate: either the usual way (a known authority and
 * the right host name), or, for servers with a certificate of their own,
 * against the one certificate the user has confirmed.
 */
final class ServerTrust implements X509TrustManager {

    /** The certificate is neither valid nor confirmed. */
    static final class UntrustedException extends IOException {
        final String fingerprint;

        UntrustedException(String fingerprint, String reason) {
            super(reason);
            this.fingerprint = fingerprint;
        }
    }

    private final X509TrustManager system;
    private final String pinned;
    private X509Certificate server;
    private CertificateException refused;

    /** @param pinned SHA-256 fingerprint of the confirmed certificate, or empty */
    ServerTrust(String pinned) throws GeneralSecurityException {
        this.pinned = pinned;
        TrustManagerFactory f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        f.init((KeyStore) null);
        X509TrustManager found = null;
        for (TrustManager t : f.getTrustManagers()) {
            if (t instanceof X509TrustManager) found = (X509TrustManager) t;
        }
        if (found == null) throw new GeneralSecurityException("no trust manager");
        system = found;
    }

    /** Runs TLS over a connected socket and returns only for a trusted server. */
    SSLSocket handshake(Socket raw, String host, int port) throws IOException, GeneralSecurityException {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[]{this}, null);
        SSLSocket tls = (SSLSocket) context.getSocketFactory().createSocket(raw, host, port, true);
        try {
            tls.startHandshake();
        } catch (IOException e) {
            if (refused != null) throw untrusted(String.valueOf(refused.getMessage()));
            throw e;
        }
        // The handshake proves the key; that it is the key of this host is up to us.
        if (pinned.isEmpty() && !HttpsURLConnection.getDefaultHostnameVerifier().verify(host, tls.getSession())) {
            throw untrusted("the certificate belongs to another host name");
        }
        return tls;
    }

    X509Certificate server() {
        return server;
    }

    private UntrustedException untrusted(String reason) throws GeneralSecurityException {
        return new UntrustedException(fingerprint(server), reason);
    }

    static String fingerprint(X509Certificate c) throws GeneralSecurityException {
        StringBuilder s = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(c.getEncoded())) {
            if (s.length() > 0) s.append(':');
            s.append(String.format(Locale.ROOT, "%02X", b));
        }
        return s.toString();
    }

    private void check(X509Certificate[] chain, String authType) throws CertificateException {
        if (pinned.isEmpty()) {
            system.checkServerTrusted(chain, authType);
            List<String> usage = chain[0].getExtendedKeyUsage();
            // [MS-SSTP] 3.2.4.1: serverAuth or anyExtendedKeyUsage.
            if (usage != null && !usage.contains("1.3.6.1.5.5.7.3.1") && !usage.contains("2.5.29.37.0")) {
                throw new CertificateException("the certificate is not meant for servers");
            }
            return;
        }
        try {
            if (!fingerprint(chain[0]).equals(pinned)) {
                throw new CertificateException("the server certificate has changed");
            }
        } catch (GeneralSecurityException e) {
            throw e instanceof CertificateException ? (CertificateException) e : new CertificateException(e);
        }
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
        server = chain[0];
        try {
            check(chain, authType);
        } catch (CertificateException e) {
            refused = e;
            throw e;
        }
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
        throw new CertificateException("not a server");
    }

    @Override
    public X509Certificate[] getAcceptedIssuers() {
        return new X509Certificate[0];
    }
}
