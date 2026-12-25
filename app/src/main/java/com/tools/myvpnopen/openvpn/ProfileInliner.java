package com.tools.myvpnopen.openvpn;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Turns a profile that points at separate files ("ca ca.crt") into a single
 * self-contained one ("&lt;ca&gt;...&lt;/ca&gt;"), which is all the core accepts.
 */
public final class ProfileInliner {

    private static final Set<String> FILE_OPTIONS = new HashSet<>(Arrays.asList(
            "ca", "cert", "key", "extra-certs", "tls-auth", "tls-crypt", "tls-crypt-v2"));

    private ProfileInliner() {
    }

    /** Names (without folders) of the files the profile refers to. */
    public static Set<String> referencedFiles(String config) {
        Set<String> out = new LinkedHashSet<>();
        process(config, (option, file) -> {
            out.add(file);
            return null;
        });
        return out;
    }

    /** @param files content by lower-case file name; unknown references are left as they are */
    public static String inline(String config, Map<String, String> files) {
        return process(config, (option, file) -> files.get(file.toLowerCase(Locale.ROOT)));
    }

    /**
     * Marks profiles that log in with just a user name and password. OpenVPN 2
     * accepts them as they are; the version 3 core takes the missing
     * certificate for one that the app has to supply, unless it is told.
     */
    static String withoutClientCert(String config) {
        boolean password = false;
        String openTag = null;
        for (String line : config.split("\r\n|\r|\n", -1)) {
            String trimmed = line.trim();
            if (openTag != null) {
                if (trimmed.equals("</" + openTag + ">")) openTag = null;
                continue;
            }
            List<String> t = tokens(line);
            if (t.isEmpty()) continue;
            String option = t.get(0);
            if (trimmed.startsWith("<") && trimmed.endsWith(">")) {
                option = openTag = trimmed.substring(1, trimmed.length() - 1);
            }
            if (option.equals("cert") || option.equals("key") || option.equals("pkcs12")) return config;
            if (option.equals("setenv") && t.size() > 1 && t.get(1).equals("CLIENT_CERT")) return config;
            if (option.equals("auth-user-pass")) password = true;
        }
        return password ? config + "\nsetenv CLIENT_CERT 0\n" : config;
    }

    private interface Resolver {
        String content(String option, String file);
    }

    private static String process(String config, Resolver resolver) {
        if (config.startsWith("\uFEFF")) config = config.substring(1);
        String[] lines = config.split("\r\n|\r|\n", -1);
        boolean hasDirection = false;
        for (String line : lines) {
            List<String> t = tokens(line);
            if (!t.isEmpty() && t.get(0).equals("key-direction")) hasDirection = true;
        }

        StringBuilder out = new StringBuilder();
        String openTag = null;
        for (String line : lines) {
            String trimmed = line.trim();
            if (openTag != null) {
                if (trimmed.equals("</" + openTag + ">")) openTag = null;
                out.append(line).append('\n');
                continue;
            }
            if (trimmed.startsWith("<") && trimmed.endsWith(">") && !trimmed.startsWith("</")) {
                openTag = trimmed.substring(1, trimmed.length() - 1);
                out.append(line).append('\n');
                continue;
            }
            List<String> t = tokens(line);
            if (t.size() >= 2 && t.get(0).equals("auth-user-pass")) {
                // The password file stays on the computer; the app asks instead.
                out.append("auth-user-pass\n");
                continue;
            }
            if (t.size() >= 2 && FILE_OPTIONS.contains(t.get(0)) && !t.get(1).equals("[inline]")) {
                String option = t.get(0);
                String content = resolver.content(option, baseName(t.get(1)));
                if (content != null) {
                    if (option.equals("tls-auth") && t.size() >= 3 && !hasDirection) {
                        out.append("key-direction ").append(t.get(2)).append('\n');
                    }
                    out.append('<').append(option).append(">\n").append(content.trim())
                            .append("\n</").append(option).append(">\n");
                    continue;
                }
            }
            out.append(line).append('\n');
        }
        return out.toString();
    }

    private static String baseName(String path) {
        return path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1);
    }

    /** Splits a line the way OpenVPN does: quotes, and comments with # or ;. */
    private static List<String> tokens(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = null;
        char quote = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
                else cur.append(c);
            } else if (c == '"' || c == '\'') {
                quote = c;
                if (cur == null) cur = new StringBuilder();
            } else if (Character.isWhitespace(c)) {
                if (cur != null) out.add(cur.toString());
                cur = null;
            } else if (cur == null && (c == '#' || c == ';')) {
                break;
            } else {
                if (cur == null) cur = new StringBuilder();
                cur.append(c);
            }
        }
        if (cur != null) out.add(cur.toString());
        return out;
    }
}
