package com.tools.myvpnopen.ui;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Settings;
import com.tools.myvpnopen.vpn.SplitTunnel;

import java.text.Collator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Lets the user tick the apps of one split tunnelling mode. */
public class AppPickerActivity extends AppCompatActivity {

    private static final String EXTRA_MODE = "mode";
    private static final String EXTRA_APPS = "apps";
    private static final String EXTRA_LABELS = "labels";

    static Intent intent(Context c, SplitTunnel.Mode mode) {
        return new Intent(c, AppPickerActivity.class).putExtra(EXTRA_MODE, mode.name());
    }

    /** Picks apps for something else than the settings; the result is read with {@link #picked}. */
    static Intent pick(Context c, SplitTunnel.Mode mode, Map<String, String> selected) {
        return intent(c, mode).putStringArrayListExtra(EXTRA_APPS, new ArrayList<>(selected.keySet()))
                .putStringArrayListExtra(EXTRA_LABELS, new ArrayList<>(selected.values()));
    }

    static Map<String, String> picked(Intent data) {
        List<String> apps = data.getStringArrayListExtra(EXTRA_APPS);
        List<String> labels = data.getStringArrayListExtra(EXTRA_LABELS);
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < apps.size(); i++) map.put(apps.get(i), labels.get(i));
        return map;
    }

    private static final class App {
        final String packageName;
        final String label;
        final Drawable icon;

        App(String packageName, String label, Drawable icon) {
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
        }
    }

    private Settings settings;
    private SplitTunnel.Mode mode;
    private Set<String> selected;
    /** Null when the selection belongs to the settings. */
    private Map<String, String> picked;
    private List<App> all = new ArrayList<>();
    private final Adapter adapter = new Adapter();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_app_picker);
        Insets.pad(findViewById(R.id.root));

        settings = new Settings(this);
        mode = SplitTunnel.Mode.valueOf(getIntent().getStringExtra(EXTRA_MODE));
        selected = settings.splitApps(mode);
        if (getIntent().hasExtra(EXTRA_APPS)) {
            picked = picked(state == null ? getIntent() : new Intent().putExtras(state.getBundle(EXTRA_APPS)));
            selected = new HashSet<>(picked.keySet());
            sendResult();
        }

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setTitle(mode == SplitTunnel.Mode.ONLY_SELECTED
                ? R.string.apps_only_title : R.string.apps_except_title);
        toolbar.setNavigationOnClickListener(v -> finish());

        RecyclerView list = findViewById(R.id.apps);
        list.setAdapter(adapter);
        EditText search = findViewById(R.id.search);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                adapter.filter(s.toString());
            }
        });

        new Thread(() -> {
            List<App> apps = load(getApplicationContext());
            runOnUiThread(() -> {
                findViewById(R.id.progress).setVisibility(View.GONE);
                all = apps;
                adapter.filter(search.getText().toString());
            });
        }, "load-apps").start();
    }

    private void sendResult() {
        setResult(RESULT_OK, pick(this, mode, picked));
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle out) {
        super.onSaveInstanceState(out);
        if (picked != null) out.putBundle(EXTRA_APPS, pick(this, mode, picked).getExtras());
    }

    private List<App> load(Context context) {
        PackageManager pm = context.getPackageManager();
        Map<String, ApplicationInfo> found = new HashMap<>();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo r : pm.queryIntentActivities(launcher, 0)) {
            found.put(r.activityInfo.packageName, r.activityInfo.applicationInfo);
        }
        try {
            // Push messages and Play downloads of other apps run in here.
            found.put("com.google.android.gms", pm.getApplicationInfo("com.google.android.gms", 0));
        } catch (PackageManager.NameNotFoundException e) {
            // No Google services on this phone.
        }
        found.remove(context.getPackageName());

        List<App> apps = new ArrayList<>();
        for (ApplicationInfo i : found.values()) {
            apps.add(new App(i.packageName, i.loadLabel(pm).toString(), i.loadIcon(pm)));
        }
        Collator collator = Collator.getInstance();
        apps.sort((a, b) -> {
            boolean sa = selected.contains(a.packageName);
            boolean sb = selected.contains(b.packageName);
            return sa != sb ? (sa ? -1 : 1) : collator.compare(a.label, b.label);
        });
        return apps;
    }

    private final class Adapter extends RecyclerView.Adapter<Row> {
        private List<App> shown = new ArrayList<>();

        void filter(String query) {
            String q = query.trim().toLowerCase(Locale.ROOT);
            shown = new ArrayList<>();
            for (App a : all) {
                if (a.label.toLowerCase(Locale.ROOT).contains(q) || a.packageName.contains(q)) shown.add(a);
            }
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public Row onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            return new Row(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_app, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Row row, int position) {
            App a = shown.get(position);
            row.icon.setImageDrawable(a.icon);
            row.label.setText(a.label);
            row.packageName.setText(a.packageName);
            row.check.setChecked(selected.contains(a.packageName));
            row.check.setContentDescription(a.label);
            row.itemView.setOnClickListener(v -> {
                if (!selected.remove(a.packageName)) selected.add(a.packageName);
                row.check.setChecked(selected.contains(a.packageName));
                if (picked == null) {
                    settings.setSplitApps(mode, selected);
                } else {
                    if (picked.remove(a.packageName) == null) picked.put(a.packageName, a.label);
                    sendResult();
                }
            });
        }

        @Override
        public int getItemCount() {
            return shown.size();
        }
    }

    private static final class Row extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView label;
        final TextView packageName;
        final CheckBox check;

        Row(View v) {
            super(v);
            icon = v.findViewById(R.id.icon);
            label = v.findViewById(R.id.label);
            packageName = v.findViewById(R.id.package_name);
            check = v.findViewById(R.id.check);
        }
    }
}
