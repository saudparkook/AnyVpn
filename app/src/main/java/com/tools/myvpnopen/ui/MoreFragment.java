package com.tools.myvpnopen.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.tools.myvpnopen.R;

public class MoreFragment extends Fragment {

    public MoreFragment() {
        super(R.layout.fragment_more);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle saved) {
        view.findViewById(R.id.log).setOnClickListener(v ->
                startActivity(new Intent(requireContext(), LogActivity.class)));
        view.findViewById(R.id.about).setOnClickListener(v ->
                startActivity(new Intent(requireContext(), AboutActivity.class)));
    }
}
