package com.tools.myvpnopen.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.tools.myvpnopen.vpn.VpnProtocol;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;

@RunWith(AndroidJUnit4.class)
public class ServerStoreTest {

    private static final String FILE = "test-servers.json";
    private static final String PREFS = "test-vpn";
    // Not the real name: a test must never delete the profile of the user.
    private static final String OLD = "test-profile.ovpn";

    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final File file = new File(context.getFilesDir(), FILE);
    private final File oldProfile = new File(context.getFilesDir(), OLD);
    private final SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);

    @Before
    @After
    public void clean() {
        file.delete();
        oldProfile.delete();
        prefs.edit().clear().commit();
    }

    private ServerStore open() {
        return new ServerStore(context, FILE, PREFS, OLD);
    }

    @Test
    public void serversSurviveARestartAndPasswordsAreEncrypted() throws Exception {
        ServerStore store = open();
        assertNull(store.selected());
        Server a = new Server(VpnProtocol.SSTP);
        a.name = "سرور من";
        a.config = "vpn.example.com:4433";
        a.password = "top-secret";
        a.pin = "AA:BB";
        store.put(a);
        Server b = new Server(VpnProtocol.OPENVPN);
        b.legacy = true;
        store.put(b);
        store.select(b.id);

        assertFalse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).contains("top-secret"));
        ServerStore again = open();
        assertEquals(b.id, again.selected().id);
        assertTrue(again.selected().legacy);
        Server a2 = again.find(a.id);
        assertEquals("سرور من", a2.name);
        assertEquals("top-secret", a2.password);
        assertEquals("AA:BB", a2.pin);

        again.remove(b.id);
        assertEquals("falls back to what is left", a.id, again.selected().id);
        assertEquals(1, open().list().size());
    }

    private static Server listed(String name, String config) {
        Server s = new Server(VpnProtocol.V2RAY);
        s.name = name;
        s.config = config;
        return s;
    }

    @Test
    public void aSubscriptionIsReplacedInPlace() throws Exception {
        String url = "https://example.com/sub";
        ServerStore store = open();
        store.replaceSource(url, Arrays.asList(listed("A", "a"), listed("B", "b")));
        store.put(listed("own", "b"));
        Server b = store.list().get(1);
        b.pin = "AA";
        store.put(b);
        store.select(b.id);

        store.replaceSource(url, Arrays.asList(listed("C", "c"), listed("B2", "b")));
        StringBuilder names = new StringBuilder();
        for (Server s : open().list()) names.append(s.name).append(' ');
        assertEquals("C B2 own ", names.toString());
        assertEquals("still the same server", b.id, open().selected().id);
        assertEquals("AA", open().selected().pin);

        store.remove(new HashSet<>(Arrays.asList(store.list().get(0).id, b.id)));
        assertEquals("own", open().selected().name);

        store.removeSource(url);
        assertEquals("own", open().selected().name);
        assertEquals(1, open().list().size());
    }

    @Test
    public void versionOneIsTakenOver() throws Exception {
        try (FileOutputStream out = new FileOutputStream(oldProfile)) {
            out.write("client\nremote vpn.example.com 1194 udp\n".getBytes(StandardCharsets.UTF_8));
        }
        prefs.edit().putString("profile_name", "work.ovpn").putString("user", "joe")
                .putString("password", SecretBox.seal("pw1")).putString("protocol", "SSTP")
                .putString("sstp_server", "1.2.3.4:4433").putString("sstp_user", "ann")
                .putString("sstp_password", SecretBox.seal("pw2"))
                .putString("sstp_pin_server", "1.2.3.4:4433").putString("sstp_pin", "CC").commit();

        ServerStore store = open();
        assertEquals(2, store.list().size());
        Server work = store.list().get(0);
        assertEquals("work", work.name);
        assertEquals("joe", work.user);
        assertEquals("pw1", work.password);
        assertTrue(work.config.contains("remote vpn.example.com"));
        Server sstp = store.selected();
        assertEquals(VpnProtocol.SSTP, sstp.protocol);
        assertEquals("1.2.3.4:4433", sstp.config);
        assertEquals("ann", sstp.user);
        assertEquals("pw2", sstp.password);
        assertEquals("CC", sstp.pin);
        assertFalse(oldProfile.exists());
        assertFalse(prefs.contains("password"));
        assertEquals("only once", 2, open().list().size());
    }
}
