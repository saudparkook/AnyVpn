package com.pashe.vpn;

import android.app.Application;

import com.pashe.vpn.data.Appearance;

public final class PasheApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        // The process of the WireGuard core has no screens.
        if (!isCoreProcess()) Appearance.start(this);
    }

    private static boolean isCoreProcess() {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/self/cmdline"))) {
            String name = r.readLine();
            return name != null && name.contains(":wireguard");
        } catch (java.io.IOException e) {
            return false;
        }
    }
}
