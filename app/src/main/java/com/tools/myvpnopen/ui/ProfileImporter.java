package com.tools.myvpnopen.ui;

import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Download;
import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.data.ServerStore;
import com.tools.myvpnopen.hermit.HermitBox;
import com.tools.myvpnopen.openvpn.ProfileInfo;
import com.tools.myvpnopen.openvpn.ProfileInliner;
import com.tools.myvpnopen.vpn.VpnProtocol;
import com.tools.myvpnopen.wireguard.WgConfig;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Turns an ovpn file, with its certificate files if any, or a WireGuard file into a server. */
final class ProfileImporter {

    /** The core refuses larger profiles anyway. */
    private static final int MAX_FILE_SIZE = 256 * 1024;
    private static final String IMPORT_LINK = "openvpn://import-profile/";
    private static final String STATE_NAME = "pending_name";
    private static final String STATE_PROFILE = "pending_profile";

    private final MainActivity activity;
    private final ActivityResultLauncher<String[]> openProfile;
    private final ActivityResultLauncher<String[]> openFiles;
    private final ActivityResultLauncher<ScanOptions> scanner;

    /** Profile that waits for its separate certificate files. */
    private String pendingName;
    private String pendingProfile;

    ProfileImporter(MainActivity activity, Bundle saved) {
        this.activity = activity;
        if (saved != null) {
            pendingName = saved.getString(STATE_NAME);
            pendingProfile = saved.getString(STATE_PROFILE);
        }
        openProfile = activity.registerForActivityResult(
                new ActivityResultContracts.OpenDocument(), this::onProfile);
        scanner = activity.registerForActivityResult(new ScanContract(), r -> {
            if (r.getContents() != null) add(r.getContents());
        });
        openFiles = activity.registerForActivityResult(
                new ActivityResultContracts.OpenMultipleDocuments(), this::onFiles);
    }

    void save(Bundle out) {
        out.putString(STATE_NAME, pendingName);
        out.putString(STATE_PROFILE, pendingProfile);
    }

    void pick() {
        openProfile.launch(new String[]{"*/*"});
    }

    void scan() {
        scanner.launch(LinkImporter.scanOptions(activity));
    }

    /** Accepts the web address of a profile, or the profile itself. */
    void add(String text) {
        if (HermitBox.isHermit(text)) {
            HermitActivity.open(activity, text);
            return;
        }
        String address = text.trim();
        // The links of OpenVPN Connect.
        if (address.regionMatches(true, 0, IMPORT_LINK, 0, IMPORT_LINK.length())) {
            address = address.substring(IMPORT_LINK.length());
        }
        if (Download.isAddress(address)) download(address);
        else if (address.regionMatches(true, 0, "http://", 0, 7)) message(R.string.subscription_https);
        else if (address.matches("\\S*")) message(R.string.ovpn_link_invalid);
        else open("", text);
    }

    private void download(String address) {
        activity.links().setBusy(true);
        new Thread(() -> {
            Download file = null;
            String error = null;
            try {
                file = Download.fetch(address, MAX_FILE_SIZE);
            } catch (IOException | RuntimeException e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            Download result = file;
            String problem = error;
            new Handler(Looper.getMainLooper()).post(() -> {
                activity.links().setBusy(false);
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (problem != null) message(R.string.ovpn_link_failed, problem);
                else if (result.text.trim().matches("(?is)<(!doctype|html).*")) message(R.string.ovpn_link_page);
                else open(result.name, result.text);
            });
        }, "profile-download").start();
    }

    private void message(int text, Object... args) {
        Dialogs.message(activity, activity.getString(text, args));
    }

    private void onProfile(Uri uri) {
        if (uri == null) return;
        String text = read(uri);
        if (text == null) return;
        open(fileName(uri), text);
    }

    private void open(String name, String text) {
        if (HermitBox.isHermit(text)) {
            HermitActivity.open(activity, text);
            return;
        }
        if (WgConfig.isConfig(text)) {
            addWireGuard(name, text);
            return;
        }
        pendingName = name;
        pendingProfile = text;
        Set<String> files = ProfileInliner.referencedFiles(text);
        if (files.isEmpty()) {
            finish(new HashMap<>());
            return;
        }
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.profile_files_title)
                .setMessage(activity.getString(R.string.profile_files_message, String.join("\n", files)))
                .setPositiveButton(R.string.profile_files_pick, (d, w) -> openFiles.launch(new String[]{"*/*"}))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void onFiles(List<Uri> uris) {
        if (uris.isEmpty() || pendingProfile == null) return;
        Map<String, String> files = new HashMap<>();
        for (Uri u : uris) {
            String text = read(u);
            if (text == null) return;
            files.put(fileName(u).toLowerCase(Locale.ROOT), text);
        }
        finish(files);
    }

    private void finish(Map<String, String> files) {
        String text = ProfileInliner.inline(pendingProfile, files);
        Set<String> missing = ProfileInliner.referencedFiles(text);
        if (!missing.isEmpty()) {
            message(R.string.profile_files_message, String.join("\n", missing));
            return;
        }
        ProfileInfo info = ProfileInfo.parse(text, false);
        if (info.error == null) {
            add(text, info, false);
            return;
        }
        ProfileInfo old = ProfileInfo.parse(text, true);
        if (old.error != null) {
            message(R.string.error_profile, info.error);
            return;
        }
        new MaterialAlertDialogBuilder(activity)
                .setMessage(R.string.legacy_needed)
                .setPositiveButton(R.string.legacy_enable, (d, w) -> add(text, old, true))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void add(String text, ProfileInfo info, boolean legacy) {
        Server s = new Server(VpnProtocol.OPENVPN);
        s.name = pendingName.replaceFirst("(?i)\\.(ovpn|conf)$", "");
        if (s.name.isEmpty()) s.name = info.server;
        s.address = info.server;
        s.config = text;
        s.user = info.lockedUser;
        s.legacy = legacy;
        ServerStore store = ServerStore.get(activity);
        try {
            store.put(s);
        } catch (IOException e) {
            message(R.string.error_save, e.getMessage());
            return;
        }
        store.select(s.id);
        pendingName = null;
        pendingProfile = null;
        if (info.needsCredentials || info.needsKeyPassword) {
            activity.startActivity(ServerActivity.edit(activity, s.id));
        } else {
            activity.notice(R.string.profile_saved);
        }
    }

    private void addWireGuard(String file, String text) {
        Server s = new Server(VpnProtocol.WIREGUARD);
        try {
            s.address = WgConfig.parse(text).address();
        } catch (WgConfig.BadConfigException e) {
            message(R.string.link_problem, e.getMessage());
            return;
        }
        s.name = file.replaceFirst("(?i)\\.conf$", "");
        if (s.name.isEmpty()) s.name = s.address;
        s.config = text;
        ServerStore store = ServerStore.get(activity);
        try {
            store.put(s);
        } catch (IOException e) {
            message(R.string.error_save, e.getMessage());
            return;
        }
        store.select(s.id);
        activity.notice(R.string.profile_saved);
    }

    private String read(Uri uri) {
        try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("no stream");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                if (out.size() > MAX_FILE_SIZE) {
                    message(R.string.error_too_large);
                    return null;
                }
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException | SecurityException e) {
            message(R.string.error_read);
            return null;
        }
    }

    private String fileName(Uri uri) {
        try (Cursor c = activity.getContentResolver()
                .query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        }
        String last = uri.getLastPathSegment();
        return last == null ? "" : last.substring(last.lastIndexOf('/') + 1);
    }
}
