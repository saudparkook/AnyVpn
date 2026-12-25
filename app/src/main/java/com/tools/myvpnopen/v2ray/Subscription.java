package com.tools.myvpnopen.v2ray;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** A web address that lists servers. */
public final class Subscription {

    private static final int TIMEOUT_MS = 20_000;
    private static final int MAX_SIZE = 5 * 1024 * 1024;

    private Subscription() {
    }

    /** Only https: the list holds the keys to the servers. */
    public static boolean isAddress(String text) {
        return text.trim().matches("(?i)https://\\S+");
    }

    public static V2rayConfig.Found fetch(String address) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        try {
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            // Panels show a web page to browsers and the plain list to others.
            c.setRequestProperty("User-Agent", "Rahban");
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    if (out.size() > MAX_SIZE) throw new IOException("the list is too large");
                }
            }
            return V2rayConfig.find(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } finally {
            c.disconnect();
        }
    }
}
