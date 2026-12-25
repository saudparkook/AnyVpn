package com.tools.myvpnopen.v2ray;

import com.tools.myvpnopen.data.Download;

import java.io.IOException;

/** A web address that lists servers. */
public final class Subscription {

    private static final int MAX_SIZE = 5 * 1024 * 1024;

    private Subscription() {
    }

    public static V2rayConfig.Found fetch(String address) throws IOException {
        return V2rayConfig.find(Download.fetch(address, MAX_SIZE).text);
    }
}
