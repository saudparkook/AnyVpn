package com.tools.myvpnopen.openvpn;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.tools.myvpnopen.vpn.Credentials;

import org.junit.Test;
import org.junit.runner.RunWith;

/** Exercises the native library on a device. */
@RunWith(AndroidJUnit4.class)
public class OpenVpnCoreTest {

    private static final String PROFILE = "client\ndev tun\nremote vpn.example.com 1194 udp\n"
            + "auth-user-pass\n<ca>\n-----BEGIN CERTIFICATE-----\nAA==\n-----END CERTIFICATE-----\n</ca>\n";

    @Test
    public void cryptoSelfTestRuns() {
        assertFalse(ProfileInfo.coreSelfTest().startsWith("FAILED"));
    }

    @Test
    public void readsAProfile() {
        ProfileInfo i = ProfileInfo.parse(PROFILE, false);
        assertNull(i.error);
        assertEquals("vpn.example.com:1194 udp", i.server);
    }

    @Test
    public void rejectsGarbage() {
        assertNotNull(ProfileInfo.parse("\uD83D\uDE00 not a profile", false).error);
    }

    @Test
    public void sessionCanBeStoppedBeforeItRuns() {
        OpenVpnEngine e = new OpenVpnEngine(PROFILE, false, new Credentials());
        e.stop();
        assertNull(e.run(null).error);
    }
}
