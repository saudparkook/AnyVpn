package com.wireguard.android.backend;

/**
 * The functions of libwg-go.so (wireguard-go), which looks for them under exactly this name.
 *
 * The library is the official build out of com.wireguard.android:tunnel:1.0.20260102 (Maven
 * Central, SHA-256 of the AAR 2b9c16db026496123e4db695d26d03d1958a201096c7c4c89b21077dc70f3119).
 * The Java part of that package is left out: it brings its own VpnService, which knows
 * nothing of our split tunnelling. Only for WgCoreService, which says why.
 */
public final class GoBackend {

    static {
        System.loadLibrary("wg-go");
    }

    private GoBackend() {
    }

    /** Takes over the file descriptor. Returns a handle, or a negative number on failure. */
    public static native int wgTurnOn(String name, int tunFd, String settings);

    public static native void wgTurnOff(int handle);

    public static native int wgGetSocketV4(int handle);

    public static native int wgGetSocketV6(int handle);

    /** Counters and times, but also the private key: never log it. */
    public static native String wgGetConfig(int handle);

    public static native String wgVersion();
}
