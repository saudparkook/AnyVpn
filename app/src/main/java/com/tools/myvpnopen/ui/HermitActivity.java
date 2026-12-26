package com.tools.myvpnopen.ui;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.appbar.MaterialToolbar;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Server;
import com.tools.myvpnopen.data.ServerStore;
import com.tools.myvpnopen.hermit.HermitBox;
import com.tools.myvpnopen.hermit.HermitContent;
import com.tools.myvpnopen.hermit.HermitKeys;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

/** Opens a hermit configuration, says what it does and adds it when the user agrees. */
public class HermitActivity extends AppCompatActivity {

    private static final String EXTRA_PICK = "pick";

    /** Too large for an Intent. */
    private static String handedOver;

    static void open(Context c, String text) {
        handedOver = text;
        c.startActivity(new Intent(c, HermitActivity.class));
    }

    static void pick(Context c) {
        c.startActivity(new Intent(c, HermitActivity.class).putExtra(EXTRA_PICK, true));
    }

    /** Survives a rotation while the file is being opened. */
    public static final class Model extends AndroidViewModel {
        final MutableLiveData<Boolean> busy = new MutableLiveData<>(false);
        final MutableLiveData<Server> server = new MutableLiveData<>();
        final MutableLiveData<HermitBox.Problem> problem = new MutableLiveData<>();
        String text;

        public Model(@NonNull Application app) {
            super(app);
        }

        void read(Uri uri) {
            work(() -> {
                text = download(uri);
                unlock(null);
            });
        }

        void open(String password) {
            work(() -> unlock(password));
        }

        private interface Task {
            void run() throws HermitBox.BoxException, GeneralSecurityException;
        }

        private void work(Task task) {
            if (Boolean.TRUE.equals(busy.getValue())) return;
            busy.setValue(true);
            new Thread(() -> {
                try {
                    task.run();
                } catch (HermitBox.BoxException e) {
                    problem.postValue(e.problem);
                } catch (GeneralSecurityException e) {
                    problem.postValue(HermitBox.Problem.DAMAGED);
                }
                busy.postValue(false);
            }, "hermit-open").start();
        }

        private void unlock(String password) throws HermitBox.BoxException, GeneralSecurityException {
            Server s = HermitContent.read(HermitKeys.get(getApplication()).open(text, password));
            problem.postValue(null);
            server.postValue(s);
        }

        private String download(Uri uri) throws HermitBox.BoxException {
            try (InputStream in = getApplication().getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("no stream");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    if (out.size() > HermitBox.MAX_LENGTH) throw new HermitBox.BoxException(HermitBox.Problem.NOT_HERMIT);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            } catch (IOException | SecurityException e) {
                throw new HermitBox.BoxException(HermitBox.Problem.NOT_HERMIT);
            }
        }
    }

    private Model model;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        model = new ViewModelProvider(this).get(Model.class);
        ActivityResultLauncher<String[]> picker = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(), uri -> {
                    if (uri == null) finish();
                    else model.read(uri);
                });
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_hermit);
        Insets.pad(findViewById(R.id.root));
        ((MaterialToolbar) findViewById(R.id.toolbar)).setNavigationOnClickListener(v -> finish());

        EditText password = findViewById(R.id.password);
        findViewById(R.id.unlock).setOnClickListener(v -> model.open(password.getText().toString().trim()));
        findViewById(R.id.phone_code).setOnClickListener(v -> HermitTexts.showCode(this));
        findViewById(R.id.add).setOnClickListener(v -> add(model.server.getValue()));
        model.busy.observe(this, busy -> {
            findViewById(R.id.busy).setVisibility(busy ? View.VISIBLE : View.INVISIBLE);
            findViewById(R.id.unlock).setEnabled(!busy);
        });
        model.problem.observe(this, this::show);
        model.server.observe(this, this::show);

        if (saved != null && (model.text != null || Boolean.TRUE.equals(model.busy.getValue()))) return;
        Uri data = getIntent().getData();
        if (getIntent().getBooleanExtra(EXTRA_PICK, false)) {
            if (saved == null) picker.launch(new String[]{"*/*"});
        } else if (data != null && "content".equals(data.getScheme())) {
            model.read(data);
        } else {
            model.text = data != null ? getIntent().getDataString() : handedOver;
            handedOver = null;
            if (model.text == null) finish();
            else model.open(null);
        }
    }

    private void visible(int id, boolean on) {
        findViewById(id).setVisibility(on ? View.VISIBLE : View.GONE);
    }

    private void show(HermitBox.Problem p) {
        boolean password = p == HermitBox.Problem.PASSWORD_NEEDED || p == HermitBox.Problem.WRONG_PASSWORD;
        visible(R.id.password_box, password);
        visible(R.id.unlock, password);
        visible(R.id.phone_code, p == HermitBox.Problem.OTHER_PHONE);
        TextView message = findViewById(R.id.message);
        if (p == null) message.setText("");
        else message.setText(p == HermitBox.Problem.PASSWORD_NEEDED ? R.string.hermit_password_needed
                : p == HermitBox.Problem.WRONG_PASSWORD ? R.string.hermit_password_wrong
                : p == HermitBox.Problem.OTHER_PHONE ? R.string.hermit_other_phone
                : p == HermitBox.Problem.NEWER ? R.string.hermit_newer
                : p == HermitBox.Problem.DAMAGED ? R.string.hermit_damaged : R.string.hermit_not);
    }

    private void show(Server s) {
        visible(R.id.content, s != null);
        visible(R.id.add, s != null);
        if (s == null) return;
        ((TextView) findViewById(R.id.name)).setText(s.name);
        ((TextView) findViewById(R.id.does)).setText(HermitTexts.describe(this, s));
        boolean expired = s.hermit.expired(System.currentTimeMillis(), 0);
        findViewById(R.id.add).setEnabled(!expired);
        if (expired) ((TextView) findViewById(R.id.message)).setText(R.string.hermit_expired);
    }

    private void add(Server s) {
        ServerStore store = ServerStore.get(this);
        try {
            for (Server old : store.list()) {
                if (old.hermit == null || !old.hermit.id.equals(s.hermit.id)) continue;
                // The same file again: keep what the user typed, and the time it has seen.
                s.seen = old.seen;
                if (s.hermit.ownLogin) {
                    s.user = old.user;
                    s.password = old.password;
                    s.keyPassword = old.keyPassword;
                }
                store.remove(old.id);
            }
            store.put(s);
        } catch (IOException e) {
            Dialogs.message(this, getString(R.string.error_save, e.getMessage()));
            return;
        }
        store.select(s.id);
        startActivity(new Intent(this, MainActivity.class).putExtra(MainActivity.EXTRA_HOME, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }
}
