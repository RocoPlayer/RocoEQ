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

import com.google.android.material.materialswitch.MaterialSwitch;
import com.rocoplayer.rocoeq.MainActivity;
import com.rocoplayer.rocoeq.R;
import com.rocoplayer.rocoeq.component.KnobView;
import com.rocoplayer.rocoeq.core.EqConfig;
import com.rocoplayer.rocoeq.databinding.FragmentFiveBandBinding;

/**
 * 5 段高低音：低音 / 中低 / 中音 / 中高 / 高音，五个 PEAK 独立调节。
 * 频点与 Q 和 RocoDSP 的 FiveBand 一致（70/350/1.25k/3k/10k，Q=1.3）。
 */
public class FiveBandFragment extends Fragment implements MainActivity.ConfigAware {

    private static final int[] LABELS = {
            R.string.five_band_low,
            R.string.five_band_low_mid,
            R.string.five_band_mid,
            R.string.five_band_high_mid,
            R.string.five_band_high
    };

    private FragmentFiveBandBinding b;
    private MainActivity activity;
    private final KnobView[] knobs = new KnobView[EqConfig.FIVE_BAND_FREQS.length];
    private boolean refreshing;
    private final Handler applyHandler = new Handler(Looper.getMainLooper());
    private final Runnable applyRunnable = () -> {
        if (activity != null) {
            activity.onConfigChanged();
        }
    };

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        b = FragmentFiveBandBinding.inflate(inflater, container, false);
        return b.getRoot();
    }

    @Override
    public void onDestroyView() {
        applyHandler.removeCallbacks(applyRunnable);
        super.onDestroyView();
        b = null;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        activity = (MainActivity) requireActivity();
        EqConfig config = activity.config();

        b.curve.setProvider(config::dbAt);

        b.sectionSwitch.setChecked(config.fiveBandEnabled);
        b.sectionSwitch.setOnCheckedChangeListener((v, on) -> {
            if (refreshing) {
                return;
            }
            config.fiveBandEnabled = on;
            activity.onConfigChanged();
        });

        KnobView[] views = {b.knobLow, b.knobLowMid, b.knobMid, b.knobHighMid, b.knobHigh};
        for (int i = 0; i < views.length; i++) {
            final int index = i;
            KnobView knob = views[i];
            knob.setRange(EqConfig.PARAM_MIN_DB, EqConfig.PARAM_MAX_DB, 0.5f, 0f);
            knob.setUnit("dB");
            knob.setDecimalPlaces(1);
            knob.setLabel(getString(LABELS[i]));
            knob.setOnValueChangeListener((v, db) -> {
                activity.config().fiveBandGains[index] = db;
                b.curve.invalidate();
                scheduleApply();
            });
            knobs[i] = knob;
        }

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
            b.sectionSwitch.setChecked(config.fiveBandEnabled);
            float alpha = config.fiveBandEnabled ? 1f : 0.4f;
            b.curve.setAlpha(alpha);
            for (KnobView knob : knobs) {
                knob.setAlpha(alpha);
            }
            for (int i = 0; i < knobs.length && i < config.fiveBandGains.length; i++) {
                knobs[i].setValue(config.fiveBandGains[i]);
            }
            b.curve.invalidate();
        } finally {
            refreshing = false;
        }
    }

    /** 旋钮每秒能推几十次，合并成 60ms 一次落盘 + 下发。 */
    private void scheduleApply() {
        applyHandler.removeCallbacks(applyRunnable);
        applyHandler.postDelayed(applyRunnable, 60L);
    }
}
