package com.pashe.vpn.hermit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.pashe.vpn.data.Server;
import com.pashe.vpn.v2ray.HttpPaths;
import com.pashe.vpn.vpn.SplitTunnel;
import com.pashe.vpn.vpn.VpnProtocol;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public class HermitTest {

    private static final byte[] APP = new byte[32];
    private static final byte[] CONTENT = "[Interface] secret".getBytes(StandardCharsets.UTF_8);

    private static void refused(HermitBox.Problem p, String text, byte[] app, String password, KeyPair phone) {
        try {
            HermitBox.open(text, app, password, P256.encode(phone.getPublic()), phone.getPrivate());
            fail("opened");
        } catch (HermitBox.BoxException e) {
            assertEquals(p, e.problem);
        }
    }

    private static byte[] open(String text, String password, KeyPair phone) throws Exception {
        return HermitBox.open(text, APP, password, P256.encode(phone.getPublic()), phone.getPrivate());
    }

    @Test
    public void opensOnlyWithTheSecretOfTheApp() throws Exception {
        KeyPair phone = P256.generate();
        String s = HermitBox.seal(CONTENT, APP, "", null);
        assertTrue(s.startsWith("pashe://"));
        assertArrayEquals(CONTENT, open(s, null, phone));
        assertArrayEquals(CONTENT, open("\n" + s.substring(0, 40) + "\r\n" + s.substring(40) + " ", null, phone));
        byte[] other = new byte[32];
        other[31] = 1;
        refused(HermitBox.Problem.DAMAGED, s, other, null, phone);
        assertNotEquals(s, HermitBox.seal(CONTENT, APP, "", null));
    }

    /** Customers still have them. */
    @Test
    public void opensWhatWasSoldUnderTheOldName() throws Exception {
        KeyPair phone = P256.generate();
        String s = HermitBox.seal(CONTENT, APP, "pw", P256.encode(phone.getPublic()));
        String old = "hermit://" + s.substring(HermitBox.PREFIX.length());
        assertTrue(HermitBox.isHermit(" HERMIT://x"));
        assertArrayEquals(CONTENT, open(old, "pw", phone));
    }

    @Test
    public void noticesEveryChange() throws Exception {
        KeyPair phone = P256.generate();
        byte[] all = HermitBox.decode(HermitBox.seal(CONTENT, APP, "", P256.encode(phone.getPublic())).substring(HermitBox.PREFIX.length()));
        for (int i = 0; i < all.length; i++) {
            byte[] bad = all.clone();
            bad[i] ^= 1;
            try {
                open("pashe://" + HermitBox.encode(bad), null, phone);
                fail("byte " + i);
            } catch (HermitBox.BoxException e) {
                // As it should be.
            }
        }
        for (int n = 0; n < all.length; n++) {
            try {
                open("pashe://" + HermitBox.encode(Arrays.copyOf(all, n)), null, phone);
                fail("length " + n);
            } catch (HermitBox.BoxException e) {
                // As it should be.
            }
        }
        refused(HermitBox.Problem.NOT_HERMIT, "vless://x", APP, null, phone);
        refused(HermitBox.Problem.DAMAGED, "pashe://§", APP, null, phone);
    }

    @Test
    public void password() throws Exception {
        KeyPair phone = P256.generate();
        String s = HermitBox.seal(CONTENT, APP, "گذر", null);
        refused(HermitBox.Problem.PASSWORD_NEEDED, s, APP, null, phone);
        refused(HermitBox.Problem.PASSWORD_NEEDED, s, APP, "", phone);
        refused(HermitBox.Problem.WRONG_PASSWORD, s, APP, "x", phone);
        assertArrayEquals(CONTENT, open(s, "گذر", phone));
        // Published test vector of PBKDF2-HMAC-SHA256: "password", "salt", 4096.
        assertEquals("c5e478d59288c841aa530db6845c4c8d962893a001ce4e11a4963873aa98134a", new java.math.BigInteger(1,
                HermitBox.stretch("password", "salt".getBytes(StandardCharsets.UTF_8), 4096)).toString(16));
    }

    @Test
    public void onePhoneOnly() throws Exception {
        KeyPair phone = P256.generate();
        KeyPair stranger = P256.generate();
        String code = PhoneCode.format(P256.encode(phone.getPublic()));
        assertEquals(48, code.length());
        assertNull(PhoneCode.parse(code.substring(1)));
        assertNull(PhoneCode.parse("B" + code.substring(1)));
        assertNull(PhoneCode.parse("سلام"));
        String s = HermitBox.seal(CONTENT, APP, "pw", PhoneCode.parse(" " + code + "\n"));
        refused(HermitBox.Problem.OTHER_PHONE, s, APP, null, stranger);
        assertArrayEquals(CONTENT, open(s, "pw", phone));
        // Even a stranger who knows the secret of the app and claims to be that phone.
        try {
            HermitBox.open(s, APP, "pw", P256.encode(phone.getPublic()), stranger.getPrivate());
            fail("opened");
        } catch (HermitBox.BoxException e) {
            assertEquals(HermitBox.Problem.WRONG_PASSWORD, e.problem);
        }
    }

    @Test
    public void publicKeysSurviveTheShortForm() throws Exception {
        for (int i = 0; i < 40; i++) {
            KeyPair p = P256.generate();
            byte[] e = P256.encode(p.getPublic());
            assertEquals(((java.security.interfaces.ECPublicKey) p.getPublic()).getW(),
                    ((java.security.interfaces.ECPublicKey) P256.decode(e)).getW());
        }
    }

    private static Server server(SplitTunnel.Mode mode, long expires, String link) {
        Server s = new Server(VpnProtocol.V2RAY);
        s.name = "نمونه";
        s.config = "vless://b831381d-6324-4d53-ad4f-8cda48b30811@de1.example.com:1211?type=tcp&headerType=http";
        s.path = "/secret";
        s.user = "u";
        s.password = "p";
        s.legacy = true;
        s.pin = "AB";
        Map<String, String> apps = new LinkedHashMap<>();
        apps.put("org.telegram.messenger", "Telegram");
        s.hermit = new HermitRules("id1", mode, apps, "hi", link, true, expires, 1000, new byte[]{1, 2, 3}, false);
        return s;
    }

    @Test
    public void contentComesBackWhole() throws Exception {
        Server a = server(SplitTunnel.Mode.ONLY_SELECTED, 5000, "https://example.com/x");
        Server b = HermitContent.read(HermitContent.write(a));
        assertEquals(a.name, b.name);
        assertEquals(a.protocol, b.protocol);
        assertEquals(HermitContent.secrets(a).toString(), HermitContent.secrets(b).toString());
        assertEquals(Collections.singletonMap("org.telegram.messenger", "Telegram"), b.hermit.apps);
        assertEquals(SplitTunnel.Mode.ONLY_SELECTED, b.hermit.splitMode);
        assertArrayEquals(a.hermit.image, b.hermit.image);
        assertEquals("", b.address);
        Server free = HermitContent.read(HermitContent.write(server(null, 0, "")));
        assertNull(free.hermit.splitMode);
        assertFalse(free.hermit.openLink);
    }

    @Test
    public void expiry() {
        HermitRules r = server(null, 5000, "").hermit;
        assertFalse(r.expired(4999, 0));
        assertTrue(r.expired(5000, 0));
        assertTrue("the clock was turned back", r.expired(2000, 6000));
        assertFalse(server(null, 0, "").hermit.expired(Long.MAX_VALUE, 0));
    }

    @Test
    public void onlyWebLinks() {
        assertTrue(HermitRules.isLink("https://t.me/x"));
        for (String bad : new String[]{"", "t.me/x", "javascript:alert(1)", "intent://x.y/#Intent;end", "https://a b.c", "file:///x.y"}) {
            assertFalse(bad, HermitRules.isLink(bad));
        }
    }

    @Test
    public void pathIsNotLentToOtherServers() {
        Server own = new Server(VpnProtocol.V2RAY);
        own.config = server(null, 0, "").config.replace("de1", "de2");
        Server hermit = server(null, 0, "");
        assertEquals("", new HttpPaths(Arrays.asList(hermit, own)).of(own));
        assertEquals("/secret", new HttpPaths(Arrays.asList(hermit, own)).of(hermit));
    }
}
