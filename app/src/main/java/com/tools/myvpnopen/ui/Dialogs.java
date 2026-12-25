package com.tools.myvpnopen.ui;

import android.content.Context;
import android.text.InputType;
import android.widget.EditText;
import android.widget.FrameLayout;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.tools.myvpnopen.R;

import java.util.function.Consumer;

final class Dialogs {

    private Dialogs() {
    }

    static void message(Context c, String text) {
        new MaterialAlertDialogBuilder(c).setMessage(text).setPositiveButton(R.string.ok, null).show();
    }

    static void ask(Context c, String question, boolean echo, Consumer<String> onAnswer) {
        EditText input = new EditText(c);
        input.setInputType(InputType.TYPE_CLASS_TEXT | (echo
                ? InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS : InputType.TYPE_TEXT_VARIATION_PASSWORD));
        FrameLayout box = new FrameLayout(c);
        int pad = Math.round(24 * c.getResources().getDisplayMetrics().density);
        box.setPadding(pad, 0, pad, 0);
        box.addView(input);
        new MaterialAlertDialogBuilder(c)
                .setTitle(R.string.challenge_title)
                .setMessage(question)
                .setView(box)
                .setPositiveButton(R.string.ok, (d, w) -> onAnswer.accept(input.getText().toString()))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
