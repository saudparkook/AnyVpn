package com.tools.myvpnopen.ui;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.data.ServerStore;
import com.tools.myvpnopen.data.Sources;
import com.tools.myvpnopen.openvpn.ProfileInfo;
import com.tools.myvpnopen.sstp.SstpAddress;
import com.tools.myvpnopen.v2ray.V2rayConfig;
import com.tools.myvpnopen.vpn.VpnProtocol;
import com.tools.myvpnopen.wireguard.WgConfig;

import java.io.IOException;

/** Edits one server, or creates one that is typed in by hand. */
public class ServerActivity extends AppCompatActivity {

    private static final String EXTRA_ID = "id";

    static Intent edit(Context c, String id) {
        return new Intent(c, ServerActivity.class).putExtra(EXTRA_ID, id);
    }

    static Intent newSstp(Context c) {
        return new Intent(c, ServerActivity.class);
    }

    private ServerStore store;
    private Server server;
    private boolean isNew;

    private EditText name;
    private EditText address;
    private EditText port;
    private EditText user;
    private EditText password;
    private EditText keyPassword;
    private CompoundButton legacy;
    private EditText link;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        store = ServerStore.get(this);
        String id = getIntent().getStringExtra(EXTRA_ID);
        isNew = id == null;
        server = isNew ? new Server(VpnProtocol.SSTP) : store.find(id);
        if (server == null || server.hermit != null || server.isFree()) {
            finish();
            return;
        }
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_server);
        Insets.pad(findViewById(R.id.root));

        name = findViewById(R.id.name);
        address = findViewById(R.id.address);
        port = findViewById(R.id.port);
        user = findViewById(R.id.user);
        password = findViewById(R.id.password);
        keyPassword = findViewById(R.id.key_password);
        legacy = findViewById(R.id.legacy);
        link = findViewById(R.id.link);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setTitle(getString(R.string.server_summary,
                getString(isNew ? R.string.server_new : R.string.server_edit), ServersFragment.badge(server)));
        toolbar.setNavigationOnClickListener(v -> finish());
        toolbar.getMenu().findItem(R.id.delete).setVisible(!isNew);
        toolbar.setOnMenuItemClickListener(item -> {
            confirmDelete();
            return true;
        });
        findViewById(R.id.save).setOnClickListener(v -> save());
        showFields(saved == null);
    }

    private void showFields(boolean fill) {
        boolean sstp = server.protocol == VpnProtocol.SSTP;
        boolean login = true;
        boolean key = false;
        boolean locked = false;
        boolean ovpn = server.protocol == VpnProtocol.OPENVPN;
        boolean text = server.protocol == VpnProtocol.V2RAY || server.protocol == VpnProtocol.WIREGUARD;
        if (text) login = false;
        if (ovpn) {
            ProfileInfo info = ProfileInfo.parse(server.config, server.legacy);
            ((TextView) findViewById(R.id.file_info)).setText(getString(R.string.server_file, server.address));
            login = info.needsCredentials;
            key = info.needsKeyPassword;
            locked = !info.lockedUser.isEmpty();
            if (locked) server.user = info.lockedUser;
        }
        show(R.id.sstp_box, sstp);
        show(R.id.link_box, text);
        show(R.id.file_info, ovpn);
        show(R.id.legacy, ovpn);
        show(R.id.legacy_hint, ovpn);
        show(R.id.user_box, login);
        show(R.id.password_box, login);
        show(R.id.key_password_box, key);
        show(R.id.password_hint, login || key);
        user.setEnabled(!locked);
        // After a rotation the views restore what was typed.
        if (!fill) return;
        name.setText(server.name);
        if (text) link.setText(server.config);
        SstpAddress a = sstp ? SstpAddress.parse(server.config) : null;
        address.setText(a == null ? "" : a.host);
        port.setText(String.valueOf(a == null ? SstpAddress.DEFAULT_PORT : a.port));
        user.setText(server.user);
        password.setText(server.password);
        keyPassword.setText(server.keyPassword);
        legacy.setChecked(server.legacy);
    }

    private void show(int id, boolean visible) {
        findViewById(id).setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void save() {
        if (server.protocol == VpnProtocol.SSTP) {
            SstpAddress a = SstpAddress.parse(address.getText().toString());
            if (a == null) {
                Dialogs.message(this, getString(R.string.error_no_server));
                return;
            }
            String text = port.getText().toString();
            int p = text.isEmpty() ? SstpAddress.DEFAULT_PORT : SstpAddress.parsePort(text);
            if (p == 0) {
                Dialogs.message(this, getString(R.string.error_port));
                return;
            }
            String config = a.withPort(p).toString();
            // A confirmed certificate counts for exactly one server.
            if (!config.equals(server.config)) server.pin = "";
            server.config = config;
            server.address = config;
        } else if (server.protocol == VpnProtocol.V2RAY || server.protocol == VpnProtocol.WIREGUARD) {
            V2rayConfig.Found found = V2rayConfig.find(link.getText().toString());
            boolean wireGuard = server.protocol == VpnProtocol.WIREGUARD;
            if (found.servers.size() != 1 || WgConfig.isConfig(found.servers.get(0).config) != wireGuard) {
                Dialogs.message(this, found.problems.isEmpty() ? getString(R.string.link_invalid)
                        : getString(R.string.link_problem, found.problems.get(0)));
                return;
            }
            V2rayConfig.Entry e = found.servers.get(0);
            if (!e.config.equals(server.config)) {
                server.pin = "";
                server.path = "";
            }
            server.config = e.config;
            server.address = e.address;
        } else {
            ProfileInfo info = ProfileInfo.parse(server.config, legacy.isChecked());
            if (info.error != null) {
                Dialogs.message(this, getString(R.string.error_profile, info.error));
                return;
            }
            server.legacy = legacy.isChecked();
        }
        server.name = name.getText().toString().trim();
        if (server.name.isEmpty()) server.name = server.address;
        server.user = user.getText().toString();
        server.password = password.getText().toString();
        server.keyPassword = keyPassword.getText().toString();
        try {
            store.put(server);
        } catch (IOException e) {
            Dialogs.message(this, getString(R.string.error_save, e.getMessage()));
            return;
        }
        if (isNew) store.select(server.id);
        finish();
    }

    private void confirmDelete() {
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(this)
                .setMessage(getString(R.string.server_delete, server.name))
                .setPositiveButton(R.string.delete, (d, w) -> delete(false))
                .setNegativeButton(R.string.cancel, null);
        if (!server.source.isEmpty()) {
            dialog.setNeutralButton(R.string.delete_subscription, (d, w) -> delete(true));
        }
        dialog.show();
    }

    private void delete(boolean subscription) {
        try {
            if (subscription) {
                store.removeSource(server.source);
                new Sources(this).forget(server.source);
            } else {
                store.remove(server.id);
            }
            finish();
        } catch (IOException e) {
            Dialogs.message(this, getString(R.string.error_save, e.getMessage()));
        }
    }
}
