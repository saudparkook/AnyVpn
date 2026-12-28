package com.tools.myvpnopen.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.MenuItem;
import android.widget.FrameLayout;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.data.ServerStore;
import com.tools.myvpnopen.data.Settings;
import com.tools.myvpnopen.vpn.VpnState;

/** Holds the four sections of the app. */
public class MainActivity extends AppCompatActivity {

    static final String EXTRA_HOME = "home";

    private BottomNavigationView navigation;
    private OnBackPressedCallback toHome;
    private Connector connector;
    private ProfileImporter importer;
    private LinkImporter links;

    @Override
    protected void onCreate(Bundle saved) {
        // Before super: restored fragments may ask for them.
        connector = new Connector(this);
        importer = new ProfileImporter(this, saved);
        links = new LinkImporter(this);
        super.onCreate(saved);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);
        Insets.padTop(findViewById(R.id.content));

        toHome = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                open(R.id.nav_home);
            }
        };
        getOnBackPressedDispatcher().addCallback(this, toHome);
        navigation = findViewById(R.id.navigation);
        navigation.setOnItemSelectedListener(item -> {
            show(item.getItemId());
            return true;
        });
        navigation.setOnItemReselectedListener(item -> {
        });
        if (saved == null) show(R.id.nav_home);
        VpnState.live().observe(this, s -> {
            showSplit();
            connector.onState(s);
        });
        ServerStore.get(this).changes().observe(this, n -> showSplit());
    }

    /** A hermit configuration was added: show it. */
    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        if (intent.getBooleanExtra(EXTRA_HOME, false)) open(R.id.nav_home);
    }

    @Override
    protected void onRestoreInstanceState(@NonNull Bundle saved) {
        super.onRestoreInstanceState(saved);
        toHome.setEnabled(navigation.getSelectedItemId() != R.id.nav_home);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        importer.save(out);
    }

    private void show(int section) {
        Fragment f = section == R.id.nav_servers ? new ServersFragment()
                : section == R.id.nav_split ? new SplitFragment()
                : section == R.id.nav_more ? new MoreFragment() : new HomeFragment();
        getSupportFragmentManager().beginTransaction()
                .setCustomAnimations(android.R.anim.fade_in, android.R.anim.fade_out)
                .replace(R.id.content, f).commit();
        toHome.setEnabled(section != R.id.nav_home);
    }

    /** The configuration in use, or the one that would be used. */
    Server current() {
        ServerStore store = ServerStore.get(this);
        Server s = VpnState.current().phase == VpnState.Phase.IDLE ? null : store.find(VpnState.serverId());
        return s == null ? store.selected() : s;
    }

    /** There is no split tunnelling page while a hermit configuration has decided it. */
    private void showSplit() {
        Server s = current();
        boolean fixed = s != null && s.hermit != null && s.hermit.splitMode != null;
        MenuItem item = navigation.getMenu().findItem(R.id.nav_split);
        if (item.isVisible() != fixed) return;
        if (fixed && navigation.getSelectedItemId() == R.id.nav_split) open(R.id.nav_home);
        item.setVisible(!fixed);
    }

    /** Shows the server list, or the current section with what has changed. */
    void refresh(boolean servers) {
        if (servers && navigation.getSelectedItemId() != R.id.nav_servers) open(R.id.nav_servers);
        else show(navigation.getSelectedItemId());
    }

    void open(int section) {
        navigation.setSelectedItemId(section);
    }

    Connector connector() {
        return connector;
    }

    ProfileImporter importer() {
        return importer;
    }

    LinkImporter links() {
        return links;
    }

    void notice(int text) {
        Snackbar.make(findViewById(R.id.root), text, Snackbar.LENGTH_SHORT).setAnchorView(navigation).show();
    }

    /** Another server was chosen; a running session stays with the old one until it is started anew. */
    void offerSwitch(Server to) {
        if (VpnState.current().phase == VpnState.Phase.IDLE || to.id.equals(VpnState.serverId())) return;
        Settings settings = new Settings(this);
        if (settings.autoSwitch()) {
            connector.connect();
            return;
        }
        Server from = ServerStore.get(this).find(VpnState.serverId());
        MaterialCheckBox always = new MaterialCheckBox(this);
        always.setText(R.string.switch_always);
        FrameLayout box = new FrameLayout(this);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, 0, pad, 0);
        box.addView(always);
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.switch_title, to.name))
                .setMessage(from == null ? getString(R.string.switch_message)
                        : getString(R.string.switch_message_from, from.name))
                .setView(box)
                .setPositiveButton(R.string.switch_now, (d, w) -> {
                    if (always.isChecked()) settings.setAutoSwitch(true);
                    connector.connect();
                })
                .setNegativeButton(R.string.switch_later, null)
                .show();
    }

    /** Android fixes the server and the app list when the tunnel is created. */
    void offerReconnect() {
        if (VpnState.current().phase == VpnState.Phase.IDLE) return;
        Snackbar.make(findViewById(R.id.root), R.string.split_changed, Snackbar.LENGTH_LONG)
                .setAnchorView(navigation)
                .setAction(R.string.reconnect, v -> connector.connect())
                .show();
    }
}
