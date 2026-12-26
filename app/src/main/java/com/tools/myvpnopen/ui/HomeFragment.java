package com.tools.myvpnopen.ui;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.format.Formatter;
import android.view.View;
import android.widget.Chronometer;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.data.ServerStore;
import com.tools.myvpnopen.data.Settings;
import com.tools.myvpnopen.hermit.HermitRules;
import com.tools.myvpnopen.vpn.SplitTunnel;
import com.tools.myvpnopen.vpn.TunnelVpnService;
import com.tools.myvpnopen.vpn.VpnState;

/** The connect button and what it will do. */
public class HomeFragment extends Fragment {

    private MaterialCardView connect;
    private ImageView icon;
    private View progress;
    private TextView state;
    private TextView detail;
    private Chronometer time;
    private View traffic;
    private TextView received;
    private TextView sent;
    private TextView serverName;
    private TextView serverDetail;
    private View splitCard;
    private View splitArrow;
    private TextView split;
    private View hermitCard;
    private ImageView hermitImage;
    private TextView hermitNotice;
    private View hermitLink;
    /** The rules on the screen. */
    private HermitRules shown;

    public HomeFragment() {
        super(R.layout.fragment_home);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle saved) {
        connect = view.findViewById(R.id.connect);
        icon = view.findViewById(R.id.connect_icon);
        progress = view.findViewById(R.id.progress);
        state = view.findViewById(R.id.state);
        detail = view.findViewById(R.id.detail);
        time = view.findViewById(R.id.time);
        traffic = view.findViewById(R.id.traffic);
        received = view.findViewById(R.id.received);
        sent = view.findViewById(R.id.sent);
        serverName = view.findViewById(R.id.server_name);
        serverDetail = view.findViewById(R.id.server_detail);
        splitCard = view.findViewById(R.id.split_card);
        splitArrow = view.findViewById(R.id.split_arrow);
        split = view.findViewById(R.id.split_summary);
        hermitCard = view.findViewById(R.id.hermit_card);
        hermitImage = view.findViewById(R.id.hermit_image);
        hermitNotice = view.findViewById(R.id.hermit_notice);
        hermitLink = view.findViewById(R.id.hermit_link);
        hermitImage.setClipToOutline(true);
        shown = null;

        MainActivity main = (MainActivity) requireActivity();
        ServerStore store = ServerStore.get(main);
        connect.setOnClickListener(v -> {
            if (VpnState.current().phase != VpnState.Phase.IDLE) TunnelVpnService.disconnect(main);
            else if (store.selected() == null) main.open(R.id.nav_servers);
            else main.connector().connect();
        });
        view.findViewById(R.id.server_card).setOnClickListener(v -> main.open(R.id.nav_servers));
        splitCard.setOnClickListener(v -> main.open(R.id.nav_split));

        VpnState.live().observe(getViewLifecycleOwner(), s -> {
            render(s);
            renderServer(store, s);
        });
        store.changes().observe(getViewLifecycleOwner(), n -> renderServer(store, VpnState.current()));
    }

    /** The server in use while there is a session, otherwise the one to be used. */
    private void renderServer(ServerStore store, VpnState s) {
        Server server = s.phase == VpnState.Phase.IDLE ? null : store.find(VpnState.serverId());
        if (server == null) server = store.selected();
        HermitRules rules = server == null ? null : server.hermit;
        renderSplit(rules);
        renderHermit(rules);
        if (server == null) {
            serverName.setText(R.string.servers_empty);
            serverDetail.setText(R.string.servers_empty_hint);
        } else {
            serverName.setText(server.name);
            serverDetail.setText(getString(R.string.server_summary, ServersFragment.badge(server),
                    server.hermit == null ? server.address : HermitTexts.validity(requireContext(), server)));
        }
    }

    private void renderSplit(HermitRules rules) {
        boolean fixed = rules != null && rules.splitMode != null;
        splitCard.setClickable(!fixed);
        splitArrow.setVisibility(fixed ? View.INVISIBLE : View.VISIBLE);
        if (fixed) {
            split.setText(HermitTexts.apps(requireContext(), rules));
            return;
        }
        Settings settings = new Settings(requireContext());
        SplitTunnel.Mode mode = settings.splitMode();
        int count = settings.splitApps(mode).size();
        if (mode == SplitTunnel.Mode.ALL) split.setText(R.string.split_all_hint);
        else split.setText(getString(mode == SplitTunnel.Mode.ONLY_SELECTED
                ? R.string.split_only_count : R.string.split_except_count, count));
    }

    /** What the seller of the configuration has to say. */
    private void renderHermit(HermitRules rules) {
        if (rules == shown) return;
        shown = rules;
        Bitmap image = rules == null ? null : HermitTexts.image(rules.image);
        boolean text = rules != null && !rules.notice.isEmpty();
        boolean link = rules != null && !rules.link.isEmpty();
        hermitCard.setVisibility(image != null || text || link ? View.VISIBLE : View.GONE);
        hermitImage.setImageBitmap(image);
        hermitImage.setVisibility(image != null ? View.VISIBLE : View.GONE);
        hermitNotice.setText(text ? rules.notice : "");
        hermitNotice.setVisibility(text ? View.VISIBLE : View.GONE);
        hermitLink.setVisibility(link ? View.VISIBLE : View.GONE);
        hermitLink.setOnClickListener(v -> Dialogs.browse(requireContext(), rules.link));
    }

    /** The steps the engines report, in plain words; 0 for others. */
    private static int step(String name) {
        switch (name) {
            case "RESOLVE":
                return R.string.step_resolve;
            case "CONNECTING":
                return R.string.step_connect;
            case "WAIT":
                return R.string.step_wait;
            case "GET_CONFIG":
                return R.string.step_config;
            case "ASSIGN_IP":
            case "ADD_ROUTES":
                return R.string.step_tunnel;
            case "RECONNECTING":
                return R.string.step_retry;
            default:
                return 0;
        }
    }

    private void render(VpnState s) {
        boolean on = s.phase == VpnState.Phase.CONNECTED;
        boolean idle = s.phase == VpnState.Phase.IDLE;
        int title;
        switch (s.phase) {
            case CONNECTED:
                title = R.string.state_connected;
                break;
            case CONNECTING:
                title = R.string.state_connecting;
                break;
            case WAITING_NETWORK:
                title = R.string.state_waiting_network;
                break;
            case DISCONNECTING:
                title = R.string.state_disconnecting;
                break;
            default:
                title = R.string.state_idle;
        }
        // The state is announced by screen readers; set it only when it changes.
        String text = getString(title);
        if (!text.contentEquals(state.getText())) state.setText(text);
        int step = on ? 0 : step(s.detail);
        if (step == 0) detail.setText(s.detail);
        else detail.setText(step);

        connect.setCardBackgroundColor(MaterialColors.getColor(connect, on
                ? androidx.appcompat.R.attr.colorPrimary
                : com.google.android.material.R.attr.colorPrimaryContainer));
        icon.setColorFilter(MaterialColors.getColor(icon, on
                ? com.google.android.material.R.attr.colorOnPrimary
                : com.google.android.material.R.attr.colorOnPrimaryContainer));
        connect.setContentDescription(getString(idle ? R.string.connect : R.string.disconnect));
        connect.setEnabled(s.phase != VpnState.Phase.DISCONNECTING);
        progress.setVisibility(on || idle ? View.INVISIBLE : View.VISIBLE);

        // Invisible, not gone: the button must not move when the state changes.
        time.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        traffic.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        if (on) {
            time.setBase(s.since);
            time.start();
            received.setText(Formatter.formatShortFileSize(requireContext(), s.received));
            sent.setText(Formatter.formatShortFileSize(requireContext(), s.sent));
        } else {
            time.stop();
        }
    }
}
