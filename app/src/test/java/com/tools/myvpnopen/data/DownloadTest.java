package com.tools.myvpnopen.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.net.URL;

public class DownloadTest {

    @Test
    public void onlyHttps() {
        assertTrue(Download.isAddress(" https://a.com/x.ovpn\n"));
        assertFalse(Download.isAddress("http://a.com/x.ovpn"));
        assertFalse(Download.isAddress("client\nremote a.com https://b.com"));
    }

    @Test
    public void namesTheFile() throws Exception {
        URL url = new URL("https://vpn.example.com/get/My%20office.ovpn?key=1");
        assertEquals("My office.ovpn", Download.name(null, url));
        assertEquals("a b.ovpn", Download.name("attachment; filename=\"a b.ovpn\"", url));
        assertEquals("ab.ovpn", Download.name("attachment;filename=ab.ovpn; size=3", url));
        assertEquals("no folders", "x.ovpn", Download.name("attachment; filename=\"../../x.ovpn\"", url));
        assertEquals("no tokens", "vpn.example.com", Download.name("inline", new URL("https://vpn.example.com/rest/Zq81kd")));
    }
}
