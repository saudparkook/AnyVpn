package com.tools.myvpnopen.ui;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.datepicker.CalendarConstraints;
import com.google.android.material.datepicker.DateValidatorPointForward;
import com.google.android.material.datepicker.MaterialDatePicker;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.data.ServerStore;
import com.tools.myvpnopen.hermit.HermitContent;
import com.tools.myvpnopen.hermit.HermitKeys;
import com.tools.myvpnopen.hermit.HermitRules;
import com.tools.myvpnopen.hermit.PhoneCode;
import com.tools.myvpnopen.openvpn.ProfileInfo;
import com.tools.myvpnopen.v2ray.HttpPaths;
import com.tools.myvpnopen.vpn.SplitTunnel;
import com.tools.myvpnopen.vpn.VpnProtocol;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;

/** Where a seller turns a server into a hermit configuration for a customer. */
public class HermitBuilderActivity extends AppCompatActivity {

    private static final String EXTRA_ID = "id";
    private static final String END = ".hermit";
    private static final int IMAGE_SIDE = 1080;
    private static final int IMAGE_BYTES = 200 * 1024;
    /** Longer texts are cut by messengers. */
    private static final int MAX_COPY = 4000;

    static Intent intent(Context c, String id) {
        return new Intent(c, HermitBuilderActivity.class).putExtra(EXTRA_ID, id);
    }

    /** Asks for the server first. */
    static void choose(Activity a) {
        List<Server> own = new ArrayList<>();
        for (Server s : ServerStore.get(a).list()) if (s.hermit == null && !s.isFree()) own.add(s);
        if (own.isEmpty()) {
            Dialogs.message(a, a.getString(R.string.hermit_no_servers));
            return;
        }
        String[] names = new String[own.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = a.getString(R.string.server_summary, own.get(i).name, ServersFragment.badge(own.get(i)));
        }
        new MaterialAlertDialogBuilder(a)
                .setTitle(R.string.hermit_choose)
                .setItems(names, (d, i) -> a.startActivity(intent(a, own.get(i).id)))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** What the views do not keep by themselves. */
    public static final class Model extends AndroidViewModel {
        final MutableLiveData<byte[]> image = new MutableLiveData<>();
        final MutableLiveData<Boolean> busy = new MutableLiveData<>(false);
        /** The finished file, until its dialog is closed. */
        final MutableLiveData<String> made = new MutableLiveData<>();
        /** Text resource of a problem, until it was shown. */
        final MutableLiveData<Integer> problem = new MutableLiveData<>();
        Map<String, String> apps = new LinkedHashMap<>();
        long expires;
        String fileName;

        public Model(@NonNull Application app) {
            super(app);
        }

        void load(Uri uri) {
            busy.setValue(true);
            new Thread(() -> {
                try {
                    image.postValue(shrink(uri));
                } catch (IOException | RuntimeException | OutOfMemoryError e) {
                    problem.postValue(R.string.error_read);
                }
                busy.postValue(false);
            }, "hermit-image").start();
        }

        private byte[] shrink(Uri uri) throws IOException {
            Bitmap b;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getApplication().getContentResolver(), uri),
                        (decoder, info, source) -> {
                            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                            float f = factor(info.getSize().getWidth(), info.getSize().getHeight());
                            decoder.setTargetSize(Math.max(1, Math.round(info.getSize().getWidth() * f)),
                                    Math.max(1, Math.round(info.getSize().getHeight() * f)));
                        });
            } else {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                decode(uri, o);
                o.inSampleSize = 1;
                while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > 2 * IMAGE_SIDE) o.inSampleSize *= 2;
                o.inJustDecodeBounds = false;
                b = decode(uri, o);
                if (b == null) throw new IOException("not an image");
                float f = factor(b.getWidth(), b.getHeight());
                b = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * f)),
                        Math.max(1, Math.round(b.getHeight() * f)), true);
            }
            // JPEG has no transparency; without this it would turn black.
            Bitmap flat = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(flat);
            c.drawColor(Color.WHITE);
            c.drawBitmap(b, 0, 0, null);
            for (int quality = 85; ; quality -= 15) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                flat.compress(Bitmap.CompressFormat.JPEG, quality, out);
                if (out.size() <= IMAGE_BYTES || quality <= 25) return out.toByteArray();
            }
        }

        private Bitmap decode(Uri uri, BitmapFactory.Options o) throws IOException {
            try (InputStream in = getApplication().getContentResolver().openInputStream(uri)) {
                return BitmapFactory.decodeStream(in, null, o);
            }
        }

        private static float factor(int width, int height) {
            return Math.min(1, (float) IMAGE_SIDE / Math.max(width, height));
        }

        void make(Server server, String password, byte[] phone) {
            busy.setValue(true);
            new Thread(() -> {
                try {
                    made.postValue(HermitKeys.seal(HermitContent.write(server), password, phone));
                } catch (GeneralSecurityException e) {
                    problem.postValue(R.string.hermit_make_failed);
                }
                busy.postValue(false);
            }, "hermit-make").start();
        }
    }

    private Model model;
    private Server server;
    private boolean login;
    private EditText name;
    private CompoundButton ownLogin;
    private RadioGroup split;
    private MaterialButton pickApps;
    private EditText notice;
    private EditText link;
    private CompoundButton openLink;
    private MaterialButton expiry;
    private EditText password;
    private EditText phone;
    private ActivityResultLauncher<String> saver;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        model = new ViewModelProvider(this).get(Model.class);
        ActivityResultLauncher<Intent> picker = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), r -> {
                    if (r.getData() != null) model.apps = AppPickerActivity.picked(r.getData());
                    showApps();
                });
        ActivityResultLauncher<PickVisualMediaRequest> images = registerForActivityResult(
                new ActivityResultContracts.PickVisualMedia(), uri -> {
                    if (uri != null) model.load(uri);
                });
        saver = registerForActivityResult(
                new ActivityResultContracts.CreateDocument("application/octet-stream"), this::save);

        server = ServerStore.get(this).find(getIntent().getStringExtra(EXTRA_ID));
        if (server == null || server.hermit != null) {
            finish();
            return;
        }
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_hermit_builder);
        Insets.pad(findViewById(R.id.root));
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        name = findViewById(R.id.name);
        ownLogin = findViewById(R.id.own_login);
        split = findViewById(R.id.split);
        pickApps = findViewById(R.id.pick_apps);
        notice = findViewById(R.id.notice);
        link = findViewById(R.id.link);
        openLink = findViewById(R.id.open_link);
        expiry = findViewById(R.id.expiry);
        password = findViewById(R.id.password);
        phone = findViewById(R.id.phone);

        login = server.protocol == VpnProtocol.SSTP;
        if (server.protocol == VpnProtocol.OPENVPN) {
            ProfileInfo info = ProfileInfo.parse(server.config, server.legacy);
            login = info.needsCredentials || info.needsKeyPassword;
        }
        findViewById(R.id.login_box).setVisibility(login ? View.VISIBLE : View.GONE);
        if (saved == null) {
            name.setText(server.name);
            ownLogin.setChecked(login && server.password.isEmpty() && server.keyPassword.isEmpty());
        }

        split.setOnCheckedChangeListener((g, id) -> showApps());
        pickApps.setOnClickListener(v -> picker.launch(AppPickerActivity.pick(this, mode(), model.apps)));
        findViewById(R.id.image_pick).setOnClickListener(v -> images.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build()));
        findViewById(R.id.image_remove).setOnClickListener(v -> model.image.setValue(null));
        expiry.setOnClickListener(v -> pickDate());
        findViewById(R.id.expiry_remove).setOnClickListener(v -> {
            model.expires = 0;
            showExpiry();
        });
        View make = findViewById(R.id.make);
        make.setOnClickListener(v -> make());

        model.image.observe(this, jpeg -> {
            ImageView view = findViewById(R.id.image);
            view.setImageBitmap(HermitTexts.image(jpeg));
            view.setVisibility(jpeg == null ? View.GONE : View.VISIBLE);
            findViewById(R.id.image_remove).setVisibility(jpeg == null ? View.GONE : View.VISIBLE);
        });
        model.busy.observe(this, busy -> {
            findViewById(R.id.busy).setVisibility(busy ? View.VISIBLE : View.INVISIBLE);
            make.setEnabled(!busy);
        });
        model.problem.observe(this, text -> {
            if (text == null) return;
            model.problem.setValue(null);
            Dialogs.message(this, getString(text));
        });
        model.made.observe(this, this::deliver);
        showExpiry();
    }

    @Override
    protected void onStart() {
        super.onStart();
        // After the views were restored.
        if (server != null && split != null) showApps();
    }

    /** Null: the customer decides. */
    private SplitTunnel.Mode mode() {
        int id = split.getCheckedRadioButtonId();
        return id == R.id.split_all ? SplitTunnel.Mode.ALL
                : id == R.id.split_only ? SplitTunnel.Mode.ONLY_SELECTED
                : id == R.id.split_except ? SplitTunnel.Mode.EXCEPT_SELECTED : null;
    }

    private boolean needsApps() {
        return mode() == SplitTunnel.Mode.ONLY_SELECTED || mode() == SplitTunnel.Mode.EXCEPT_SELECTED;
    }

    private void showApps() {
        pickApps.setVisibility(needsApps() ? View.VISIBLE : View.GONE);
        pickApps.setText(getString(R.string.split_pick, model.apps.size()));
        TextView names = findViewById(R.id.app_names);
        names.setVisibility(needsApps() && !model.apps.isEmpty() ? View.VISIBLE : View.GONE);
        names.setText(String.join(getString(R.string.list_comma), model.apps.values()));
    }

    private void showExpiry() {
        expiry.setText(model.expires == 0 ? getString(R.string.hermit_unlimited)
                : getString(R.string.hermit_until, HermitTexts.date(model.expires - 1)));
        findViewById(R.id.expiry_remove).setVisibility(model.expires == 0 ? View.GONE : View.VISIBLE);
    }

    private void pickDate() {
        MaterialDatePicker<Long> p = MaterialDatePicker.Builder.datePicker()
                .setTitleText(R.string.hermit_expiry)
                .setCalendarConstraints(new CalendarConstraints.Builder()
                        .setValidator(DateValidatorPointForward.now()).build())
                .build();
        p.addOnPositiveButtonClickListener(utc -> {
            // The picker answers with midnight in Greenwich; it lasts to the end of that day here.
            Calendar day = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            day.setTimeInMillis(utc);
            Calendar end = Calendar.getInstance();
            end.clear();
            end.set(day.get(Calendar.YEAR), day.get(Calendar.MONTH), day.get(Calendar.DAY_OF_MONTH) + 1);
            model.expires = end.getTimeInMillis();
            showExpiry();
        });
        p.show(getSupportFragmentManager(), "expiry");
    }

    private void make() {
        Server s = ServerStore.get(this).find(server.id);
        if (s == null) return;
        boolean own = login && ownLogin.isChecked();
        if (own) {
            s.user = "";
            s.password = "";
            s.keyPassword = "";
        } else if (login && !hasLogin(s)) {
            Dialogs.message(this, getString(R.string.hermit_login_missing));
            return;
        }
        if (needsApps() && model.apps.isEmpty()) {
            Dialogs.message(this, getString(R.string.error_no_apps));
            return;
        }
        String address = link.getText().toString().trim();
        if (!address.isEmpty() && !address.contains("://")) address = "https://" + address;
        if (!address.isEmpty() && !HermitRules.isLink(address)) {
            Dialogs.message(this, getString(R.string.hermit_link_invalid));
            return;
        }
        byte[] key = null;
        String code = phone.getText().toString().trim();
        if (!code.isEmpty() && (key = PhoneCode.parse(code)) == null) {
            Dialogs.message(this, getString(R.string.hermit_phone_invalid));
            return;
        }
        // The customer has no list to look the path up in.
        s.path = new HttpPaths(ServerStore.get(this).list()).of(s);
        String title = name.getText().toString().trim();
        if (!title.isEmpty()) s.name = title;
        s.hermit = new HermitRules(UUID.randomUUID().toString(), mode(),
                needsApps() ? model.apps : new LinkedHashMap<>(), notice.getText().toString().trim(), address,
                openLink.isChecked() && !address.isEmpty(), model.expires, System.currentTimeMillis(),
                model.image.getValue(), own);
        model.fileName = Exporter.fileName(s.name, END);
        model.make(s, password.getText().toString().trim(), key);
    }

    private boolean hasLogin(Server s) {
        if (s.protocol == VpnProtocol.SSTP) return !s.user.isEmpty() && !s.password.isEmpty();
        ProfileInfo info = ProfileInfo.parse(s.config, s.legacy);
        boolean user = !s.user.isEmpty() || !info.lockedUser.isEmpty();
        return (!info.needsCredentials || user && !s.password.isEmpty())
                && (!info.needsKeyPassword || !s.keyPassword.isEmpty());
    }

    private void deliver(String text) {
        if (text == null) return;
        List<Integer> titles = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        titles.add(R.string.hermit_share);
        actions.add(() -> {
            model.made.setValue(null);
            new Exporter(this).shareFile(model.fileName.substring(0, model.fileName.length() - END.length()), END,
                    "application/octet-stream", text);
        });
        titles.add(R.string.hermit_save);
        actions.add(() -> saver.launch(model.fileName));
        if (text.length() <= MAX_COPY) {
            titles.add(R.string.hermit_copy);
            actions.add(() -> {
                model.made.setValue(null);
                Exporter.copy(this, text, R.string.hermit_copied);
            });
        }
        String[] items = new String[titles.size()];
        for (int i = 0; i < items.length; i++) items[i] = getString(titles.get(i));
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.hermit_ready, model.fileName))
                .setItems(items, (d, i) -> actions.get(i).run())
                .setNegativeButton(R.string.close, (d, w) -> model.made.setValue(null))
                .setOnCancelListener(d -> model.made.setValue(null))
                .show();
    }

    private void save(Uri uri) {
        String text = model.made.getValue();
        model.made.setValue(null);
        if (uri == null || text == null) return;
        try (OutputStream out = getContentResolver().openOutputStream(uri)) {
            if (out == null) throw new IOException("no stream");
            out.write(text.getBytes(StandardCharsets.UTF_8));
            android.widget.Toast.makeText(this, R.string.hermit_saved, android.widget.Toast.LENGTH_SHORT).show();
        } catch (IOException | SecurityException e) {
            Dialogs.message(this, getString(R.string.error_save, e.getMessage()));
        }
    }
}
