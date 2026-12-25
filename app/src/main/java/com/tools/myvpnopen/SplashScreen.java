package com.tools.myvpnopen;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.appcompat.app.AppCompatActivity;

import com.tools.myvpnopen.ui.Insets;
import com.tools.myvpnopen.ui.MainActivity;

/** Welcome screen and launcher entry point. */
public class SplashScreen extends AppCompatActivity {

    private static final long DURATION_MS = 3000;
    private static final long FADE_MS = 600;

    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        SystemBarStyle dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT);
        EdgeToEdge.enable(this, dark, dark);
        setContentView(R.layout.activity_splash);
        Insets.pad(findViewById(R.id.root));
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
        handler.postDelayed(this::open, DURATION_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacksAndMessages(null);
    }

    private void open() {
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }
}
