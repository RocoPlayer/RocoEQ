package com.rocoplayer.rocoeq.ui;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.rocoplayer.rocoeq.MainActivity;
import com.rocoplayer.rocoeq.R;
import com.rocoplayer.rocoeq.component.KnobView;
import com.rocoplayer.rocoeq.core.EqConfig;
import com.rocoplayer.rocoeq.databinding.FragmentParametricEqBinding;
import com.rocoplayer.rocoeq.util.ColorScheme;

import java.util.Locale;

public class ParametricEqFragment extends Fragment implements MainActivity.ConfigAware {

    private static final String[] TYPES = {
            EqConfig.ParamBand.PEAK,
            EqConfig.ParamBand.LOW_SHELF,
            EqConfig.ParamBand.HIGH_SHELF,
            EqConfig.ParamBand.LOW_PASS,
            EqConfig.ParamBand.HIGH_PASS,
            EqConfig.ParamBand.NOTCH
    };
    private static final String[] TYPE_LABELS = {"峰值", "低架", "高架", "低通", "高通", "陷波"};

    private static final int KNOB_FREQ = 0, KNOB_GAIN = 1, KNOB_Q = 2;
    private static final int KNOB_BOX_DP = 96;

    private static final float LOG_MIN_FREQ = (float) Math.log10(20.0);
    private static final float LOG_MAX_FREQ = (float) Math.log10(20000.0);
    private static final float LOG_MIN_Q = (float) Math.log10(EqConfig.MIN_Q);
    private static final float LOG_MAX_Q = (float) Math.log10(EqConfig.MAX_Q);

    private FragmentParametricEqBinding b;
    private MainActivity activity;
    private final KnobView[] knobs = new KnobView[3];
    private int selected = -1;
    private int stripCount = -1;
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
        b = FragmentParametricEqBinding.inflate(inflater, container, false);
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
        if (config.bands.isEmpty()) {
            config.bands.add(new EqConfig.ParamBand());
        }
        selected = 0;

        b.sectionSwitch.setChecked(config.parametricEnabled);
        b.sectionSwitch.setOnCheckedChangeListener((v, on) -> {
            if (refreshing) {
                return;
            }
            config.parametricEnabled = on;
            activity.onConfigChanged();
        });

        b.curve.setConfig(config);
        b.curve.setListener(new com.rocoplayer.rocoeq.component.ParametricCurveView.Listener() {
            @Override
            public void onBandSelected(int index) {
                selected = index;
                bindSelected();
                updateStripSelection();
            }

            @Override
            public void onBandChanged(int index) {
                selected = index;
                config.parametric = true;
                bindSelected();
                updateStripText(index);
                scheduleApply();
            }
        });

        buildKnobs();
        buildTypeDropdown();

        b.reset.setOnClickListener(v -> new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.parametric_reset_title)
                .setMessage(R.string.parametric_reset_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.parametric_reset, (dialog, which) -> resetBands())
                .show());

        b.delete.setOnClickListener(v -> {
            if (!valid()) {
                return;
            }
            config.bands.remove(selected);
            selected = Math.min(selected, config.bands.size() - 1);
            config.parametric = true;
            rebuildStrip();
            bindSelected();
            b.curve.invalidate();
            activity.onConfigChanged();
        });

        b.addBand.setOnClickListener(v -> {
            EqConfig.ParamBand band = config.addBand();
            if (band == null) {
                Toast.makeText(requireContext(), "最多 " + EqConfig.MAX_PARAM_BANDS + " 段",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            selected = config.bands.size() - 1;
            config.parametric = true;
            rebuildStrip();
            bindSelected();
            b.curve.invalidate();
            activity.onConfigChanged();
        });

        b.preamp.setValue(alignPreamp(config.preampDb));
        b.preamp.addOnChangeListener((slider, value, fromUser) -> {
            config.preampDb = value;
            b.preampValue.setText(formatDb(value));
            if (fromUser) {
                scheduleApply();
            }
        });

        refresh();
    }

    // ─── 旋钮 ──────────────────────────────────────────────────

    private void buildKnobs() {
        addKnob(KNOB_FREQ, "频率");
        addKnob(KNOB_GAIN, "增益");
        addKnob(KNOB_Q, "Q");
    }

    private void addKnob(int index, String nameText) {
        LinearLayout column = new LinearLayout(requireContext());
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        KnobView knob = new KnobView(requireContext());
        knob.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (KNOB_BOX_DP * density())));

        if (index == KNOB_GAIN) {
            knob.setRange(EqConfig.PARAM_MIN_DB, EqConfig.PARAM_MAX_DB, 0.5f, 0f);
            knob.setDecimalPlaces(1);
            knob.setUnit("dB");
        } else if (index == KNOB_FREQ) {
            // 双击复位到 1 kHz，而不是 20 Hz —— 后者不是任何场景下的合理默认
            knob.setRange(LOG_MIN_FREQ, LOG_MAX_FREQ, 0.001f, (float) Math.log10(1000));
            knob.setValueFormatter(ParametricEqFragment::formatFreq);
            knob.setInputAdapter(new KnobView.InputAdapter() {
                @Override
                public String display(float v) {
                    return String.format(Locale.US, "%.0f", Math.pow(10, v));
                }

                @Override
                public float parse(String text) {
                    float hz = Float.parseFloat(text.trim());
                    return (float) Math.log10(Math.max(20f, Math.min(20000f, hz)));
                }
            });
        } else {
            knob.setRange(LOG_MIN_Q, LOG_MAX_Q, 0.001f, (float) Math.log10(0.707));
            knob.setValueFormatter(ParametricEqFragment::formatQ);
            knob.setInputAdapter(new KnobView.InputAdapter() {
                @Override
                public String display(float v) {
                    return String.format(Locale.US, "%.2f", Math.pow(10, v));
                }

                @Override
                public float parse(String text) {
                    float q = Float.parseFloat(text.trim());
                    return (float) Math.log10(Math.max(EqConfig.MIN_Q, Math.min(EqConfig.MAX_Q, q)));
                }
            });
        }
        knob.setOnValueChangeListener((v, value) -> onKnobChanged(index, value));

        TextView name = new TextView(requireContext());
        name.setText(nameText);
        name.setTextSize(12f);
        name.setTextColor(ColorScheme.muted(requireContext()));
        name.setGravity(Gravity.CENTER);

        column.addView(knob);
        column.addView(name);
        b.peqKnobs.addView(column);
        knobs[index] = knob;
    }

    private float density() {
        return getResources().getDisplayMetrics().density;
    }

    private void onKnobChanged(int index, float value) {
        if (!valid()) {
            return;
        }
        EqConfig.ParamBand band = activity.config().bands.get(selected);
        switch (index) {
            case KNOB_FREQ:
                band.freq = logToFreq(value);
                break;
            case KNOB_GAIN:
                band.gain = value;
                break;
            case KNOB_Q:
                band.q = logToQ(value);
                break;
            default:
                return;
        }
        activity.config().parametric = true;
        b.curve.invalidate();
        updateStripText(selected);
        scheduleApply();
    }

    /** 拖动旋钮每秒能推几十次，合并成 60ms 一次落盘 + 下发。 */
    private void scheduleApply() {
        applyHandler.removeCallbacks(applyRunnable);
        applyHandler.postDelayed(applyRunnable, 60L);
    }

    // ─── 类型下拉 ──────────────────────────────────────────────

    private void buildTypeDropdown() {
        MaterialAutoCompleteTextView type = b.type;
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                requireContext(), R.layout.item_dropdown, TYPE_LABELS);
        type.setAdapter(adapter);
        type.setOnItemClickListener((parent, view, position, id) -> applyType(TYPES[position]));
    }

    private void applyType(String type) {
        if (!valid()) {
            return;
        }
        EqConfig.ParamBand band = activity.config().bands.get(selected);
        if (type.equals(band.type)) {
            return;
        }
        band.type = type;
        // 每种类型的合理 Q 差着量级：陷波要 30，架式 0.707
        band.q = defaultQ(type);
        knobs[KNOB_Q].setValue(qToLog(band.q));
        activity.config().parametric = true;
        b.curve.invalidate();
        bindSelected();
        activity.onConfigChanged();
    }

    // ─── 绑定 / 刷新 ───────────────────────────────────────────

    @Override
    public void refresh() {
        if (activity == null || b == null) {
            return;
        }
        EqConfig config = activity.config();
        refreshing = true;
        try {
            b.sectionSwitch.setChecked(config.parametricEnabled);
            float alpha = config.parametricEnabled ? 1f : 0.4f;
            b.curve.setAlpha(alpha);
            b.bandStrip.setAlpha(alpha);
            b.controls.setAlpha(alpha);
            b.curve.setConfig(config);
            b.curve.setSelected(selected);
            if (stripCount != config.bands.size()) {
                rebuildStrip();
            } else {
                updateStripSelection();
            }
            b.preamp.setValue(alignPreamp(config.preampDb));
            b.preampValue.setText(formatDb(config.preampDb));
            bindSelected();
        } finally {
            refreshing = false;
        }
    }

    private boolean valid() {
        return activity != null && activity.config() != null
                && selected >= 0 && selected < activity.config().bands.size();
    }

    /** 一键回到一段 1 kHz / 0 dB，前级也归零。 */
    private void resetBands() {
        EqConfig config = activity.config();
        config.bands.clear();
        config.bands.add(new EqConfig.ParamBand());
        config.preampDb = 0f;
        config.parametric = true;
        selected = 0;
        rebuildStrip();
        bindSelected();
        b.curve.invalidate();
        activity.onConfigChanged();
    }

    private void bindSelected() {
        EqConfig config = activity.config();
        boolean ok = valid();
        b.controls.setVisibility(ok ? View.VISIBLE : View.GONE);
        b.empty.setVisibility(ok ? View.GONE : View.VISIBLE);
        if (!ok) {
            return;
        }
        EqConfig.ParamBand band = config.bands.get(selected);
        knobs[KNOB_FREQ].setValue(freqToLog(band.freq));
        knobs[KNOB_GAIN].setValue(band.gain);
        knobs[KNOB_Q].setValue(qToLog(band.q));
        // 低通 / 高通 / 陷波没有增益概念，旋钮禁用而不是让用户拖一个不生效的值
        boolean gainEnabled = band.hasGain();
        knobs[KNOB_GAIN].setEnabled(gainEnabled);
        knobs[KNOB_GAIN].setAlpha(gainEnabled ? 1f : 0.35f);
        b.type.setText(band.typeLabel(), false);
        b.curve.setSelected(selected);
    }

    // ─── 频段索引条 ────────────────────────────────────────────

    private void rebuildStrip() {
        EqConfig config = activity.config();
        stripCount = config.bands.size();
        b.bandStrip.removeAllViews();
        for (int i = 0; i < config.bands.size(); i++) {
            final int index = i;
            Chip chip = new Chip(requireContext());
            chip.setText(stripLabel(i));
            chip.setCheckable(true);
            chip.setChecked(i == selected);
            chip.setOnClickListener(v -> {
                selected = index;
                bindSelected();
                updateStripSelection();
                activity.config().parametric = true;
            });
            b.bandStrip.addView(chip);
        }
        updateStripSelection();
    }

    private void updateStripSelection() {
        for (int i = 0; i < b.bandStrip.getChildCount(); i++) {
            ((Chip) b.bandStrip.getChildAt(i)).setChecked(i == selected);
        }
    }

    private void updateStripText(int index) {
        if (index < 0 || index >= b.bandStrip.getChildCount()) {
            return;
        }
        ((Chip) b.bandStrip.getChildAt(index)).setText(stripLabel(index));
    }

    private String stripLabel(int index) {
        EqConfig.ParamBand band = activity.config().bands.get(index);
        return (index + 1) + " · " + formatFreqShort(band.freq);
    }

    // ─── 映射与格式化 ──────────────────────────────────────────

    private static float logToFreq(float v) {
        return (float) Math.pow(10, v);
    }

    private static float freqToLog(float f) {
        return (float) Math.log10(Math.max(20f, Math.min(20000f, f)));
    }

    private static float logToQ(float v) {
        return (float) Math.pow(10, v);
    }

    private static float qToLog(float q) {
        return (float) Math.log10(Math.max(EqConfig.MIN_Q, Math.min(EqConfig.MAX_Q, q)));
    }

    private static float defaultQ(String type) {
        if (EqConfig.ParamBand.NOTCH.equals(type)) {
            return EqConfig.MAX_Q;
        }
        return 0.707f;
    }

    private static String formatFreq(float logValue) {
        return formatFreqShort(logToFreq(logValue));
    }

    private static String formatFreqShort(float f) {
        if (f >= 10000f) {
            return String.format(Locale.US, "%.0fk", f / 1000f);
        }
        if (f >= 1000f) {
            return String.format(Locale.US, "%.2fk", f / 1000f);
        }
        return String.format(Locale.US, "%.0f", f);
    }

    private static String formatQ(float logValue) {
        float q = logToQ(logValue);
        return q >= 10f ? String.format(Locale.US, "%.0f", q) : String.format(Locale.US, "%.2f", q);
    }

    private static String formatDb(float db) {
        return String.format(Locale.US, "%+.1f dB", db);
    }

    private static float alignPreamp(float db) {
        return Math.round(db * 2f) / 2f;
    }
}
