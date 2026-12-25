package com.tools.myvpnopen.sstp;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

/** Test vectors from RFC 1320, RFC 2759 section 9.2 and RFC 3079 section 3.5. */
public class MsChapV2Test {

    static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02X", x));
        return s.toString();
    }

    @Test
    public void md4() {
        assertEquals("31D6CFE0D16AE931B73C59D7E0C089C0", hex(Md4.digest(new byte[0])));
        assertEquals("A448017AAF21D8525FC10AE87AA6729D", hex(Md4.digest("abc".getBytes(StandardCharsets.US_ASCII))));
        assertEquals("E33B4DDC9C38F2199C3E7B164FCC0536", hex(Md4.digest(("1234567890123456789012345678901234567890"
                + "1234567890123456789012345678901234567890").getBytes(StandardCharsets.US_ASCII))));
    }

    @Test
    public void rfcVectors() throws Exception {
        for (String user : new String[]{"User", "DOMAIN\\User"}) {
            MsChapV2 c = new MsChapV2(user, "clientPass", hex("5B5D7C7D7B3F2F3E3C2C602132262628"),
                    hex("21402324255E262A28295F2B3A337C7E"));
            assertEquals("82309ECD8D708B5EA08FAA3981CD83544233114A3D85D6DF", hex(c.ntResponse));
            assertEquals("S=407A5589115FD0D6209F510FE9C04566932CDA56", c.authenticatorResponse());
            // The RFC prints the key with which the server sends.
            assertEquals("8B7CDC149B993A1BA118CB153F56DCCB", hex(c.clientReceiveKey()));
        }
    }
}
