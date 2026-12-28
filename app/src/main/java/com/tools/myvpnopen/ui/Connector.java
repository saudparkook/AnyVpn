package com.tools.myvpnopen.ui;

import android.Manifest;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.data.ServerStore;
import com.tools.myvpnopen.data.Settings;
import com.tools.myvpnopen.openvpn.ProfileInfo;
import com.tools.myvpnopen.vpn.Credentials;
import com.tools.myvpnopen.vpn.SplitTunnel;
import com.tools.myvpnopen.vpn.TunnelVpnService;
import com.tools.myvpnopen.vpn.VpnEngine;
import com.tools.myvpnopen.vpn.VpnProtocol;
import com.tools.myvpnopen.vpn.VpnState;

import java.io.IOException;

/** Everything between a tap on "connect" and the VPN service, and the questions a session ends with. */
final class Connector {

    private final AppCompatActivity activity;
    private final ServerStore store;
    private final ActivityResultLauncher<Intent> vpnPermission;
    private final ActivityResultLauncher<String> notificationPermission;

    private Credentials pending;
    /** Of the last attempt: a dynamic challenge belongs to them. */
    private Credentials last;
    /** The page of a hermit configuration opens once for each time the user connects. */
    private static boolean linkDue;
    private static final long LINK_DELAY_MS = 30_000;

    /** Must be created in onCreate(), as it registers for activity results. */
    Connector(AppCompatActivity activity) {
        this.activity = activity;
        store = ServerStore.get(activity);
        vpnPermission = activity.registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), r -> {
                    if (VpnService.prepare(activity) == null) start();
                    else message(R.string.error_permission);
                });
        notificationPermission = activity.registerForActivityResult(
                new ActivityResultContracts.RequestPermission(), granted -> {
                });
    }

    private void message(int text) {
        Dialogs.message(activity, activity.getString(text));
    }

    /** Connects to the selected server, or reconnects when a session is running. */
    void connect() {
        Server server = store.selected();
        if (server == null) {
            message(R.string.servers_empty);
            return;
        }
        if (server.hermit != null && server.hermit.unreadable) {
            message(R.string.hermit_lost);
            return;
        }
        Settings settings = new Settings(activity);
        boolean fixed = server.hermit != null && server.hermit.splitMode != null;
        if (!fixed && settings.splitMode() == SplitTunnel.Mode.ONLY_SELECTED
                && settings.splitApps(SplitTunnel.Mode.ONLY_SELECTED).isEmpty()) {
            message(R.string.error_no_apps);
            return;
        }
        ProfileInfo info = null;
        if (server.protocol == VpnProtocol.OPENVPN) {
            info = ProfileInfo.parse(server.config, server.legacy);
            if (info.error != null) {
                Dialogs.message(activity, server.hermit != null ? activity.getString(R.string.hermit_failed)
                        : activity.getString(R.string.error_profile, info.error));
                return;
            }
            if (!info.lockedUser.isEmpty()) server.user = info.lockedUser;
        }
        boolean login = info == null ? server.protocol == VpnProtocol.SSTP : info.needsCredentials;
        boolean key = info != null && info.needsKeyPassword;
        if (server.hermit != null) {
            // Ask only for what is missing: the form can show the password it holds.
            login &= server.user.isEmpty() || server.password.isEmpty();
            key &= server.keyPassword.isEmpty();
        }
        if (login && (server.user.isEmpty() || server.password.isEmpty()) || key && server.keyPassword.isEmpty()) {
            askCredentials(server, info, login, key);
        } else {
            withCredentials(server, info);
        }
    }

    private void askCredentials(Server server, ProfileInfo info, boolean login, boolean key) {
        View form = activity.getLayoutInflater().inflate(R.layout.dialog_credentials, null);
        EditText user = form.findViewById(R.id.user);
        EditText password = form.findViewById(R.id.password);
        EditText keyPassword = form.findViewById(R.id.key_password);
        CompoundButton save = form.findViewById(R.id.save_password);
        form.findViewById(R.id.user_box).setVisibility(login ? View.VISIBLE : View.GONE);
        form.findViewById(R.id.password_box).setVisibility(login ? View.VISIBLE : View.GONE);
        form.findViewById(R.id.key_password_box).setVisibility(key ? View.VISIBLE : View.GONE);
        user.setText(server.user);
        user.setEnabled(info == null || info.lockedUser.isEmpty());
        password.setText(server.password);
        keyPassword.setText(server.keyPassword);
        new MaterialAlertDialogBuilder(activity)
                .setTitle(activity.getString(R.string.credentials_title, server.name))
                .setView(form)
                .setPositiveButton(R.string.connect, (d, w) -> {
                    server.user = user.getText().toString();
                    server.password = password.getText().toString();
                    server.keyPassword = keyPassword.getText().toString();
                    if (login && (server.user.isEmpty() || server.password.isEmpty())) {
                        message(R.string.error_credentials);
                        return;
                    }
                    if (save.isChecked()) save(server);
                    withCredentials(server, info);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void save(Server server) {
        try {
            store.put(server);
        } catch (IOException e) {
            Dialogs.message(activity, activity.getString(R.string.error_save, e.getMessage()));
        }
    }

    private void withCredentials(Server server, ProfileInfo info) {
        Credentials c = new Credentials();
        c.user = server.user;
        c.password = server.password;
        c.keyPassword = server.keyPassword;
        if (info != null && info.needsCredentials && !info.staticChallenge.isEmpty()) {
            Dialogs.ask(activity, info.staticChallenge, info.challengeEcho, answer -> {
                c.response = answer;
                request(c);
            });
        } else {
            request(c);
        }
    }

    private void request(Credentials c) {
        pending = c;
        last = c;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS);
        }
        Intent consent = VpnService.prepare(activity);
        if (consent != null) vpnPermission.launch(consent);
        else start();
    }

    private void start() {
        // Null after a rotation during the consent dialog: the service uses what was saved.
        linkDue = true;
        TunnelVpnService.connect(activity, pending);
        pending = null;
    }

    // ---- how a session ended ----

    void onState(VpnState s) {
        if (s.phase == VpnState.Phase.CONNECTED) openLink(s);
        if (s.phase != VpnState.Phase.IDLE) return;
        VpnEngine.Result r = s.result;
        if (r.untrustedCertificate == null && r.challengeCookie == null && r.error == null) return;
        VpnState.clearResult();
        linkDue = false;
        Server server = store.find(VpnState.serverId());
        if (r.untrustedCertificate != null) {
            if (server != null) confirmCertificate(server, r.untrustedCertificate);
        } else if (r.challengeCookie != null) {
            if (server != null) answerChallenge(server, r.challengeCookie);
        } else if (r.pathNeeded && server != null) {
            askPath(server);
        } else if (r.error.startsWith("AUTH_FAILED") && server != null && server.hermit != null) {
            if (!server.hermit.ownLogin) {
                message(R.string.hermit_auth);
                return;
            }
            server.password = "";
            save(server);
            new MaterialAlertDialogBuilder(activity)
                    .setMessage(R.string.error_auth)
                    .setPositiveButton(R.string.reconnect, (d, w) -> {
                        store.select(server.id);
                        connect();
                    })
                    .setNegativeButton(R.string.close, null)
                    .show();
        } else if (r.error.startsWith("AUTH_FAILED") && server != null && !server.isFree()) {
            new MaterialAlertDialogBuilder(activity)
                    .setMessage(activity.getString(R.string.error_auth) + "\n\n" + r.error)
                    .setPositiveButton(R.string.server_edit, (d, w) ->
                            activity.startActivity(ServerActivity.edit(activity, server.id)))
                    .setNegativeButton(R.string.close, null)
                    .show();
        } else {
            Dialogs.message(activity, r.error);
        }
    }

    /** Only after the user connected, and not when the app is opened again much later. */
    private void openLink(VpnState s) {
        if (!linkDue) return;
        linkDue = false;
        Server server = store.find(VpnState.serverId());
        if (server == null || server.hermit == null || !server.hermit.openLink) return;
        if (SystemClock.elapsedRealtime() - s.since < LINK_DELAY_MS) Dialogs.browse(activity, server.hermit.link);
    }

    /** Neither the link nor another server of the same service told the path. */
    private void askPath(Server server) {
        Dialogs.ask(activity, activity.getString(R.string.path_title, server.name),
                activity.getString(R.string.path_message), server.path.isEmpty() ? "/" : server.path, answer -> {
                    String path = answer.trim();
                    if (path.isEmpty()) return;
                    server.path = path.startsWith("/") ? path : "/" + path;
                    save(server);
                    store.select(server.id);
                    connect();
                });
    }

    private void confirmCertificate(Server server, String fingerprint) {
        String text = activity.getString(R.string.cert_message, fingerprint);
        if (!server.pin.isEmpty()) text += activity.getString(R.string.cert_changed);
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.cert_title)
                .setMessage(text)
                .setPositiveButton(R.string.cert_trust, (d, w) -> {
                    server.pin = fingerprint;
                    save(server);
                    store.select(server.id);
                    // What was typed for this attempt need not be typed again.
                    if (last != null) request(last);
                    else connect();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void answerChallenge(Server server, String cookie) {
        ProfileInfo.Challenge challenge = ProfileInfo.Challenge.parse(cookie);
        if (challenge == null) return;
        Dialogs.ask(activity, challenge.text, challenge.echo, answer -> {
            Credentials c = new Credentials();
            c.user = last != null ? last.user : server.user;
            c.password = last != null ? last.password : server.password;
            c.keyPassword = last != null ? last.keyPassword : server.keyPassword;
            c.response = answer;
            c.challengeCookie = cookie;
            store.select(server.id);
            request(c);
        });
    }
}
