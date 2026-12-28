package com.tools.myvpnopen.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Appearance;
import com.tools.myvpnopen.data.Settings;

import java.util.function.IntConsumer;

public class MoreFragment extends Fragment {

    public MoreFragment() {
        super(R.layout.fragment_more);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle saved) {
        int[] languages = {R.string.language_en, R.string.language_fa, R.string.language_de, R.string.language_ar};
        int language = Appearance.LANGUAGES.indexOf(Appearance.language());
        ((TextView) view.findViewById(R.id.language_value)).setText(languages[language]);
        view.findViewById(R.id.language).setOnClickListener(v -> choose(R.string.language, languages, language,
                i -> Appearance.setLanguage(Appearance.LANGUAGES.get(i))));

        int[] themes = {R.string.theme_system, R.string.theme_light, R.string.theme_dark};
        int theme = Appearance.THEMES.indexOf(Appearance.theme(requireContext()));
        ((TextView) view.findViewById(R.id.theme_value)).setText(themes[theme]);
        view.findViewById(R.id.theme).setOnClickListener(v -> choose(R.string.theme, themes, theme, i -> {
            Appearance.setTheme(requireContext(), Appearance.THEMES.get(i));
            // The screen is only drawn again when the colours really change.
            getParentFragmentManager().beginTransaction().replace(R.id.content, new MoreFragment())
                    .commitAllowingStateLoss();
        }));

        int[] switches = {R.string.switch_ask, R.string.switch_auto};
        Settings settings = new Settings(requireContext());
        TextView switchValue = view.findViewById(R.id.switching_value);
        switchValue.setText(switches[settings.autoSwitch() ? 1 : 0]);
        view.findViewById(R.id.switching).setOnClickListener(v ->
                choose(R.string.switching, switches, settings.autoSwitch() ? 1 : 0, i -> {
                    settings.setAutoSwitch(i == 1);
                    switchValue.setText(switches[i]);
                }));

        ((TextView) view.findViewById(R.id.free_value)).setText(
                FreeDialog.name(FreeServers.get(requireContext()).region()));
        view.findViewById(R.id.free).setOnClickListener(v -> FreeDialog.show((MainActivity) requireActivity()));

        view.findViewById(R.id.hermit_make).setOnClickListener(v -> HermitBuilderActivity.choose(requireActivity()));
        view.findViewById(R.id.phone_code).setOnClickListener(v -> HermitTexts.showCode(requireActivity()));

        view.findViewById(R.id.log).setOnClickListener(v ->
                startActivity(new Intent(requireContext(), LogActivity.class)));
        view.findViewById(R.id.about).setOnClickListener(v ->
                startActivity(new Intent(requireContext(), AboutActivity.class)));
    }

    private void choose(int title, int[] names, int current, IntConsumer onChosen) {
        String[] items = new String[names.length];
        for (int i = 0; i < items.length; i++) items[i] = getString(names[i]);
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(title)
                .setSingleChoiceItems(items, current, (d, i) -> {
                    d.dismiss();
                    if (i != current) onChosen.accept(i);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
