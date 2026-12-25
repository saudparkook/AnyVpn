package com.tools.myvpnopen.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.data.ServerStore;
import com.tools.myvpnopen.v2ray.V2rayConfig;
import com.tools.myvpnopen.vpn.VpnProtocol;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** The server list, whatever the protocols. */
public class ServersFragment extends Fragment {

    private final Adapter adapter = new Adapter();
    private ServerStore store;

    public ServersFragment() {
        super(R.layout.fragment_servers);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle saved) {
        store = ServerStore.get(requireContext());
        RecyclerView list = view.findViewById(R.id.servers);
        list.setAdapter(adapter);
        View empty = view.findViewById(R.id.empty);
        View test = view.findViewById(R.id.test);
        View update = view.findViewById(R.id.update);
        MainActivity main = (MainActivity) requireActivity();
        view.findViewById(R.id.add).setOnClickListener(v -> showAdd());
        store.changes().observe(getViewLifecycleOwner(), n -> {
            adapter.refresh();
            empty.setVisibility(adapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
            test.setVisibility(adapter.has(s -> s.protocol == VpnProtocol.V2RAY) ? View.VISIBLE : View.GONE);
            update.setVisibility(adapter.has(s -> !s.source.isEmpty()) ? View.VISIBLE : View.GONE);
        });
        test.setOnClickListener(v -> DelayTester.start(requireContext(), store.list()));
        update.setOnClickListener(v -> main.links().updateSubscriptions());
        DelayTester.results().observe(getViewLifecycleOwner(), r -> adapter.notifyDataSetChanged());
        main.links().busy().observe(getViewLifecycleOwner(), busy -> {
            view.findViewById(R.id.busy).setVisibility(busy ? View.VISIBLE : View.INVISIBLE);
            update.setEnabled(!busy);
        });
    }

    /** The protocol; for V2Ray the one inside it, which says more. */
    static String badge(Server s) {
        return s.protocol == VpnProtocol.V2RAY ? V2rayConfig.kind(s.config) : s.protocol.title;
    }

    private void showAdd() {
        MainActivity main = (MainActivity) requireActivity();
        BottomSheetDialog sheet = new BottomSheetDialog(main);
        sheet.setContentView(R.layout.sheet_add);
        sheet.findViewById(R.id.add_openvpn).setOnClickListener(v -> {
            sheet.dismiss();
            main.importer().pick();
        });
        sheet.findViewById(R.id.add_sstp).setOnClickListener(v -> {
            sheet.dismiss();
            startActivity(ServerActivity.newSstp(main));
        });
        sheet.findViewById(R.id.add_v2ray).setOnClickListener(v -> {
            sheet.dismiss();
            startActivity(new Intent(main, LinkActivity.class));
        });
        sheet.findViewById(R.id.add_qr).setOnClickListener(v -> {
            sheet.dismiss();
            main.links().scan();
        });
        sheet.show();
    }

    private final class Adapter extends RecyclerView.Adapter<Row> {
        private List<Server> servers = new ArrayList<>();
        private String selected;

        void refresh() {
            servers = store.list();
            Server s = store.selected();
            selected = s == null ? null : s.id;
            notifyDataSetChanged();
        }

        boolean has(Predicate<Server> what) {
            return servers.stream().anyMatch(what);
        }

        @NonNull
        @Override
        public Row onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            return new Row(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_server, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Row row, int position) {
            Server s = servers.get(position);
            boolean on = s.id.equals(selected);
            row.radio.setChecked(on);
            row.radio.setContentDescription(s.name);
            row.name.setText(s.name);
            row.protocol.setText(badge(s));
            row.address.setText(s.address);
            Long ms = DelayTester.results().getValue().get(s.id);
            row.delay.setVisibility(ms == null ? View.GONE : View.VISIBLE);
            if (ms != null) {
                row.delay.setText(ms == DelayTester.RUNNING ? "…"
                        : ms < 0 ? getString(R.string.delay_failed) : getString(R.string.delay_ms, ms));
                row.delay.setTextColor(MaterialColors.getColor(row.delay, ms < 0 && ms != DelayTester.RUNNING
                        ? androidx.appcompat.R.attr.colorError
                        : com.google.android.material.R.attr.colorSecondary));
            }
            row.card.setCardBackgroundColor(MaterialColors.getColor(row.card, on
                    ? com.google.android.material.R.attr.colorSurfaceContainerHighest
                    : com.google.android.material.R.attr.colorSurfaceContainerLow));
            row.card.setOnClickListener(v -> {
                if (s.id.equals(selected)) return;
                store.select(s.id);
                ((MainActivity) requireActivity()).offerReconnect();
            });
            row.edit.setContentDescription(getString(R.string.edit_server, s.name));
            row.edit.setOnClickListener(v -> startActivity(ServerActivity.edit(requireContext(), s.id)));
        }

        @Override
        public int getItemCount() {
            return servers.size();
        }
    }

    private static final class Row extends RecyclerView.ViewHolder {
        final MaterialCardView card;
        final CompoundButton radio;
        final TextView name;
        final TextView protocol;
        final TextView address;
        final TextView delay;
        final View edit;

        Row(View v) {
            super(v);
            card = (MaterialCardView) v;
            radio = v.findViewById(R.id.radio);
            name = v.findViewById(R.id.name);
            protocol = v.findViewById(R.id.protocol);
            address = v.findViewById(R.id.address);
            delay = v.findViewById(R.id.delay);
            edit = v.findViewById(R.id.edit);
        }
    }
}
