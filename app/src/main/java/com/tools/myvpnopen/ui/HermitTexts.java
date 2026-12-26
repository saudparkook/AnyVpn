package com.tools.myvpnopen.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.hermit.HermitKeys;
import com.tools.myvpnopen.hermit.HermitRules;
import com.tools.myvpnopen.vpn.SplitTunnel;

import java.security.GeneralSecurityException;
import java.text.DateFormat;
import java.util.Date;

/** Says in words what a hermit configuration does. */
final class HermitTexts {

    private static final int MAX_SIDE = 1600;

    private HermitTexts() {
    }

    static String date(long time) {
        return DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(time));
    }

    static String validity(Context c, Server s) {
        HermitRules r = s.hermit;
        if (r.unreadable) return c.getString(R.string.hermit_lost_short);
        if (r.expires == 0) return c.getString(R.string.hermit_unlimited);
        return r.expired(System.currentTimeMillis(), s.seen) ? c.getString(R.string.hermit_expired_short)
                // It ends with the first moment of the next day.
                : c.getString(R.string.hermit_until, date(r.expires - 1));
    }

    static String apps(Context c, HermitRules r) {
        String names = String.join(c.getString(R.string.list_comma), r.apps.values());
        return r.splitMode == SplitTunnel.Mode.ALL ? c.getString(R.string.hermit_apps_all)
                : c.getString(r.splitMode == SplitTunnel.Mode.ONLY_SELECTED
                ? R.string.hermit_apps_only : R.string.hermit_apps_except, names);
    }

    /** For the user to agree to before it is added. */
    static String describe(Context c, Server s) {
        HermitRules r = s.hermit;
        StringBuilder b = new StringBuilder();
        line(b, validity(c, s));
        if (r.splitMode != null) line(b, apps(c, r) + " " + c.getString(R.string.hermit_apps_fixed));
        if (!r.notice.isEmpty() || r.image != null) line(b, c.getString(R.string.hermit_shows_notice));
        if (!r.link.isEmpty()) {
            line(b, c.getString(r.openLink ? R.string.hermit_opens_link : R.string.hermit_shows_link, r.link));
        }
        if (r.ownLogin) line(b, c.getString(R.string.hermit_asks_login));
        line(b, c.getString(R.string.hermit_hidden));
        return b.toString();
    }

    private static void line(StringBuilder b, String text) {
        if (b.length() > 0) b.append("\n\n");
        b.append("• ").append(text);
    }

    /** Null for no image or a broken one. The size is not trusted: the file came from somebody else. */
    static Bitmap image(byte[] jpeg) {
        if (jpeg == null) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        o.inJustDecodeBounds = false;
        o.inSampleSize = 1;
        while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > MAX_SIDE) o.inSampleSize *= 2;
        return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
    }

    /** The code with which a seller can make a configuration that only this phone opens. */
    static void showCode(Activity activity) {
        new Thread(() -> {
            String code;
            try {
                code = HermitKeys.get(activity.getApplicationContext()).code();
            } catch (GeneralSecurityException e) {
                code = null;
            }
            String text = code;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (text == null) {
                    Dialogs.message(activity, activity.getString(R.string.phone_code_failed));
                    return;
                }
                new MaterialAlertDialogBuilder(activity)
                        .setTitle(R.string.phone_code)
                        .setMessage(activity.getString(R.string.phone_code_message, text))
                        .setPositiveButton(R.string.copy, (d, w) ->
                                Exporter.copy(activity, text, R.string.phone_code_copied))
                        .setNegativeButton(R.string.close, null)
                        .show();
            });
        }, "phone-code").start();
    }
}
