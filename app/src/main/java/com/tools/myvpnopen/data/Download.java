package com.tools.myvpnopen.data;

import com.tools.myvpnopen.v2ray.V2rayLink;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A text file from the web. */
public final class Download {

    private static final int TIMEOUT_MS = 20_000;
    private static final Pattern FILE_NAME = Pattern.compile("(?i)filename\\s*=\\s*(?:\"([^\"]*)\"|([^;\\s]+))");

    public final String text;
    /** What the server calls the file, else the last part of the address, else the host. */
    public final String name;
    /** What a subscription server calls the subscription, or empty. */
    public final String title;

    private Download(String text, String name, String title) {
        this.text = text;
        this.name = name;
        this.title = title;
    }

    /** Only https: configurations hold keys. */
    public static boolean isAddress(String text) {
        return text.trim().matches("(?i)https://\\S+");
    }

    public static Download fetch(String address, int maxSize) throws IOException {
        return fetch(address, maxSize, TIMEOUT_MS);
    }

    public static Download fetch(String address, int maxSize, int timeoutMs) throws IOException {
        // Follows redirects, but never from https to http.
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        try {
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            // Panels show a web page to browsers and the plain list to others.
            c.setRequestProperty("User-Agent", "Rahban");
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    if (out.size() > maxSize) throw new IOException("the file is too large");
                }
            }
            return new Download(new String(out.toByteArray(), StandardCharsets.UTF_8),
                    name(c.getHeaderField("Content-Disposition"), c.getURL()), title(c.getHeaderField("Profile-Title")));
        } finally {
            c.disconnect();
        }
    }

    /** Plain, or "base64:" and the encoded text. */
    static String title(String header) {
        if (header == null) return "";
        if (!header.startsWith("base64:")) return header.trim();
        try {
            return V2rayLink.base64(header.substring(7)).trim();
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    static String name(String disposition, URL url) {
        Matcher m = FILE_NAME.matcher(disposition == null ? "" : disposition);
        String name = "";
        if (m.find()) name = m.group(1) != null ? m.group(1) : m.group(2);
        if (name.isEmpty()) {
            // Other last parts are mostly tokens, which say nothing and are secret.
            String path = decode(url.getPath());
            if (path.matches("(?i).*\\.(ovpn|conf)")) name = path;
        }
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1).trim();
        return name.isEmpty() ? url.getHost() : name;
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
        } catch (UnsupportedEncodingException | IllegalArgumentException e) {
            return s;
        }
    }
}
