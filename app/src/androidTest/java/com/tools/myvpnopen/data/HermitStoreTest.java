package com.tools.myvpnopen.data;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.tools.myvpnopen.hermit.HermitBox;
import com.tools.myvpnopen.hermit.HermitContent;
import com.tools.myvpnopen.hermit.HermitKeys;
import com.tools.myvpnopen.hermit.HermitRules;
import com.tools.myvpnopen.hermit.PhoneCode;
import com.tools.myvpnopen.vpn.SplitTunnel;
import com.tools.myvpnopen.vpn.VpnProtocol;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;

/** The way of a hermit configuration from the seller to the storage of the customer. */
@RunWith(AndroidJUnit4.class)
public class HermitStoreTest {

    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final File file = new File(context.getFilesDir(), "test-hermit.json");

    @Before
    @After
    public void clean() {
        file.delete();
        context.getSharedPreferences("test-hermit", Context.MODE_PRIVATE).edit().clear().commit();
    }

    private ServerStore store() {
        return new ServerStore(context, file.getName(), "test-hermit", "test-hermit-none.ovpn");
    }

    @Test
    public void fromSellerToCustomer() throws Exception {
        Server s = new Server(VpnProtocol.SSTP);
        s.name = "shop";
        s.config = "secret.example.com";
        s.user = "sellername";
        s.password = "sellerpass";
        s.hermit = new HermitRules("id", SplitTunnel.Mode.ONLY_SELECTED,
                Collections.singletonMap("org.telegram.messenger", "Telegram"), "hello", "https://example.com",
                true, 4_000_000_000_000L, 1, new byte[]{1, 2}, false);
        HermitKeys keys = HermitKeys.get(context);
        String text = HermitKeys.seal(HermitContent.write(s), "pass", PhoneCode.parse(keys.code()));
        assertFalse(text.contains("secret"));
        try {
            keys.open(text, "wrong");
            fail("opened");
        } catch (HermitBox.BoxException e) {
            assertEquals(HermitBox.Problem.WRONG_PASSWORD, e.problem);
        }
        // Read back from the storage of the phone, as after a restart.
        Server got = HermitContent.read(HermitKeys.get(context).open(text, "pass"));
        got.seen = 77;
        store().put(got);

        String saved = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        for (String secret : new String[]{"secret.example", "sellername", "sellerpass", "telegram", "example.com"}) {
            assertFalse(secret, saved.contains(secret));
        }
        Server again = store().list().get(0);
        assertEquals("secret.example.com", again.config);
        assertEquals("sellerpass", again.password);
        assertEquals(SplitTunnel.Mode.ONLY_SELECTED, again.hermit.splitMode);
        assertArrayEquals(new byte[]{1, 2}, again.hermit.image);
        assertEquals(77, again.seen);
        assertEquals("", again.address);
    }

    @Test
    public void unreadableStaysLockedAndIsKept() throws Exception {
        Files.write(file.toPath(), ("[{\"id\":\"x\",\"protocol\":\"V2RAY\",\"name\":\"n\",\"hermit\":\"AAAA\"}]")
                .getBytes(StandardCharsets.UTF_8));
        ServerStore store = store();
        Server s = store.find("x");
        assertTrue(s.hermit.unreadable);
        s.name = "m";
        store.put(s);
        assertTrue(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).contains("\"hermit\":\"AAAA\""));
        assertTrue(store().find("x").hermit.unreadable);
    }
}
