package com.rocoplayer.rocoeq.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import com.rocoplayer.rocoeq.MainActivity;
import com.rocoplayer.rocoeq.R;
import com.rocoplayer.rocoeq.core.EqConfig;
import com.rocoplayer.rocoeq.core.EqEngine;
import com.rocoplayer.rocoeq.databinding.FragmentEffectsBinding;

/**
 * 安卓自带的插入式效果器。混响（PresetReverb/EnvironmentalReverb）是 aux 效果，
 * 必须由 AudioTrack 发 send，挂不到 Session 0，所以这里没有它。
 *
 * <p>开关和滑块是两件事：滑块拉到 0 只表示强度为 0，不会替用户把开关按掉。
 */
public class EffectsFragment extends Fragment implements MainActivity.ConfigAware {

    private FragmentEffectsBinding b;
    private MainActivity activity;
    /** refresh 里 setChecked 会再次触发 OnCheckedChangeListener，不挡住会递归下发。 */
    private boolean refreshing;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        b = FragmentEffectsBinding.inflate(inflater, container, false);
        return b.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        activity = (MainActivity) requireActivity();
        bindBass();
        bindVirtualizer();
        bindLoudness();
        bindLimiter();
        refresh();
    }

    // ─── 低音 ──────────────────────────────────────────────────

    private void bindBass() {
        View root = b.cardBass.getRoot();
        head(root, R.drawable.ic_dsp_bass_treble, R.string.effect_bass, R.string.effect_bass_desc);
        Slider slider = root.findViewById(R.id.effect_slider);
        MaterialSwitch toggle = root.findViewById(R.id.effect_switch);
        EqConfig.Effects effects = activity.config().effects;

        slider.setValueTo(100);
        slider.setValue(effects.bassBoost);
        slider.setEnabled(effects.bassBoostOn);
        toggle.setChecked(effects.bassBoostOn);

        slider.addOnChangeListener((s, value, fromUser) -> {
            if (!fromUser) {
                return;
            }
            activity.config().effects.bassBoost = (int) value;
            activity.onConfigChanged();
        });
        toggle.setOnCheckedChangeListener((v, on) -> {
            if (refreshing) {
                return;
            }
            activity.config().effects.bassBoostOn = on;
            slider.setEnabled(on);
            if (on && activity.config().effects.bassBoost == 0) {
                activity.config().effects.bassBoost = 50;
                slider.setValue(50);
            }
            activity.onConfigChanged();
        });
    }

    // ─── 环绕 ──────────────────────────────────────────────────

    private void bindVirtualizer() {
        View root = b.cardVirtual.getRoot();
        head(root, R.drawable.ic_dsp_bolt, R.string.effect_virtual, R.string.effect_virtual_desc);
        Slider slider = root.findViewById(R.id.effect_slider);
        MaterialSwitch toggle = root.findViewById(R.id.effect_switch);
        EqConfig.Effects effects = activity.config().effects;

        slider.setValueTo(100);
        slider.setValue(effects.virtualizer);
        slider.setEnabled(effects.virtualizerOn);
        toggle.setChecked(effects.virtualizerOn);

        slider.addOnChangeListener((s, value, fromUser) -> {
            if (!fromUser) {
                return;
            }
            activity.config().effects.virtualizer = (int) value;
            activity.onConfigChanged();
        });
        toggle.setOnCheckedChangeListener((v, on) -> {
            if (refreshing) {
                return;
            }
            activity.config().effects.virtualizerOn = on;
            slider.setEnabled(on);
            if (on && activity.config().effects.virtualizer == 0) {
                activity.config().effects.virtualizer = 50;
                slider.setValue(50);
            }
            activity.onConfigChanged();
        });
    }

    // ─── 响度 ──────────────────────────────────────────────────

    private void bindLoudness() {
        View root = b.cardLoudness.getRoot();
        head(root, R.drawable.ic_dsp_five_band, R.string.effect_loudness, R.string.effect_loudness_desc);
        Slider slider = root.findViewById(R.id.effect_slider);
        MaterialSwitch toggle = root.findViewById(R.id.effect_switch);
        EqConfig.Effects effects = activity.config().effects;

        slider.setValueTo(12);
        slider.setStepSize(1);
        slider.setValue(effects.loudnessGainDb);
        slider.setEnabled(effects.loudnessOn);
        toggle.setChecked(effects.loudnessOn);

        slider.addOnChangeListener((s, value, fromUser) -> {
            if (!fromUser) {
                return;
            }
            activity.config().effects.loudnessGainDb = (int) value;
            activity.onConfigChanged();
        });
        toggle.setOnCheckedChangeListener((v, on) -> {
            if (refreshing) {
                return;
            }
            activity.config().effects.loudnessOn = on;
            slider.setEnabled(on);
            if (on && activity.config().effects.loudnessGainDb == 0) {
                activity.config().effects.loudnessGainDb = 6;
                slider.setValue(6);
            }
            activity.onConfigChanged();
        });
    }

    // ─── 限幅 ──────────────────────────────────────────────────

    private void bindLimiter() {
        View root = b.cardLimiter.getRoot();
        head(root, R.drawable.ic_dsp_compressor, R.string.effect_limiter, R.string.effect_limiter_desc);
        root.findViewById(R.id.effect_slider).setVisibility(View.GONE);
        MaterialSwitch toggle = root.findViewById(R.id.effect_switch);
        toggle.setChecked(activity.config().effects.limiter);
        toggle.setOnCheckedChangeListener((v, on) -> {
            if (refreshing) {
                return;
            }
            // 现在是运行时 Limiter.enabled，不再触发整个 effect 重建
            activity.config().effects.limiter = on;
            activity.onConfigChanged();
        });
    }

    private void head(View root, int icon, int name, int desc) {
        ((ImageView) root.findViewById(R.id.effect_icon)).setImageResource(icon);
        ((TextView) root.findViewById(R.id.effect_name)).setText(name);
        ((TextView) root.findViewById(R.id.effect_summary)).setText(desc);
    }

    @Override
    public void refresh() {
        if (activity == null || b == null) {
            return;
        }
        refreshing = true;
        try {
            EqConfig config = activity.config();
            EqEngine engine = activity.service() != null ? activity.service().engine() : null;

            updateCard(b.cardBass.getRoot(), config.effects.bassBoost,
                    engine == null || engine.bassAvailable(), config.effects.bassBoostOn);
            updateCard(b.cardVirtual.getRoot(), config.effects.virtualizer,
                    engine == null || engine.virtualizerAvailable(), config.effects.virtualizerOn);
            updateCard(b.cardLoudness.getRoot(), config.effects.loudnessGainDb,
                    engine == null || engine.loudnessAvailable(), config.effects.loudnessOn);

            View limiter = b.cardLimiter.getRoot();
            MaterialSwitch limiterSwitch = limiter.findViewById(R.id.effect_switch);
            limiterSwitch.setEnabled(true);
            limiterSwitch.setChecked(config.effects.limiter);
        } finally {
            refreshing = false;
        }
    }

    private void updateCard(View root, int value, boolean available, boolean on) {
        Slider slider = root.findViewById(R.id.effect_slider);
        MaterialSwitch toggle = root.findViewById(R.id.effect_switch);
        TextView summary = root.findViewById(R.id.effect_summary);
        toggle.setEnabled(available);
        // 不支持的输出上，存档里残留的「开」不应该显示成一个开着的开关
        toggle.setChecked(available && on);
        slider.setEnabled(available && on);
        if (!available) {
            summary.setText("当前设备不支持");
        }
        slider.setValue(Math.max(slider.getValueFrom(), Math.min(slider.getValueTo(), value)));
    }
}
