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

    private static Server from(String config, String source) {
        Server s = new Server(VpnProtocol.V2RAY);
        s.name = s.config = config;
        s.source = source;
        return s;
    }

    @Test
    public void aSubscriptionMovesToANewAddressInPlace() throws Exception {
        ServerStore store = open();
        Server first = from("mine", "");
        Server a = from("a", "https://old.example");
        Server b = from("b", "https://old.example");
        Server last = from("last", "");
        store.addAll(Arrays.asList(first, a, b, last));
        store.replaceSource("https://old.example", "https://new.example",
                Arrays.asList(from("b", ""), from("c", "")));
        StringBuilder order = new StringBuilder();
        for (Server s : open().list()) order.append(s.config).append('|').append(s.source).append(' ');
        assertEquals("mine| b|https://new.example c|https://new.example last| ", order.toString());
        assertEquals("keeps its identity", b.id, store.list().get(1).id);
    }

    @Test
    public void freeServersGoWithoutTouchingTheOthers() throws Exception {
        ServerStore store = open();
        Server mine = from("mine", "");
        Server subscribed = from("sub", "https://s.example");
        Server free = from("free", Server.FREE);
        free.user = free.password = "vpn";
        store.addAll(Arrays.asList(mine, subscribed, free));
        store.keep(free.id);
        store.removeSource(Server.FREE);
        assertEquals(3, store.list().size());
        assertEquals(mine.id, store.list().get(0).id);
        assertEquals(subscribed.id, store.list().get(1).id);
        Server kept = open().list().get(2);
        assertEquals("free", kept.config);
        assertEquals("vpn", kept.password);
        assertEquals("", kept.source);
        assertFalse(kept.id.equals(free.id));
    }

    @Test
    public void subscriptionsHaveNamesAndTimes() {
        SharedPreferences p = context.getSharedPreferences("test-subscriptions", Context.MODE_PRIVATE);
        p.edit().clear().commit();
        try {
            Sources sources = new Sources(context, "test-subscriptions");
            java.util.List<Server> servers = Arrays.asList(from("a", "https://one.example/x"),
                    from("b", "https://one.example/y"), from("c", Server.FREE), from("d", ""));
            assertEquals(2, sources.list(servers).size());
            assertEquals("one.example", sources.list(servers).get(0).name);
            assertEquals("one.example 2", sources.list(servers).get(1).name);
            sources.loaded("https://one.example/y", "https://one.example/y", "Shop", 5);
            sources.rename("https://one.example/y", " فروشگاه ");
            sources.loaded("https://one.example/y", "https://two.example", "Other", 9);
            Sources.Source s = new Sources(context, "test-subscriptions").list(java.util.Collections.emptyList()).get(0);
            assertEquals("https://two.example", s.address);
            assertEquals("the name of the user stays", "فروشگاه", s.name);
            assertEquals(9, s.updated);
            sources.forget("https://two.example");
            assertTrue(sources.list(java.util.Collections.emptyList()).isEmpty());
        } finally {
            p.edit().clear().commit();
        }
    }
}
