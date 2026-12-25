package com.tools.myvpnopen.v2ray;

import static org.junit.Assert.assertEquals;

import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.vpn.VpnProtocol;

import org.junit.Test;

import java.util.Arrays;

public class HttpPathsTest {

    private static final String A = "b831381d-6324-4d53-ad4f-8cda48b30811";
    private static final String B = "a831381d-6324-4d53-ad4f-8cda48b30811";

    private static Server link(String id, String address, String rest) {
        Server s = new Server(VpnProtocol.V2RAY);
        s.config = "vless://" + id + "@" + address + "?type=tcp&headerType=http" + rest;
        return s;
    }

    private static Server json(String host, int port, String path) {
        Server s = new Server(VpnProtocol.V2RAY);
        s.config = "{\"outbounds\":[{\"protocol\":\"vless\",\"settings\":{\"vnext\":[{\"address\":\"" + host
                + "\",\"port\":" + port + ",\"users\":[{\"id\":\"" + B + "\"}]}]},\"streamSettings\":{\"network\":\"tcp\","
                + "\"tcpSettings\":{\"header\":{\"type\":\"http\",\"request\":{\"path\":[\"" + path + "\"]}}}}}]}";
        return s;
    }

    private static String path(Server of, Server... others) {
        Server[] all = Arrays.copyOf(others, others.length + 1);
        all[others.length] = of;
        return new HttpPaths(Arrays.asList(all)).of(of);
    }

    @Test
    public void takesThePathOfTheSameService() {
        Server de = link(A, "de.example.com:1211", "&host=x.com");
        assertEquals("/abc", path(de, json("pl.example.com", 1211, "/abc")));
        assertEquals("the same server is a better match", "/de",
                path(de, json("pl.example.com", 1211, "/abc"), json("de.example.com", 1211, "/de")));
        assertEquals("so is the same account", "/id",
                path(de, json("pl.example.com", 1211, "/abc"), link(A, "9.9.9.9:80", "&path=%2Fid")));
    }

    @Test
    public void neverTakesItFromStrangers() {
        Server de = link(A, "de.example.com:1211", "");
        assertEquals("", path(de));
        assertEquals("", path(de, json("pl.example.com", 443, "/abc"), json("de.other.com", 1211, "/abc"),
                link(B, "pl.example.com:1211", ""), new Server(VpnProtocol.SSTP)));
        assertEquals("IP addresses have no common domain", "",
                path(link(A, "10.1.1.1:80", ""), json("11.1.1.1", 80, "/abc")));
    }

    @Test
    public void whatTheUserTypedOrTheLinkSaysComesFirst() throws Exception {
        Server de = link(A, "de.example.com:1211", "");
        de.path = "/typed";
        assertEquals("/typed", path(de, json("de.example.com", 1211, "/abc")));
        assertEquals("it helps others too", "/typed", path(link(A, "nl.example.com:1211", ""), de));
        assertEquals("a complete link needs nothing", "",
                path(link(A, "de.example.com:1211", "&path=%2Fown"), json("de.example.com", 1211, "/abc")));

        assertEquals("[\"/typed\"]", V2rayLink.parse(de.config).withPath("/typed").headerRequest()
                .getJSONArray("path").toString());
        assertEquals("[\"/own\"]", V2rayLink.parse(link(A, "a.com:1", "&path=%2Fown").config).withPath("/x")
                .headerRequest().getJSONArray("path").toString());
    }
}
