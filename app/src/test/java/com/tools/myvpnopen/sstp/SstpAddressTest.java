package com.tools.myvpnopen.sstp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class SstpAddressTest {

    private static String parse(String s) {
        SstpAddress a = SstpAddress.parse(s);
        return a == null ? null : a.host + " " + a.port;
    }

    @Test
    public void separatePort() {
        assertEquals("vpn.example.com:4433", SstpAddress.parse("vpn.example.com").withPort(4433).toString());
        assertEquals("vpn.example.com", SstpAddress.parse("vpn.example.com").withPort(443).toString());
        assertEquals("[2001:db8::1]:444", SstpAddress.parse("2001:db8::1").withPort(444).toString());
        // Pasted with the address, while the field still shows the default.
        assertEquals("1.2.3.4:4433", SstpAddress.parse("1.2.3.4:4433").withPort(443).toString());
        assertEquals(4433, SstpAddress.parsePort("4433"));
        for (String bad : new String[]{"", "0", "65536", "-1", "x"}) assertEquals(0, SstpAddress.parsePort(bad));
    }

    @Test
    public void addresses() {
        assertEquals("vpn.example.com 443", parse(" vpn.example.com "));
        assertEquals("1.2.3.4 4433", parse("1.2.3.4:4433"));
        assertEquals("vpn.example.com 8443", parse("https://vpn.example.com:8443/"));
        assertEquals("2001:db8::1 443", parse("2001:db8::1"));
        assertEquals("2001:db8::1 444", parse("[2001:db8::1]:444"));
        for (String bad : new String[]{"", "a b", "host:", "host:0", "host:99999", "host/path", "[::1", "a\r\nX: y"}) {
            assertNull(bad, parse(bad));
        }
        assertEquals("[2001:db8::1]:444", SstpAddress.parse("[2001:db8::1]:444").toString());
    }
}
