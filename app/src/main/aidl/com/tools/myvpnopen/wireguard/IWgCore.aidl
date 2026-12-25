package com.tools.myvpnopen.wireguard;

import android.os.ParcelFileDescriptor;

/** The WireGuard core in its own process, see WgCoreService. */
interface IWgCore {
    String version();

    /** Returns a handle, or a negative number on failure. */
    int turnOn(in ParcelFileDescriptor tun, String settings);

    void turnOff(int handle);

    /** Counters and handshake times as "name=value" lines, or null. */
    String state(int handle);
}
