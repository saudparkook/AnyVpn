package com.tools.myvpnopen.ui;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.view.View;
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

    static void browse(Context c, String link) {
        try {
            c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link)).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException e) {
            message(c, link);
        }
    }

    static void ask(Context c, String question, boolean echo, Consumer<String> onAnswer) {
        ask(c, c.getString(R.string.challenge_title), question, "", echo
                ? InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS : InputType.TYPE_TEXT_VARIATION_PASSWORD, onAnswer);
    }

    static void ask(Context c, String title, String question, String initial, Consumer<String> onAnswer) {
        ask(c, title, question, initial, InputType.TYPE_TEXT_VARIATION_URI, onAnswer);
    }

    static void askName(Context c, String title, String initial, Consumer<String> onAnswer) {
        ask(c, title, null, initial, InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, onAnswer);
    }

    private static void ask(Context c, String title, String question, String initial, int type,
                            Consumer<String> onAnswer) {
        EditText input = new EditText(c);
        input.setInputType(InputType.TYPE_CLASS_TEXT | type);
        input.setTextDirection(type == InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                ? View.TEXT_DIRECTION_FIRST_STRONG : View.TEXT_DIRECTION_LTR);
        input.setText(initial);
        input.setSelection(initial.length());
        FrameLayout box = new FrameLayout(c);
        int pad = Math.round(24 * c.getResources().getDisplayMetrics().density);
        box.setPadding(pad, 0, pad, 0);
        box.addView(input);
        new MaterialAlertDialogBuilder(c)
                .setTitle(title)
                .setMessage(question)
                .setView(box)
                .setPositiveButton(R.string.ok, (d, w) -> onAnswer.accept(input.getText().toString()))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
