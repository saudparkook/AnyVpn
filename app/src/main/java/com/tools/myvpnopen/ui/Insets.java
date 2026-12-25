package com.tools.myvpnopen.ui;

import android.view.View;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

public final class Insets {

    private static final int BARS = WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout();

    private Insets() {
    }

    /** Keeps content clear of the system bars and the keyboard. */
    public static void pad(View root) {
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets i = insets.getInsets(BARS | WindowInsetsCompat.Type.ime());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
    }

    /** For content above a navigation bar that cares for the bottom edge itself. */
    static void padTop(View content) {
        ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
            androidx.core.graphics.Insets i = insets.getInsets(BARS);
            v.setPadding(i.left, i.top, i.right, 0);
            return insets;
        });
    }
}
