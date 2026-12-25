package com.tools.myvpnopen.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.tools.myvpnopen.R;

/**
 * Adds V2Ray servers from typed or pasted text. Also opens when a vless://, vmess://, ...
 * link is tapped in another app; nothing is added before the user confirms.
 */
public class LinkActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinkImporter links = new LinkImporter(this);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_link);
        Insets.pad(findViewById(R.id.root));
        ((MaterialToolbar) findViewById(R.id.toolbar)).setNavigationOnClickListener(v -> finish());

        EditText text = findViewById(R.id.link);
        if (saved == null && Intent.ACTION_VIEW.equals(getIntent().getAction())) {
            text.setText(getIntent().getDataString());
        }
        findViewById(R.id.paste).setOnClickListener(v -> {
            ClipData clip = getSystemService(ClipboardManager.class).getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) text.setText(clip.getItemAt(0).coerceToText(this));
        });
        findViewById(R.id.scan).setOnClickListener(v -> links.scan());
        View add = findViewById(R.id.add);
        add.setOnClickListener(v -> links.add(text.getText().toString()));
        links.onAdded(this::finish);
        links.busy().observe(this, busy -> {
            add.setEnabled(!busy);
            findViewById(R.id.busy).setVisibility(busy ? View.VISIBLE : View.INVISIBLE);
        });
    }
}
