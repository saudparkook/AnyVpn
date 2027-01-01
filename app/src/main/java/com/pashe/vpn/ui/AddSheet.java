package com.pashe.vpn.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.transition.AutoTransition;
import androidx.transition.TransitionManager;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.pashe.vpn.R;
import com.pashe.vpn.vpn.VpnProtocol;

import java.util.function.Consumer;

/** The protocols, and below each one the ways to add a server of it. */
final class AddSheet {

    private static final int ANIMATION_MS = 150;

    private final MainActivity activity;
    private final BottomSheetDialog sheet;
    private final ViewGroup protocols;
    /** The card whose ways are shown, or null. */
    private View open;

    AddSheet(MainActivity activity) {
        this.activity = activity;
        sheet = new BottomSheetDialog(activity);
        sheet.setContentView(R.layout.sheet_add);
        // The list grows when a protocol is opened; half of it would be out of sight.
        sheet.getBehavior().setSkipCollapsed(true);
        sheet.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        protocols = sheet.findViewById(R.id.protocols);

        LinkImporter links = activity.links();
        ProfileImporter files = activity.importer();

        ViewGroup v2ray = protocol(VpnProtocol.V2RAY, R.drawable.ic_link, R.string.add_v2ray_hint);
        method(v2ray, R.drawable.ic_paste, R.string.add_paste, () -> paste(links::add));
        method(v2ray, R.drawable.ic_qr, R.string.add_qr, links::scan);
        method(v2ray, R.drawable.ic_refresh, R.string.add_subscription, () -> Dialogs.ask(activity,
                activity.getString(R.string.add_subscription), activity.getString(R.string.add_subscription_message),
                "", links::add));
        method(v2ray, R.drawable.ic_edit, R.string.add_type,
                () -> activity.startActivity(LinkActivity.type(activity, VpnProtocol.V2RAY)));

        ViewGroup wireGuard = protocol(VpnProtocol.WIREGUARD, R.drawable.ic_vpn, R.string.add_wireguard_hint);
        method(wireGuard, R.drawable.ic_file, R.string.add_conf, files::pick);
        method(wireGuard, R.drawable.ic_paste, R.string.add_paste, () -> paste(links::add));
        method(wireGuard, R.drawable.ic_qr, R.string.add_qr, links::scan);
        method(wireGuard, R.drawable.ic_edit, R.string.add_type,
                () -> activity.startActivity(LinkActivity.type(activity, VpnProtocol.WIREGUARD)));

        ViewGroup openVpn = protocol(VpnProtocol.OPENVPN, R.drawable.ic_lock, R.string.add_openvpn_hint);
        method(openVpn, R.drawable.ic_file, R.string.add_ovpn, files::pick);
        method(openVpn, R.drawable.ic_link, R.string.add_ovpn_link, () -> Dialogs.ask(activity,
                activity.getString(R.string.add_ovpn_link), activity.getString(R.string.add_ovpn_link_message),
                "", files::add));
        method(openVpn, R.drawable.ic_paste, R.string.add_paste, () -> paste(files::add));
        method(openVpn, R.drawable.ic_qr, R.string.add_qr, files::scan);

        ViewGroup hermit = protocol("hermit", activity.getString(R.string.hermit_short), R.drawable.ic_verified, R.string.add_hermit_hint);
        method(hermit, R.drawable.ic_file, R.string.add_hermit, () -> HermitActivity.pick(activity));
        method(hermit, R.drawable.ic_paste, R.string.add_paste, () -> paste(links::add));
        method(hermit, R.drawable.ic_info, R.string.phone_code, () -> HermitTexts.showCode(activity));

        ViewGroup sstp = protocol(VpnProtocol.SSTP, R.drawable.ic_servers, R.string.add_sstp_hint);
        method(sstp, R.drawable.ic_edit, R.string.add_sstp_type,
                () -> activity.startActivity(ServerActivity.newSstp(activity)));
    }

    void show() {
        sheet.show();
    }

    /** Returns the place for its ways. */
    private ViewGroup protocol(VpnProtocol p, int icon, int hint) {
        return protocol(p, p.title, icon, hint);
    }

    private ViewGroup protocol(Object tag, String title, int icon, int hint) {
        View card = activity.getLayoutInflater().inflate(R.layout.item_add_protocol, protocols, false);
        ((ImageView) card.findViewById(R.id.icon)).setImageResource(icon);
        ((TextView) card.findViewById(R.id.name)).setText(title);
        ((TextView) card.findViewById(R.id.hint)).setText(hint);
        ((ImageView) card.findViewById(R.id.arrow)).setImageResource(R.drawable.ic_expand);
        View header = card.findViewById(R.id.protocol);
        header.setTag(tag);
        header.setOnClickListener(v -> toggle(card));
        protocols.addView(card);
        expand(card, false);
        return card.findViewById(R.id.methods);
    }

    private void method(ViewGroup to, int icon, int text, Runnable action) {
        TextView row = (TextView) activity.getLayoutInflater().inflate(R.layout.item_add_method, to, false);
        row.setText(text);
        row.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
        row.setOnClickListener(v -> {
            sheet.dismiss();
            action.run();
        });
        to.addView(row);
    }

    private void toggle(View card) {
        TransitionManager.beginDelayedTransition(protocols, new AutoTransition().setDuration(ANIMATION_MS));
        View before = open;
        open = null;
        if (before != null) expand(before, false);
        if (before != card) {
            expand(card, true);
            open = card;
        }
    }

    private void expand(View card, boolean on) {
        card.findViewById(R.id.methods).setVisibility(on ? View.VISIBLE : View.GONE);
        card.findViewById(R.id.arrow).setRotation(on ? 180 : 0);
        ViewCompat.setStateDescription(card.findViewById(R.id.protocol),
                activity.getString(on ? R.string.opened : R.string.closed));
    }

    private void paste(Consumer<String> to) {
        ClipData clip = activity.getSystemService(ClipboardManager.class).getPrimaryClip();
        CharSequence text = clip == null || clip.getItemCount() == 0 ? "" : clip.getItemAt(0).coerceToText(activity);
        if (text == null || text.toString().trim().isEmpty()) {
            Dialogs.message(activity, activity.getString(R.string.clipboard_empty));
        } else {
            to.accept(text.toString());
        }
    }
}
