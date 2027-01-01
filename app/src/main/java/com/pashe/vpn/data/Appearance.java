package com.pashe.vpn.data;

import android.app.LocaleManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.LocaleList;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Language and theme of the app. */
public final class Appearance {

    /** As in res/xml/locales_config.xml; the first one is the default. */
    public static final List<String> LANGUAGES = Collections.unmodifiableList(Arrays.asList("en", "fa", "de", "ar"));
    public static final List<Integer> THEMES = Collections.unmodifiableList(Arrays.asList(
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, AppCompatDelegate.MODE_NIGHT_NO,
            AppCompatDelegate.MODE_NIGHT_YES));

    private static final String THEME = "theme";
    private static final String LANGUAGE_SET = "language_set";
    private static final String LANGUAGE_ASKED = "language_asked";

    private Appearance() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("appearance", Context.MODE_PRIVATE);
    }

    /** Before the first screen. */
    public static void start(Context c) {
        AppCompatDelegate.setDefaultNightMode(theme(c));
        SharedPreferences prefs = prefs(c);
        if (prefs.getBoolean(LANGUAGE_SET, false)) return;
        prefs.edit().putBoolean(LANGUAGE_SET, true).apply();
        // English at first, whatever the phone speaks. Android 13 keeps the language
        // itself, and AppCompat can only reach that once there is a screen.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            LocaleManager m = c.getSystemService(LocaleManager.class);
            if (m.getApplicationLocales().isEmpty()) {
                m.setApplicationLocales(LocaleList.forLanguageTags(LANGUAGES.get(0)));
            }
        } else {
            setLanguage(LANGUAGES.get(0));
        }
    }

    /** Whether the user has said at the first start which language they want. */
    public static boolean asked(Context c) {
        return prefs(c).getBoolean(LANGUAGE_ASKED, false);
    }

    public static void setAsked(Context c) {
        prefs(c).edit().putBoolean(LANGUAGE_ASKED, true).apply();
    }

    public static String language() {
        LocaleListCompat l = AppCompatDelegate.getApplicationLocales();
        String current = l.isEmpty() ? "" : l.get(0).getLanguage();
        return LANGUAGES.contains(current) ? current : LANGUAGES.get(0);
    }

    /** The open screens are drawn again at once. */
    public static void setLanguage(String language) {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(language));
    }

    public static int theme(Context c) {
        int t = prefs(c).getInt(THEME, THEMES.get(0));
        return THEMES.contains(t) ? t : THEMES.get(0);
    }

    public static void setTheme(Context c, int theme) {
        prefs(c).edit().putInt(THEME, theme).apply();
        AppCompatDelegate.setDefaultNightMode(theme);
    }
}
