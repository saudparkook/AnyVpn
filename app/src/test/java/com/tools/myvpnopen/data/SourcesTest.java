package com.tools.myvpnopen.data;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

public class SourcesTest {

    @Test
    public void aSubscriptionIsNamedByTheBestThatIsKnown() {
        assertEquals("My shop", Sources.nameOf("https://a.example/sub/x#My%20shop", "Title"));
        assertEquals("Title", Sources.nameOf("https://a.example/sub/x", " Title\n"));
        assertEquals("a.example", Sources.nameOf("https://a.example:8443/sub/secret?token=1", ""));
        assertEquals("the login is not shown", "a.example", Sources.nameOf("https://joe:pw@a.example/x", ""));
        assertEquals("100%", Sources.nameOf("https://a.example/#100%", ""));
        assertEquals(41, Sources.nameOf("https://a.example", new String(new char[90]).replace('\0', 'x')).length());
    }

    @Test
    public void theTitleMayBeEncoded() {
        assertEquals("", Download.title(null));
        assertEquals("Shop", Download.title(" Shop "));
        assertEquals("فروشگاه", Download.title("base64:"
                + Base64.getEncoder().encodeToString("فروشگاه".getBytes(StandardCharsets.UTF_8))));
        assertEquals("", Download.title("base64:???"));
    }
}
