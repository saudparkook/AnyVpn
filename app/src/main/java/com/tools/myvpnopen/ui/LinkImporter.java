package com.tools.myvpnopen.ui;

import android.os.Handler;
import android.os.Looper;

import androidx.activity.result.ActivityResultLauncher;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Download;
import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.data.ServerStore;
import com.tools.myvpnopen.v2ray.Subscription;
import com.tools.myvpnopen.hermit.HermitBox;
import com.tools.myvpnopen.v2ray.V2rayConfig;
import com.tools.myvpnopen.vpn.VpnProtocol;
import com.tools.myvpnopen.wireguard.WgConfig;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Turns links, QR codes and subscriptions into servers. */
final class LinkImporter {

    private final AppCompatActivity activity;
    private final ServerStore store;
    private final ActivityResultLauncher<ScanOptions> scanner;
    private final MutableLiveData<Boolean> busy = new MutableLiveData<>(false);
    private final Handler main = new Handler(Looper.getMainLooper());
    /** Runs after servers were added. */
    private Runnable onAdded = () -> {
    };

    /** Must be created in onCreate(), as it registers for activity results. */
    LinkImporter(AppCompatActivity activity) {
        this.activity = activity;
        store = ServerStore.get(activity);
        scanner = activity.registerForActivityResult(new ScanContract(), r -> {
            if (r.getContents() != null) add(r.getContents());
        });
    }

    void onAdded(Runnable action) {
        onAdded = action;
    }

    LiveData<Boolean> busy() {
        return busy;
    }

    void setBusy(boolean on) {
        busy.setValue(on);
    }

    void scan() {
        scanner.launch(scanOptions(activity));
    }

    static ScanOptions scanOptions(AppCompatActivity activity) {
        return new ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt(activity.getString(R.string.scan_prompt))
                .setBeepEnabled(false)
                .setOrientationLocked(false);
    }

    private void message(String text) {
        if (!activity.isFinishing() && !activity.isDestroyed()) Dialogs.message(activity, text);
    }

    /** Accepts links, JSON, or the address of a subscription. */
    void add(String text) {
        if (HermitBox.isHermit(text)) {
            HermitActivity.open(activity, text);
            onAdded.run();
            return;
        }
        if (Download.isAddress(text)) {
            subscribe(text.trim());
            return;
        }
        if (text.trim().regionMatches(true, 0, "http://", 0, 7)) {
            message(activity.getString(R.string.subscription_https));
            return;
        }
        V2rayConfig.Found found = V2rayConfig.find(text);
        if (found.servers.isEmpty()) {
            message(found.problems.isEmpty() ? activity.getString(R.string.link_invalid)
                    : activity.getString(R.string.link_problem, found.problems.get(0)));
            return;
        }
        List<Server> servers = servers(found);
        try {
            store.addAll(servers);
        } catch (IOException e) {
            message(activity.getString(R.string.error_save, e.getMessage()));
            return;
        }
        store.select(servers.get(0).id);
        report(servers.size(), found.problems.size());
    }

    private static List<Server> servers(V2rayConfig.Found found) {
        List<Server> servers = new ArrayList<>();
        for (V2rayConfig.Entry e : found.servers) {
            Server s = new Server(WgConfig.isConfig(e.config) ? VpnProtocol.WIREGUARD : VpnProtocol.V2RAY);
            s.name = e.name;
            s.address = e.address;
            s.config = e.config;
            servers.add(s);
        }
        return servers;
    }

    private void report(int added, int skipped) {
        String text = activity.getString(R.string.servers_added, added);
        if (skipped > 0) text += "\n" + activity.getString(R.string.servers_skipped, skipped);
        android.widget.Toast.makeText(activity, text, android.widget.Toast.LENGTH_LONG).show();
        onAdded.run();
    }

    private void subscribe(String address) {
        busy.setValue(true);
        new Thread(() -> {
            String error = null;
            V2rayConfig.Found found = null;
            try {
                found = update(address);
            } catch (IOException | RuntimeException e) {
                error = e.getMessage() == null ? e.toString() : e.getMessage();
            }
            V2rayConfig.Found result = found;
            String problem = error;
            main.post(() -> {
                busy.setValue(false);
                if (problem != null) message(activity.getString(R.string.subscription_failed, problem));
                else report(result.servers.size(), result.problems.size());
            });
        }, "subscription").start();
    }

    private V2rayConfig.Found update(String address) throws IOException {
        V2rayConfig.Found found = Subscription.fetch(address);
        // An empty answer is more likely a fault of the panel than the end of all servers.
        if (found.servers.isEmpty()) throw new IOException(activity.getString(R.string.subscription_empty));
        store.replaceSource(address, servers(found));
        return found;
    }

    void updateSubscriptions() {
        Set<String> addresses = new LinkedHashSet<>();
        for (Server s : store.list()) {
            if (!s.source.isEmpty()) addresses.add(s.source);
        }
        busy.setValue(true);
        new Thread(() -> {
            int count = 0;
            int skipped = 0;
            StringBuilder errors = new StringBuilder();
            for (String address : addresses) {
                try {
                    V2rayConfig.Found f = update(address);
                    count += f.servers.size();
                    skipped += f.problems.size();
                } catch (IOException | RuntimeException e) {
                    errors.append('\n').append(e.getMessage() == null ? e.toString() : e.getMessage());
                }
            }
            int total = count;
            int bad = skipped;
            main.post(() -> {
                busy.setValue(false);
                if (errors.length() > 0) {
                    message(activity.getString(R.string.subscription_failed, errors.toString().trim()));
                } else {
                    report(total, bad);
                }
            });
        }, "subscriptions").start();
    }
}
