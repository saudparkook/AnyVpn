package com.tools.myvpnopen.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.data.ServerStore;
import com.tools.myvpnopen.v2ray.V2rayConfig;
import com.tools.myvpnopen.vpn.VpnProtocol;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** The server list, whatever the protocols. */
public class ServersFragment extends Fragment {

    private final Adapter adapter = new Adapter();
    private ServerStore store;
    /** Servers marked for deletion; only while choosing. */
    private final Set<String> marked = new HashSet<>();
    private boolean choosing;
    private final OnBackPressedCallback back = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            choose(false);
        }
    };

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
        view.findViewById(R.id.choose).setOnClickListener(v -> choose(true));
        view.findViewById(R.id.choose_close).setOnClickListener(v -> choose(false));
        view.findViewById(R.id.choose_all).setOnClickListener(v -> {
            // A second tap clears the marks again.
            boolean all = marked.size() == adapter.servers.size();
            marked.clear();
            if (!all) for (Server s : adapter.servers) marked.add(s.id);
            showMarked();
        });
        view.findViewById(R.id.choose_delete).setOnClickListener(v -> confirmDelete(new HashSet<>(marked)));
        view.findViewById(R.id.choose_export).setOnClickListener(v -> {
            List<Server> chosen = new ArrayList<>();
            for (Server s : store.list()) if (marked.contains(s.id)) chosen.add(s);
            if (chosen.size() == 1 && Exporter.supports(chosen.get(0))) new Exporter(main).show(chosen.get(0));
            else new Exporter(main).show(chosen);
        });
        main.getOnBackPressedDispatcher().addCallback(getViewLifecycleOwner(), back);
        choose(false);
        store.changes().observe(getViewLifecycleOwner(), n -> {
            adapter.refresh();
            if (choosing) {
                marked.removeIf(id -> !adapter.has(s -> s.id.equals(id)));
                if (adapter.getItemCount() == 0) choose(false);
                else showMarked();
            }
            view.findViewById(R.id.choose).setVisibility(adapter.getItemCount() == 0 ? View.GONE : View.VISIBLE);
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

    @Override
    public void onHiddenChanged(boolean hidden) {
        if (hidden && choosing) choose(false);
    }

    /** Turns the list into check boxes for deleting several servers, and back. */
    private void choose(boolean on) {
        choosing = on;
        back.setEnabled(on);
        marked.clear();
        View v = requireView();
        v.findViewById(R.id.header).setVisibility(on ? View.GONE : View.VISIBLE);
        v.findViewById(R.id.choose_header).setVisibility(on ? View.VISIBLE : View.GONE);
        v.findViewById(R.id.add).setVisibility(on ? View.GONE : View.VISIBLE);
        showMarked();
    }

    private void showMarked() {
        View v = requireView();
        ((TextView) v.findViewById(R.id.choose_count)).setText(getString(R.string.chosen, marked.size()));
        v.findViewById(R.id.choose_delete).setEnabled(!marked.isEmpty());
        v.findViewById(R.id.choose_export).setEnabled(!marked.isEmpty());
        adapter.notifyDataSetChanged();
    }

    private void toggle(String id) {
        if (!marked.remove(id)) marked.add(id);
        showMarked();
    }

    private void showMenu(View anchor, Server s) {
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        menu.inflate(R.menu.server_row);
        menu.getMenu().findItem(R.id.export).setVisible(Exporter.supports(s));
        menu.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.edit) {
                startActivity(ServerActivity.edit(requireContext(), s.id));
            } else if (id == R.id.export) {
                new Exporter((MainActivity) requireActivity()).show(s);
            } else if (id == R.id.delete) {
                confirmDelete(Collections.singleton(s.id));
            } else {
                choose(true);
                toggle(s.id);
            }
            return true;
        });
        menu.show();
    }

    private void confirmDelete(Set<String> ids) {
        String name = "";
        boolean listed = false;
        for (Server s : store.list()) {
            if (!ids.contains(s.id)) continue;
            name = s.name;
            listed |= !s.source.isEmpty();
        }
        String text = ids.size() == 1 ? getString(R.string.server_delete, name)
                : getString(R.string.servers_delete, ids.size());
        if (listed) text += "\n\n" + getString(R.string.servers_delete_listed);
        new MaterialAlertDialogBuilder(requireContext())
                .setMessage(text)
                .setPositiveButton(R.string.delete, (d, w) -> {
                    try {
                        store.remove(ids);
                        choose(false);
                    } catch (IOException e) {
                        Dialogs.message(requireActivity(), getString(R.string.error_save, e.getMessage()));
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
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
            row.radio.setVisibility(choosing ? View.GONE : View.VISIBLE);
            row.check.setVisibility(choosing ? View.VISIBLE : View.GONE);
            row.check.setChecked(marked.contains(s.id));
            row.check.setContentDescription(s.name);
            row.more.setVisibility(choosing ? View.GONE : View.VISIBLE);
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
                if (choosing) {
                    toggle(s.id);
                    return;
                }
                if (s.id.equals(selected)) return;
                store.select(s.id);
                ((MainActivity) requireActivity()).offerReconnect();
            });
            row.card.setOnLongClickListener(v -> {
                if (!choosing) choose(true);
                toggle(s.id);
                return true;
            });
            row.more.setContentDescription(getString(R.string.server_menu, s.name));
            row.more.setOnClickListener(v -> showMenu(v, s));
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
        final CompoundButton check;
        final View more;

        Row(View v) {
            super(v);
            card = (MaterialCardView) v;
            radio = v.findViewById(R.id.radio);
            name = v.findViewById(R.id.name);
            protocol = v.findViewById(R.id.protocol);
            address = v.findViewById(R.id.address);
            delay = v.findViewById(R.id.delay);
            check = v.findViewById(R.id.check);
            more = v.findViewById(R.id.more);
        }
    }
}
