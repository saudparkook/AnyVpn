package com.tools.myvpnopen.ui;

import android.content.Context;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Settings;
import com.tools.myvpnopen.free.FreeLists.Region;

import java.io.IOException;

/** Turns the public free servers on, after a warning, and off. */
final class FreeDialog {

    private static final Region[] REGIONS = {null, Region.IRAN, Region.RUSSIA, Region.OTHER};
    private static final int[] NAMES = {R.string.free_off, R.string.free_iran, R.string.free_russia,
            R.string.free_other};

    private FreeDialog() {
    }

    static int name(Region region) {
        for (int i = 0; i < REGIONS.length; i++) if (REGIONS[i] == region) return NAMES[i];
        return NAMES[0];
    }

    static void show(MainActivity a) {
        if (FreeServers.get(a).region() != null) {
            choose(a);
            return;
        }
        new MaterialAlertDialogBuilder(a)
                .setTitle(R.string.free)
                .setMessage(R.string.free_warning)
                .setPositiveButton(R.string.free_agree, (d, w) -> choose(a))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private static void choose(MainActivity a) {
        FreeServers free = FreeServers.get(a);
        Region now = free.region();
        // Off is no choice while it is off.
        int skip = now == null ? 1 : 0;
        String[] names = new String[NAMES.length - skip];
        int current = -1;
        for (int i = 0; i < names.length; i++) {
            names[i] = a.getString(NAMES[i + skip]);
            if (now != null && REGIONS[i + skip] == now) current = i;
        }
        int checked = current;
        new MaterialAlertDialogBuilder(a)
                .setTitle(R.string.free_where)
                .setSingleChoiceItems(names, checked, (d, i) -> {
                    d.dismiss();
                    if (i == checked) return;
                    if (REGIONS[i + skip] == null) confirmOff(a);
                    else set(a, REGIONS[i + skip]);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** The name of the group with the servers of a region. */
    static String group(Context c, Region region) {
        return c.getString(R.string.free_group, c.getString(region == Region.IRAN ? R.string.region_iran
                : region == Region.RUSSIA ? R.string.region_russia : R.string.region_other));
    }

    private static void confirmOff(MainActivity a) {
        new MaterialAlertDialogBuilder(a)
                .setMessage(R.string.free_off_message)
                .setPositiveButton(R.string.free_off_yes, (d, w) -> set(a, null))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private static void set(MainActivity a, Region region) {
        if (region == null) {
            try {
                FreeServers.get(a).turnOff();
            } catch (IOException e) {
                Dialogs.message(a, a.getString(R.string.error_save, e.getMessage()));
            }
        } else {
            FreeServers.get(a).turnOn(region);
            new Settings(a).setGroup(FreeServers.source(region));
        }
        // Draws the section again, whichever it is.
        a.refresh(region != null);
    }
}
