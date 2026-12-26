package com.tools.myvpnopen.ui;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.PersistableBundle;
import android.widget.ImageView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.journeyapps.barcodescanner.BarcodeEncoder;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.data.ServerStore;
import com.tools.myvpnopen.v2ray.HttpPaths;
import com.tools.myvpnopen.v2ray.V2rayExport;
import com.tools.myvpnopen.vpn.VpnProtocol;
import com.tools.myvpnopen.wireguard.WgConfig;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Gives servers to other apps. */
final class Exporter {

    private static final int QR_SIZE = 900;

    private final AppCompatActivity activity;
    private final HttpPaths paths;

    Exporter(AppCompatActivity activity) {
        this.activity = activity;
        paths = new HttpPaths(ServerStore.get(activity).list());
    }

    /** SSTP has no file or link that another app would read. */
    static boolean supports(Server s) {
        return s.protocol != VpnProtocol.SSTP && s.hermit == null;
    }

    void show(Server s) {
        if (s.hermit != null) return;
        if (s.protocol == VpnProtocol.OPENVPN) {
            shareFile(s);
            return;
        }
        if (s.protocol == VpnProtocol.WIREGUARD) {
            // Every WireGuard app reads the file and a QR code of its text.
            choose(activity.getString(R.string.export_title, s.name),
                    Arrays.asList(R.string.export_share_file, R.string.export_qr, R.string.export_copy_text),
                    Arrays.asList(() -> shareFile(s), () -> showQr(s.name, s.config), () -> copy(s.config)));
            return;
        }
        String link = V2rayExport.link(s.config, s.name, paths.of(s));
        String json = V2rayExport.json(s.config, s.name, paths.of(s));
        List<Integer> titles = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (link != null) {
            titles.add(R.string.export_copy_link);
            actions.add(() -> copy(link));
            titles.add(R.string.export_qr);
            actions.add(() -> showQr(s.name, link));
            titles.add(R.string.export_share_link);
            actions.add(() -> share(link));
        }
        if (json != null) {
            titles.add(R.string.export_copy_json);
            actions.add(() -> copy(json));
        }
        choose(activity.getString(R.string.export_title, s.name), titles, actions);
    }

    /** Several servers as links, one per line: other V2Ray apps read them all at once. */
    void show(List<Server> servers) {
        StringBuilder links = new StringBuilder();
        int count = 0;
        for (Server s : servers) {
            String link = s.hermit != null ? null : s.protocol == VpnProtocol.V2RAY ? V2rayExport.link(s.config, s.name, paths.of(s))
                    : s.protocol == VpnProtocol.WIREGUARD ? WgConfig.toLink(s.config, s.name) : null;
            if (link == null) continue;
            links.append(link).append('\n');
            count++;
        }
        if (count == 0) {
            Dialogs.message(activity, activity.getString(R.string.export_none));
            return;
        }
        String title = activity.getString(R.string.export_many, count);
        if (count < servers.size()) title += "\n" + activity.getString(R.string.export_skipped, servers.size() - count);
        List<Integer> titles = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        titles.add(R.string.export_copy_links);
        actions.add(() -> copy(links.toString()));
        titles.add(R.string.export_share_links);
        actions.add(() -> share(links.toString()));
        choose(title, titles, actions);
    }

    private void choose(String title, List<Integer> titles, List<Runnable> actions) {
        if (actions.isEmpty()) {
            Dialogs.message(activity, activity.getString(R.string.export_none));
            return;
        }
        String[] items = new String[titles.size()];
        for (int i = 0; i < items.length; i++) items[i] = activity.getString(titles.get(i));
        new MaterialAlertDialogBuilder(activity)
                .setTitle(title)
                .setItems(items, (d, i) -> actions.get(i).run())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void copy(String text) {
        copy(activity, text, R.string.export_copied);
    }

    static void copy(Context activity, String text, int done) {
        ClipData clip = ClipData.newPlainText("config", text);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // The preview of the system must not show the key.
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
            clip.getDescription().setExtras(extras);
        }
        activity.getSystemService(ClipboardManager.class).setPrimaryClip(clip);
        Toast.makeText(activity, done, Toast.LENGTH_SHORT).show();
    }

    private void share(String text) {
        send(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text));
    }

    private void send(Intent intent) {
        activity.startActivity(Intent.createChooser(intent, activity.getString(R.string.export)));
    }

    private void showQr(String name, String link) {
        Bitmap qr;
        try {
            qr = new BarcodeEncoder().encodeBitmap(link, BarcodeFormat.QR_CODE, QR_SIZE, QR_SIZE);
        } catch (WriterException e) {
            Dialogs.message(activity, activity.getString(R.string.export_qr_large));
            return;
        }
        ImageView image = new ImageView(activity);
        image.setImageBitmap(qr);
        image.setAdjustViewBounds(true);
        image.setContentDescription(activity.getString(R.string.export_qr));
        int pad = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        image.setPadding(pad, pad / 2, pad, 0);
        new MaterialAlertDialogBuilder(activity).setTitle(name).setView(image)
                .setPositiveButton(R.string.close, null).show();
    }

    private void shareFile(Server s) {
        boolean openVpn = s.protocol == VpnProtocol.OPENVPN;
        shareFile(s.name, openVpn ? ".ovpn" : ".conf",
                openVpn ? "application/x-openvpn-profile" : "application/octet-stream", s.config);
    }

    static String fileName(String name, String end) {
        String clean = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        return (clean.isEmpty() ? "server" : clean) + end;
    }

    void shareFile(String name, String end, String type, String text) {
        File folder = new File(activity.getCacheDir(), "export");
        // Copies of earlier exports hold keys too.
        File[] old = folder.listFiles();
        if (old != null) for (File f : old) f.delete();
        File file = new File(folder, fileName(name, end));
        folder.mkdirs();
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Dialogs.message(activity, activity.getString(R.string.error_save, e.getMessage()));
            return;
        }
        Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".export", file);
        Intent intent = new Intent(Intent.ACTION_SEND).setType(type)
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newRawUri(null, uri));
        send(intent);
    }
}
