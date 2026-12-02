package com.rocoplayer.rocoeq.ui;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.chip.Chip;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.rocoplayer.rocoeq.MainActivity;
import com.rocoplayer.rocoeq.core.EqConfig;
import com.rocoplayer.rocoeq.databinding.FragmentGraphicEqBinding;

import java.util.Locale;

public class GraphicEqFragment extends Fragment implements MainActivity.ConfigAware {

    private static final String[] PRESET_NAMES = {"平直", "低音", "人声", "高音", "响度"};

    private FragmentGraphicEqBinding b;
    private MainActivity activity;
    private boolean refreshing;
    private final Handler applyHandler = new Handler(Looper.getMainLooper());
    private final Runnable applyRunnable = () -> {
        if (activity != null) {
            activity.onConfigChanged();
        }
    };

    @Override
    public void onDestroyView() {
        applyHandler.removeCallbacks(applyRunnable);
        super.onDestroyView();
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        b = FragmentGraphicEqBinding.inflate(inflater, container, false);
        return b.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        activity = (MainActivity) requireActivity();
        EqConfig config = activity.config();

        b.sectionSwitch.setChecked(config.graphicEnabled);
        b.sectionSwitch.setOnCheckedChangeListener((v, on) -> {
            if (refreshing) {
                return;
            }
            config.graphicEnabled = on;
            activity.onConfigChanged();
        });

        b.curve.setGains(config.graphicGains);
        // 曲线按 10 个 PEAK 滤波器的真实响应画，不再用 10 点插值
        b.curve.setCurveProvider(config::graphicDbAt);
        b.curve.setListener(gains -> {
            config.parametric = false;
            config.graphicGains = gains.clone();
            // 拖过控制点就不再是某个预设了，清掉选中避免误导
            b.presetGroup.clearCheck();
            // 每次 MOVE 都全量重算 97 段太频繁，合并成 60ms 一次
            applyHandler.removeCallbacks(applyRunnable);
            applyHandler.postDelayed(applyRunnable, 60L);
        });

        for (int i = 0; i < PRESET_NAMES.length; i++) {
            Chip chip = new Chip(requireContext());
            chip.setText(PRESET_NAMES[i]);
            chip.setCheckable(true);
            chip.setId(View.generateViewId());
            chip.setTag(i);
            chip.setOnClickListener(v -> {
                int index = (int) v.getTag();
                config.applyPreset(index);
                config.parametric = false;
                b.curve.setGains(config.graphicGains);
                syncPreamp();
                activity.onConfigChanged();
            });
            b.presetGroup.addView(chip);
        }

        b.preamp.setValue(config.preampDb);
        b.preamp.addOnChangeListener((slider, value, fromUser) -> {
            config.preampDb = value;
            b.preampValue.setText(formatDb(value));
            if (fromUser) {
                activity.onConfigChanged();
            }
        });

        refresh();
    }

    @Override
    public void refresh() {
        if (activity == null || b == null) {
            return;
        }
        EqConfig config = activity.config();
        refreshing = true;
        try {
            b.sectionSwitch.setChecked(config.graphicEnabled);
            b.curve.setAlpha(config.graphicEnabled ? 1f : 0.4f);
            b.curve.setGains(config.graphicGains);
            b.preamp.setValue(Math.round(config.preampDb * 2f) / 2f);
            b.preampValue.setText(formatDb(config.preampDb));
        } finally {
            refreshing = false;
        }
    }

    private void syncPreamp() {
        EqConfig config = activity.config();
        b.preamp.setValue(Math.round(config.preampDb * 2f) / 2f);
        b.preampValue.setText(formatDb(config.preampDb));
    }

    private static String formatDb(float db) {
        return String.format(Locale.US, "%+.1f dB", db);
    }
}
