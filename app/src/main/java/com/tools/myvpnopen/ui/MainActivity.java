package com.tools.myvpnopen.ui;

import android.os.Bundle;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.snackbar.Snackbar;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.vpn.VpnState;

/** Holds the four sections of the app. */
public class MainActivity extends AppCompatActivity {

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
        VpnState.live().observe(this, connector::onState);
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

    /** Android fixes the server and the app list when the tunnel is created. */
    void offerReconnect() {
        if (VpnState.current().phase == VpnState.Phase.IDLE) return;
        Snackbar.make(findViewById(R.id.root), R.string.split_changed, Snackbar.LENGTH_LONG)
                .setAnchorView(navigation)
                .setAction(R.string.reconnect, v -> connector.connect())
                .show();
    }
}
