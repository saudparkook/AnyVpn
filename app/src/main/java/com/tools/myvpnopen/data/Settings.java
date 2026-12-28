package com.tools.myvpnopen.data;

import android.content.Context;
import android.content.SharedPreferences;

import com.tools.myvpnopen.vpn.SplitTunnel;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Choices that apply to every server. */
public final class Settings {

    private static final String MODE = "split_mode";
    private static final String APPS = "split_apps";

    private static final String GROUP = "server_group";
    private static final String AUTO_SWITCH = "auto_switch";

    private final SharedPreferences prefs;

    public Settings(Context context) {
        prefs = context.getSharedPreferences("vpn", Context.MODE_PRIVATE);
    }

    public SplitTunnel.Mode splitMode() {
        try {
            return SplitTunnel.Mode.valueOf(prefs.getString(MODE, SplitTunnel.Mode.ALL.name()));
        } catch (IllegalArgumentException e) {
            return SplitTunnel.Mode.ALL;
        }
    }

    public void setSplitMode(SplitTunnel.Mode mode) {
        prefs.edit().putString(MODE, mode.name()).apply();
    }

    /** Each mode has its own list: the two mean opposite things. */
    public Set<String> splitApps(SplitTunnel.Mode mode) {
        return new HashSet<>(prefs.getStringSet(APPS + mode.name(), Collections.emptySet()));
    }

    public void setSplitApps(SplitTunnel.Mode mode, Set<String> apps) {
        prefs.edit().putStringSet(APPS + mode.name(), new HashSet<>(apps)).apply();
    }

    /** The part of the server list that is shown; empty for all of it. */
    public String group() {
        return prefs.getString(GROUP, "");
    }

    public void setGroup(String group) {
        prefs.edit().putString(GROUP, group).apply();
    }

    /** Whether choosing another server during a session switches to it without asking. */
    public boolean autoSwitch() {
        return prefs.getBoolean(AUTO_SWITCH, false);
    }

    public void setAutoSwitch(boolean on) {
        prefs.edit().putBoolean(AUTO_SWITCH, on).apply();
    }
}
