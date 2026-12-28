package com.tools.myvpnopen.v2ray;

import android.content.Context;

import com.tools.myvpnopen.vpn.VpnEngine;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Locale;

import go.Seq;
import libv2ray.Libv2ray;

/** The parts of the Xray library that work without a tunnel. */
public final class V2rayCore {

    static final String PROBE_URL = "https://www.gstatic.com/generate_204";
    private static final int CERTIFICATE_TIMEOUT_MS = 10_000;

    private static boolean ready;

    private V2rayCore() {
    }

    static synchronized void init(Context context) {
        if (ready) return;
        Seq.setContext(context.getApplicationContext());
        Libv2ray.initCoreEnv(context.getFilesDir().getAbsolutePath(), "");
        ready = true;
    }

    public static String version(Context context) {
        init(context);
        return Libv2ray.checkVersionX();
    }

    /** Milliseconds for one request through the server, without a VPN. Blocks. */
    public static long delay(Context context, String config, String pin, String path) throws Exception {
        return delay(context, config, pin, path, PROBE_URL);
    }

    static long delay(Context context, String config, String pin, String path, String url) throws Exception {
        init(context);
        V2rayLink link = V2rayLink.parse(config).withPath(path);
        if (link.insecure && pin.isEmpty()) throw new IOException("the certificate is not confirmed");
        return Libv2ray.measureOutboundDelay(V2rayConfig.build(link, pin), url);
    }

    /** A quick look whether it is worth measuring. Servers that use UDP cannot be asked, so they pass. */
    public static boolean answers(String config, int timeoutMs) {
        try (Socket s = new Socket()) {
            V2rayLink link = V2rayLink.parse(config);
            if (!link.quic) s.connect(new InetSocketAddress(link.host, link.port), timeoutMs);
            return true;
        } catch (IOException | RuntimeException | V2rayLink.BadLinkException e) {
            return false;
        }
    }

    /** The certificate the server shows, in the format of {@link VpnEngine.Result#untrustedCertificate}. */
    static String certificate(V2rayLink link) throws IOException {
        try {
            String request = new JSONObject().put("address", link.host).put("port", link.port)
                    .put("serverName", link.serverName).put("timeoutMs", CERTIFICATE_TIMEOUT_MS).toString();
            JSONObject r = new JSONObject(link.quic
                    ? Libv2ray.fetchQuicCertSha256(request) : Libv2ray.fetchTlsCertSha256(request));
            String hash = r.optString("sha256");
            if (hash.isEmpty()) throw new IOException(r.optString("error"));
            return hash.replace(":", "").toUpperCase(Locale.ROOT).replaceAll("(..)(?!$)", "$1:");
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }
}
