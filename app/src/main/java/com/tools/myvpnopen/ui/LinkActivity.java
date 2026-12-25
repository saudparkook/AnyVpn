package com.tools.myvpnopen.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.vpn.VpnProtocol;

/**
 * Adds V2Ray and WireGuard servers from typed or pasted text. Also opens when a vless://, vmess://, ...
 * link is tapped in another app; nothing is added before the user confirms.
 */
public class LinkActivity extends AppCompatActivity {

    private static final String EXTRA_WIREGUARD = "wireguard";

    static Intent type(Context c, VpnProtocol protocol) {
        return new Intent(c, LinkActivity.class).putExtra(EXTRA_WIREGUARD, protocol == VpnProtocol.WIREGUARD);
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinkImporter links = new LinkImporter(this);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_link);
        Insets.pad(findViewById(R.id.root));
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        boolean wireGuard = getIntent().getBooleanExtra(EXTRA_WIREGUARD, false);
        toolbar.setTitle(getString(R.string.add_to, wireGuard ? VpnProtocol.WIREGUARD.title : VpnProtocol.V2RAY.title));
        ((TextView) findViewById(R.id.hint)).setText(wireGuard ? R.string.wireguard_hint : R.string.link_hint);

        EditText text = findViewById(R.id.link);
        if (saved == null && Intent.ACTION_VIEW.equals(getIntent().getAction())) {
            text.setText(getIntent().getDataString());
        }
        findViewById(R.id.paste).setOnClickListener(v -> {
            ClipData clip = getSystemService(ClipboardManager.class).getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) text.setText(clip.getItemAt(0).coerceToText(this));
        });
        View add = findViewById(R.id.add);
        add.setOnClickListener(v -> links.add(text.getText().toString()));
        links.onAdded(this::finish);
        links.busy().observe(this, busy -> {
            add.setEnabled(!busy);
            findViewById(R.id.busy).setVisibility(busy ? View.VISIBLE : View.INVISIBLE);
        });
    }
}
