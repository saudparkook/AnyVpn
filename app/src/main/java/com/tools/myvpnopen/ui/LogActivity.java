package com.tools.myvpnopen.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.snackbar.Snackbar;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.vpn.VpnState;

public class LogActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_log);
        Insets.pad(findViewById(R.id.root));
        TextView log = findViewById(R.id.log);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        toolbar.setOnMenuItemClickListener(item -> {
            getSystemService(ClipboardManager.class)
                    .setPrimaryClip(ClipData.newPlainText("log", VpnState.logText()));
            Snackbar.make(log, R.string.log_copied, Snackbar.LENGTH_SHORT).show();
            return true;
        });
        VpnState.logVersion().observe(this, n -> {
            String text = VpnState.logText();
            log.setText(text.isEmpty() ? getString(R.string.log_empty) : text);
        });
    }
}
