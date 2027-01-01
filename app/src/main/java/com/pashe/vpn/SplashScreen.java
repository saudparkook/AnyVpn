package com.pashe.vpn;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.appcompat.app.AppCompatActivity;

import com.pashe.vpn.data.Appearance;
import com.pashe.vpn.ui.Insets;
import com.pashe.vpn.ui.MainActivity;

/** Welcome screen and launcher entry point. Asks for the language at the first start. */
public class SplashScreen extends AppCompatActivity {

    private static final long DURATION_MS = 3000;
    private static final long FADE_MS = 600;
    private static final String ASKING = "asking";
    /** In the order of {@link Appearance#LANGUAGES}. */
    private static final int[] BUTTONS = {R.id.language_en, R.id.language_fa, R.id.language_de, R.id.language_ar};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean asking;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        SystemBarStyle dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT);
        EdgeToEdge.enable(this, dark, dark);
        setContentView(R.layout.activity_splash);
        Insets.pad(findViewById(R.id.root));
        for (int i = 0; i < BUTTONS.length; i++) {
            String language = Appearance.LANGUAGES.get(i);
            findViewById(BUTTONS[i]).setOnClickListener(v -> choose(language));
        }
        if (saved != null && saved.getBoolean(ASKING)) ask();
        if (saved == null) {
            View brand = findViewById(R.id.brand);
            brand.setAlpha(0);
            brand.setScaleX(0.9f);
            brand.setScaleY(0.9f);
            brand.animate().alpha(1).scaleX(1).scaleY(1).setDuration(FADE_MS);
        }
    }

    // Only counts while it is in front, so leaving the app really leaves it.
    // onStop() would be too late: it can come seconds after finish().
    @Override
    protected void onResume() {
        super.onResume();
        if (!asking) handler.postDelayed(Appearance.asked(this) ? this::open : this::ask, DURATION_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacksAndMessages(null);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean(ASKING, asking);
    }

    private void ask() {
        asking = true;
        findViewById(R.id.slogan).setVisibility(View.GONE);
        findViewById(R.id.languages).setVisibility(View.VISIBLE);
    }

    private void choose(String language) {
        Appearance.setAsked(this);
        Appearance.setLanguage(language);
        open();
    }

    private void open() {
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }
}
