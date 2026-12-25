package com.tools.myvpnopen.openvpn;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;

public class ProfileInlinerTest {

    @Test
    public void findsReferencedFiles() {
        String p = "client\r\nca \"C:\\\\vpn\\\\My CA.crt\"\r\ncert keys/me.crt # mine\r\n#key old.key\r\n"
                + "<key>\nca inside.crt\n</key>\ntls-auth [inline] 1\n";
        assertEquals(new LinkedHashSet<>(Arrays.asList("My CA.crt", "me.crt")),
                ProfileInliner.referencedFiles(p));
    }

    @Test
    public void inlinesFilesAndKeepsTheKeyDirection() {
        Map<String, String> files = new HashMap<>();
        files.put("ca.crt", "CERT\n");
        files.put("ta.key", "TA");
        assertEquals("client\n<ca>\nCERT\n</ca>\nkey-direction 1\n<tls-auth>\nTA\n</tls-auth>\n",
                ProfileInliner.inline("client\nca CA.crt\ntls-auth ta.key 1", files));
    }

    @Test
    public void keepsAnExplicitKeyDirection() {
        String out = ProfileInliner.inline("key-direction 0\ntls-auth ta.key 1",
                Collections.singletonMap("ta.key", "TA"));
        assertEquals("key-direction 0\n<tls-auth>\nTA\n</tls-auth>\n", out);
    }

    @Test
    public void asksForThePasswordInsteadOfReadingAFile() {
        String out = ProfileInliner.inline("auth-user-pass pass.txt\nremote a 1194", Collections.emptyMap());
        assertEquals("auth-user-pass\nremote a 1194\n", out);
    }

    @Test
    public void leavesUnknownFilesReferenced() {
        String out = ProfileInliner.inline("\uFEFFca ca.crt", Collections.emptyMap());
        assertTrue(ProfileInliner.referencedFiles(out).contains("ca.crt"));
    }

    @Test
    public void passwordOnlyProfileNeedsNoClientCertificate() {
        assertTrue(ProfileInliner.withoutClientCert("client\nauth-user-pass\n<ca>\ncert x\n</ca>")
                .endsWith("\nsetenv CLIENT_CERT 0\n"));
        for (String p : new String[]{"client", "auth-user-pass\n<cert>\nA\n</cert>\n<key>\nB\n</key>",
                "auth-user-pass\nsetenv CLIENT_CERT 1"}) {
            assertEquals(p, ProfileInliner.withoutClientCert(p));
        }
    }
}
