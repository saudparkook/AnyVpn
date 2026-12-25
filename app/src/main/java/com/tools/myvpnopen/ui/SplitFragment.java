package com.tools.myvpnopen.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.tools.myvpnopen.R;
import com.tools.myvpnopen.data.Settings;
import com.tools.myvpnopen.vpn.SplitTunnel;

import java.util.Set;

/** Which apps use the VPN. */
public class SplitFragment extends Fragment {

    private Settings settings;
    private MaterialCardView all;
    private MaterialCardView only;
    private MaterialCardView except;
    private MaterialButton pick;
    /** The selection at the time the picker was opened. */
    private Set<String> before;

    private final ActivityResultLauncher<Intent> pickApps =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
                update();
                if (before != null && !before.equals(settings.splitApps(settings.splitMode()))) {
                    ((MainActivity) requireActivity()).offerReconnect();
                }
            });

    public SplitFragment() {
        super(R.layout.fragment_split);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle saved) {
        settings = new Settings(requireContext());
        all = view.findViewById(R.id.split_all);
        only = view.findViewById(R.id.split_only);
        except = view.findViewById(R.id.split_except);
        pick = view.findViewById(R.id.split_pick);
        all.setOnClickListener(v -> choose(SplitTunnel.Mode.ALL));
        only.setOnClickListener(v -> choose(SplitTunnel.Mode.ONLY_SELECTED));
        except.setOnClickListener(v -> choose(SplitTunnel.Mode.EXCEPT_SELECTED));
        pick.setOnClickListener(v -> {
            before = settings.splitApps(settings.splitMode());
            pickApps.launch(AppPickerActivity.intent(requireContext(), settings.splitMode()));
        });
        update();
    }

    private void choose(SplitTunnel.Mode mode) {
        if (mode == settings.splitMode()) return;
        settings.setSplitMode(mode);
        update();
        ((MainActivity) requireActivity()).offerReconnect();
    }

    private void update() {
        SplitTunnel.Mode mode = settings.splitMode();
        all.setChecked(mode == SplitTunnel.Mode.ALL);
        only.setChecked(mode == SplitTunnel.Mode.ONLY_SELECTED);
        except.setChecked(mode == SplitTunnel.Mode.EXCEPT_SELECTED);
        pick.setVisibility(mode == SplitTunnel.Mode.ALL ? View.GONE : View.VISIBLE);
        pick.setText(getString(R.string.split_pick, settings.splitApps(mode).size()));
    }
}
