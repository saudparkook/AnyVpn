package com.pashe.vpn.ui;

import android.content.Context;
import android.graphics.Rect;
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
import androidx.appcompat.widget.TooltipCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.pashe.vpn.R;
import com.pashe.vpn.data.Server;
import com.pashe.vpn.data.ServerStore;
import com.pashe.vpn.data.Settings;
import com.pashe.vpn.data.Sources;
import com.pashe.vpn.free.FreeLists.Region;
import com.pashe.vpn.v2ray.V2rayConfig;
import com.pashe.vpn.vpn.VpnProtocol;

import java.io.IOException;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** The server list, whatever the protocols. */
public class ServersFragment extends Fragment {

    private final Adapter adapter = new Adapter();
    private ServerStore store;
    /** Servers marked for deletion; only while choosing. */
    private final Set<String> marked = new HashSet<>();
    private boolean choosing;

    /** Names of groups that are no subscription; the group of a subscription is its address. */
    private static final String ALL = "";
    private static final String OWN = "own";
    private static final String HERMIT = "hermit";

    private Settings settings;
    private Sources sources;
    private FreeServers free;
    /** The group that is shown. */
    private String group = ALL;
    /** The groups and their names, as the chips show them. */
    private Map<String, String> groups = new LinkedHashMap<>();
    private String lastSelected;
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
        settings = new Settings(requireContext());
        sources = new Sources(requireContext());
        free = FreeServers.get(requireContext());
        groups.clear();
        lastSelected = null;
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
            followSelection();
            showGroups();
            adapter.refresh();
            showGroup();
            if (choosing) {
                marked.removeIf(id -> !adapter.has(s -> s.id.equals(id)));
                if (adapter.getItemCount() == 0) choose(false);
                else showMarked();
            }
            view.findViewById(R.id.choose).setVisibility(adapter.getItemCount() == 0 ? View.GONE : View.VISIBLE);
            empty.setVisibility(adapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
            boolean none = group.equals(ALL);
            ((TextView) view.findViewById(R.id.empty_title)).setText(none ? R.string.servers_empty : R.string.group_empty);
            view.findViewById(R.id.empty_hint).setVisibility(none ? View.VISIBLE : View.GONE);
            test.setVisibility(adapter.has(s -> s.protocol == VpnProtocol.V2RAY) ? View.VISIBLE : View.GONE);
        });
        test.setOnClickListener(v -> DelayTester.start(requireContext(), adapter.servers, store.list()));
        update.setOnClickListener(v -> {
            Sources.Source source = source();
            Region region = FreeServers.regionOf(group);
            if (region != null) free.search(region);
            else if (source != null) main.links().updateSubscription(source);
            else main.links().updateSubscriptions();
        });
        view.findViewById(R.id.group_menu).setOnClickListener(this::showGroupMenu);
        DelayTester.results().observe(getViewLifecycleOwner(), r -> adapter.notifyDataSetChanged());
        main.links().busy().observe(getViewLifecycleOwner(), busy -> showGroup());
        free.status().observe(getViewLifecycleOwner(), s -> showGroup());
    }

    // ---- groups ----

    private static String groupOf(Server s) {
        return s.hermit != null ? HERMIT : s.source.isEmpty() ? OWN : s.source;
    }

    /** Free servers belong to strangers, so they stay apart from the others. */
    private boolean isShown(Server s) {
        return group.equals(ALL) ? !s.isFree() : group.equals(groupOf(s));
    }

    private void open(String g) {
        if (group.equals(g)) return;
        settings.setGroup(g);
        if (choosing) choose(false);
        store.touch();
    }

    /** A server that was just added and chosen has to be in sight. */
    private void followSelection() {
        group = settings.group();
        Server s = store.selected();
        String id = s == null ? null : s.id;
        if (lastSelected != null && id != null && !id.equals(lastSelected) && !isShown(s)) {
            group = s.isFree() ? s.source : ALL;
            settings.setGroup(group);
        }
        lastSelected = id == null ? "" : id;
    }

    private void showGroups() {
        List<Server> all = store.list();
        Map<String, String> now = new LinkedHashMap<>();
        now.put(ALL, getString(R.string.group_all));
        for (Sources.Source s : sources.list(all)) now.put(s.address, s.name);
        if (all.stream().anyMatch(s -> groupOf(s).equals(OWN))) now.put(OWN, getString(R.string.group_own));
        if (all.stream().anyMatch(s -> s.hermit != null)) now.put(HERMIT, getString(R.string.hermit_short));
        // With one kind of servers there is nothing to choose from.
        if (now.size() == 2 && (now.containsKey(OWN) || now.containsKey(HERMIT))) {
            now.keySet().retainAll(Collections.singleton(ALL));
        }
        for (Region r : Region.values()) {
            String source = FreeServers.source(r);
            if (r == free.region() || all.stream().anyMatch(s -> s.source.equals(source))) {
                now.put(source, FreeDialog.group(requireContext(), r));
            }
        }
        if (!now.containsKey(group)) {
            group = ALL;
            settings.setGroup(ALL);
        }
        View v = requireView();
        v.findViewById(R.id.groups_scroll).setVisibility(now.size() > 1 ? View.VISIBLE : View.GONE);
        ChipGroup chips = v.findViewById(R.id.groups);
        if (!now.equals(groups) || !new ArrayList<>(now.keySet()).equals(new ArrayList<>(groups.keySet()))) {
            groups = now;
            chips.removeAllViews();
            for (Map.Entry<String, String> g : now.entrySet()) {
                Chip chip = (Chip) getLayoutInflater().inflate(R.layout.item_group, chips, false);
                chip.setId(View.generateViewId());
                chip.setText(g.getValue());
                chip.setTag(g.getKey());
                chip.setOnClickListener(c -> open(g.getKey()));
                chips.addView(chip);
            }
        }
        for (int i = 0; i < chips.getChildCount(); i++) {
            Chip chip = (Chip) chips.getChildAt(i);
            boolean on = group.equals(chip.getTag());
            if (on && !chip.isChecked()) {
                chip.setChecked(true);
                chip.post(() -> chip.requestRectangleOnScreen(new Rect(0, 0, chip.getWidth(), chip.getHeight())));
            }
        }
    }

    /** The subscription that is shown, or null. */
    private Sources.Source source() {
        for (Sources.Source s : sources.list(store.list())) if (s.address.equals(group)) return s;
        return null;
    }

    /** The line below the chips, and whether something is being loaded. */
    private void showGroup() {
        View v = getView();
        if (v == null) return;
        Region region = FreeServers.regionOf(group);
        boolean isFree = region != null;
        if (isFree && region == free.region()) free.searchIfOld();
        Sources.Source source = source();
        FreeServers.Status s = free.status().getValue();
        boolean busy = Boolean.TRUE.equals(((MainActivity) requireActivity()).links().busy().getValue())
                || isFree && s.running();
        // The search may be for another region.
        FreeServers.Step step = s.region == region ? s.step : FreeServers.Step.IDLE;
        v.findViewById(R.id.busy).setVisibility(busy ? View.VISIBLE : View.INVISIBLE);
        View update = v.findViewById(R.id.update);
        update.setEnabled(!busy);
        boolean any = isFree || source != null || group.equals(ALL) && !sources.list(store.list()).isEmpty();
        update.setVisibility(any ? View.VISIBLE : View.GONE);
        CharSequence label = getString(isFree ? R.string.free_search : R.string.subscription_update);
        update.setContentDescription(label);
        TooltipCompat.setTooltipText(update, label);

        v.findViewById(R.id.group_info).setVisibility(isFree || source != null ? View.VISIBLE : View.GONE);
        String text = "";
        if (isFree) {
            long time = free.updated(region);
            text = step == FreeServers.Step.LISTS ? getString(R.string.free_lists)
                    : step == FreeServers.Step.TESTING ? getString(R.string.free_testing, s.tested, s.found)
                    : step == FreeServers.Step.VPN_GATE ? getString(R.string.free_vpn_gate)
                    : step == FreeServers.Step.NOTHING_FOUND ? getString(R.string.free_nothing)
                    : time == 0 ? "" : getString(R.string.updated, when(time));
            text = (text + "\n" + getString(R.string.free_reminder)).trim();
        } else if (source != null) {
            text = source.updated == 0 ? getString(R.string.updated_unknown)
                    : getString(R.string.updated, when(source.updated));
        }
        ((TextView) v.findViewById(R.id.group_text)).setText(text);
    }

    private static String when(long time) {
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(time));
    }

    private void showGroupMenu(View anchor) {
        MainActivity main = (MainActivity) requireActivity();
        if (FreeServers.regionOf(group) != null) {
            FreeDialog.show(main);
            return;
        }
        Sources.Source source = source();
        if (source == null) return;
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        menu.inflate(R.menu.subscription);
        menu.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.rename) {
                Dialogs.askName(main, getString(R.string.subscription_rename), source.name, name -> {
                    if (name.trim().isEmpty()) return;
                    sources.rename(source.address, name);
                    store.touch();
                });
            } else if (id == R.id.edit_link) {
                Dialogs.ask(main, getString(R.string.subscription_edit), getString(R.string.subscription_edit_message),
                        source.address, address -> main.links().move(source.address, address));
            } else {
                confirmDelete(source);
            }
            return true;
        });
        menu.show();
    }

    private void confirmDelete(Sources.Source source) {
        new MaterialAlertDialogBuilder(requireContext())
                .setMessage(getString(R.string.subscription_delete, source.name, adapter.getItemCount()))
                .setPositiveButton(R.string.delete, (d, w) -> {
                    try {
                        store.removeSource(source.address);
                        sources.forget(source.address);
                        store.touch();
                    } catch (IOException e) {
                        Dialogs.message(requireActivity(), getString(R.string.error_save, e.getMessage()));
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ---- choosing and deleting ----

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
        menu.getMenu().findItem(R.id.keep).setVisible(s.isFree());
        menu.getMenu().findItem(R.id.edit).setVisible(s.hermit == null && !s.isFree());
        menu.getMenu().findItem(R.id.hermit).setVisible(s.hermit == null && !s.isFree());
        menu.getMenu().findItem(R.id.export).setVisible(Exporter.supports(s));
        menu.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.edit) {
                startActivity(ServerActivity.edit(requireContext(), s.id));
            } else if (id == R.id.keep) {
                try {
                    store.keep(s.id);
                    ((MainActivity) requireActivity()).notice(R.string.free_kept);
                } catch (IOException e) {
                    Dialogs.message(requireActivity(), getString(R.string.error_save, e.getMessage()));
                }
            } else if (id == R.id.hermit) {
                startActivity(HermitBuilderActivity.intent(requireContext(), s.id));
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
            listed |= !s.source.isEmpty() && !s.isFree();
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
    static String badge(Context c, Server s) {
        if (s.hermit != null) return c.getString(R.string.hermit_short);
        return s.protocol == VpnProtocol.V2RAY ? V2rayConfig.kind(s.config) : s.protocol.title;
    }

    private void showAdd() {
        new AddSheet((MainActivity) requireActivity()).show();
    }

    private final class Adapter extends RecyclerView.Adapter<Row> {
        private List<Server> servers = new ArrayList<>();
        private String selected;

        void refresh() {
            servers = store.list();
            servers.removeIf(s -> !isShown(s));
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
            row.protocol.setText(badge(requireContext(), s));
            row.address.setText(s.hermit == null ? s.address : HermitTexts.validity(requireContext(), s));
            Long ms = DelayTester.results().getValue().get(s.id);
            row.delay.setVisibility(ms == null ? View.GONE : View.VISIBLE);
            if (ms != null) {
                row.delay.setText(ms == DelayTester.RUNNING ? "…"
                        : ms < 0 ? getString(R.string.delay_failed) : getString(R.string.delay_ms, ms));
                row.delay.setTextColor(MaterialColors.getColor(row.delay, ms < 0 && ms != DelayTester.RUNNING
                        ? androidx.appcompat.R.attr.colorError
                        : com.google.android.material.R.attr.colorSecondary));
            } else if (s.isFree() && s.protocol != VpnProtocol.V2RAY) {
                // These were only asked for an answer, not tried as a whole.
                row.delay.setVisibility(View.VISIBLE);
                row.delay.setText(R.string.free_reachable);
                row.delay.setTextColor(MaterialColors.getColor(row.delay,
                        com.google.android.material.R.attr.colorOnSurfaceVariant));
            }
            row.card.setCardBackgroundColor(MaterialColors.getColor(row.card, on
                    ? com.google.android.material.R.attr.colorSurfaceContainerHighest
                    : com.google.android.material.R.attr.colorSurfaceContainerLow));
            row.card.setOnClickListener(v -> {
                if (choosing) {
                    toggle(s.id);
                    return;
                }
                if (!s.id.equals(selected)) store.select(s.id);
                ((MainActivity) requireActivity()).offerSwitch(s);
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
