package com.tools.myvpnopen.vpn;

import android.content.pm.PackageManager;
import android.net.VpnService;

import java.util.Collection;
import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/** Decides which apps use the tunnel. Shared by every VPN protocol. */
public final class SplitTunnel {

    public enum Mode {
        /** Every app uses the VPN. */
        ALL,
        /** Only the selected apps use the VPN. */
        ONLY_SELECTED,
        /** Every app except the selected ones uses the VPN. */
        EXCEPT_SELECTED
    }

    /** Raised when "only selected" has nothing left to select. */
    public static final class NoAppsException extends Exception {
    }

    /** At most one of the two sets is non-empty: Android refuses to mix them. */
    static final class Rules {
        final Set<String> allowed;
        final Set<String> disallowed;

        Rules(Set<String> allowed, Set<String> disallowed) {
            this.allowed = allowed;
            this.disallowed = disallowed;
        }
    }

    private SplitTunnel() {
    }

    static Rules resolve(Mode mode, Collection<String> selected, Predicate<String> installed,
                         String ownPackage) throws NoAppsException {
        Set<String> apps = new TreeSet<>();
        for (String app : selected) {
            if (!app.equals(ownPackage) && installed.test(app)) apps.add(app);
        }
        if (mode == Mode.ONLY_SELECTED) {
            // An empty allow list means "all apps" to Android, which is the
            // exact opposite of what was asked for.
            if (apps.isEmpty()) throw new NoAppsException();
            return new Rules(apps, Collections.emptySet());
        }
        if (mode == Mode.ALL) apps.clear();
        // Our own server name lookups must work while the tunnel is down.
        apps.add(ownPackage);
        return new Rules(Collections.emptySet(), apps);
    }

    public static void apply(VpnService.Builder builder, Mode mode, Collection<String> selected,
                             PackageManager pm, String ownPackage)
            throws NoAppsException, PackageManager.NameNotFoundException {
        Rules rules = resolve(mode, selected, app -> isInstalled(pm, app), ownPackage);
        for (String app : rules.allowed) builder.addAllowedApplication(app);
        for (String app : rules.disallowed) builder.addDisallowedApplication(app);
    }

    public static boolean anyInstalled(Collection<String> apps, PackageManager pm) {
        for (String app : apps) if (isInstalled(pm, app)) return true;
        return false;
    }

    private static boolean isInstalled(PackageManager pm, String app) {
        try {
            pm.getApplicationInfo(app, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
}
