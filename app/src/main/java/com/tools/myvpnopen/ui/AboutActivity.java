package com.tools.myvpnopen.ui;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.tools.myvpnopen.R;

public class AboutActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_about);
        Insets.pad(findViewById(R.id.root));
        ((MaterialToolbar) findViewById(R.id.toolbar)).setNavigationOnClickListener(v -> finish());
        TextView version = findViewById(R.id.version);
        try {
            version.setText(getString(R.string.version,
                    getPackageManager().getPackageInfo(getPackageName(), 0).versionName));
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e);
        }
        link(R.id.link_site, R.string.link_site_url);
        link(R.id.link_telegram, R.string.link_telegram_url);
        link(R.id.link_instagram, R.string.link_instagram_url);
        link(R.id.link_github, R.string.link_github_url);
        link(R.id.link_hermit, R.string.link_hermit_url);
    }

    private void link(int view, int url) {
        findViewById(view).setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(getString(url))));
            } catch (ActivityNotFoundException e) {
                Dialogs.message(this, getString(url));
            }
        });
    }
}
