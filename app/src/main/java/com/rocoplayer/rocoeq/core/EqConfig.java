package com.rocoplayer.rocoeq.core;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.gson.Gson;

import java.util.ArrayList;

/**
 * 全部可调参数 + 曲线计算 + 存档。
 *
 * <p>曲线计算放在这里而不是引擎里：参数均衡的频响是纯数学，不依赖任何 Android
 * 音频对象，同一个函数既给 UI 画线，也给引擎算每个硬件频段的增益。
 */
public class EqConfig {

    // 图形均衡的 10 个控制点。引擎底层是 29 个 1/3 倍频程频段，这里只是用户能拖的点。
    public static final float[] GRAPHIC_FREQS = {
            31.25f, 62.5f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f
    };

    // 引擎频段的几何中心。DynamicsProcessing 的 cutoff 是每个频段的"上边缘"，
    // 所以真正写下去的 cutoff 由 CUTOFFS 给出（见下）。
    public static final float[] ENGINE_FREQS = {
            31.25f, 40f, 50f, 63f, 80f, 100f, 125f, 160f, 200f, 250f,
            315f, 400f, 500f, 630f, 800f, 1000f, 1250f, 1600f, 2000f, 2500f,
            3150f, 4000f, 5000f, 6300f, 8000f, 10000f, 12500f, 16000f, 20000f
    };

    public static final float[] ENGINE_CUTOFFS = buildCutoffs();

    public static final int MAX_PARAM_BANDS = 64;
    /** 图形均衡的纵轴范围。参数段另有 ±30。 */
    public static final float MIN_DB = -15f;
    public static final float MAX_DB = 15f;
    /** 参数段的增益范围，与 RocoDSP 一致。 */
    public static final float PARAM_MIN_DB = -30f;
    public static final float PARAM_MAX_DB = 30f;
    public static final float MIN_Q = 0.1f;
    public static final float MAX_Q = 30f;
    /** 图形 EQ 用 10 个 PEAK 滤波器实现；false = 旧的 10 点对数插值。 */
    public static final boolean GRAPHIC_AS_PEAKS = true;
    /** 10 段图形 EQ 的峰值滤波器 Q，1.41 ≈ 一个倍频程带宽。 */
    public static final float GRAPHIC_PEAK_Q = 1.41f;

    /** 5 段高低音：低音 / 中低 / 中音 / 中高 / 高音，与 RocoDSP 的 FiveBand 一致。 */
    public static final float[] FIVE_BAND_FREQS = {70f, 350f, 1250f, 3000f, 10000f};
    /**
     * 五段默认 Q：1.3 + i * 0.2（1.3 / 1.5 / 1.7 / 1.9 / 2.1）。
     * 取自 RocoPlayerV3 FiveBandEffect.setSampleRate() 的写法；那边 setBandGain()
     * 又用固定 1.3，两处不一致导致 Q 取决于调用顺序，这里按每段独立的数组固定下来。
     */
    public static final float FIVE_BAND_DEFAULT_Q = 1.3f;
    public static final float FIVE_BAND_Q_STEP = 0.2f;
    public static final float PREAMP_MIN_DB = -15f;
    public static final float PREAMP_MAX_DB = 15f;

    private static final float SAMPLE_RATE = 48000f;
    private static final String PREFS = "rocoeq";
    private static final String KEY = "config_v1";
    private static final Gson GSON = new Gson();

    public boolean enabled = false;
    /** 只记录最后编辑的是哪一页（启动时回到那页）；两套曲线始终同时生效。 */
    public boolean parametric = false;
    public float[] graphicGains = new float[GRAPHIC_FREQS.length];
    public float[] fiveBandGains = new float[FIVE_BAND_FREQS.length];
    public float[] fiveBandQs = defaultFiveBandQs();

    // 三套 EQ 各自独立开关。旧存档没有这三个字段，用 mixMigrated 迁移一次。
    public boolean graphicEnabled = true;
    public boolean parametricEnabled = true;
    public boolean fiveBandEnabled = true;
    public boolean mixMigrated = false;
    /** 旧存档的 Q 全是 1.3，升级到「1.3 + i*0.2」时迁移一次。 */
    public boolean fiveBandQsMigrated = false;
    public float preampDb = 0f;
    public ArrayList<ParamBand> bands = new ArrayList<>();
    public Effects effects = new Effects();

    public static class ParamBand {
        public static final String PEAK = "PEAK";
        public static final String LOW_SHELF = "LOW_SHELF";
        public static final String HIGH_SHELF = "HIGH_SHELF";
        public static final String LOW_PASS = "LOW_PASS";
        public static final String HIGH_PASS = "HIGH_PASS";
        public static final String NOTCH = "NOTCH";

        public String type = PEAK;
        public float freq = 1000f;
        public float gain = 0f;
        public float q = 0.707f;
        public boolean enabled = true;

        public ParamBand() {
        }

        public ParamBand(String type, float freq, float gain, float q) {
            this.type = type;
            this.freq = freq;
            this.gain = gain;
            this.q = q;
        }

        public String typeLabel() {
            switch (type) {
                case LOW_SHELF: return "低架";
                case HIGH_SHELF: return "高架";
                case LOW_PASS: return "低通";
                case HIGH_PASS: return "高通";
                case NOTCH: return "陷波";
                default: return "峰值";
            }
        }

        public boolean hasGain() {
            return !LOW_PASS.equals(type) && !HIGH_PASS.equals(type) && !NOTCH.equals(type);
        }
    }

    public static class Effects {
        // 开关和数值分开：滑块拉到 0 不等于用户关了它，开关由用户自己按
        public boolean bassBoostOn = false;
        public int bassBoost = 0;        // 0..100
        public boolean virtualizerOn = false;
        public int virtualizer = 0;      // 0..100
        public boolean loudnessOn = false;
        public int loudnessGainDb = 0;   // 0..12
        public boolean limiter = true;

        /**
         * 旧存档（只有数值、没有开关字段）迁移一次后置 true。
         * 不记这一位的话，每次 fix() 都会把用户刚关掉的开关按回去。
         */
        public boolean migrated = false;
    }

    // ─── 曲线 ──────────────────────────────────────────────────

    /** 给 UI 用的连续曲线，返回 dB（不含前级）。freqs 必须递增。 */
    public float[] curve(float[] freqs) {
        float[] out = new float[freqs.length];
        for (int i = 0; i < freqs.length; i++) {
            out[i] = dbAt(freqs[i]);
        }
        return out;
    }

    /** 每个底层频段中心应写下去的增益。 */
    public float[] engineGains() {
        float[] out = new float[ENGINE_FREQS.length];
        for (int i = 0; i < out.length; i++) {
            float db = dbAt(ENGINE_FREQS[i]);
            out[i] = clamp(db, PARAM_MIN_DB, PARAM_MAX_DB);
        }
        return out;
    }

    /**
     * 某个频率处的合成响应：图形曲线 + 参数段叠加。
     * 两套是串联的，不是二选一 —— 调其中一套不会让另一套失效。
     */
    public float dbAt(float freq) {
        float sum = 0f;
        if (graphicEnabled) {
            sum += graphicDbAt(freq);
        }
        if (parametricEnabled) {
            sum += parametricDbAt(freq);
        }
        if (fiveBandEnabled) {
            sum += fiveBandDbAt(freq);
        }
        return sum;
    }

    /** 5 段高低音的响应：5 个独立 PEAK 叠加，每段用自己的 Q。 */
    public float fiveBandDbAt(float freq) {
        float sum = 0f;
        for (int i = 0; i < FIVE_BAND_FREQS.length; i++) {
            float gain = fiveBandGains[i];
            if (gain != 0f) {
                sum += dbAtCoeffs(coeffs(ParamBand.PEAK, FIVE_BAND_FREQS[i], gain, fiveBandQs[i]), freq);
            }
        }
        return sum;
    }

    public void resetFiveBand() {
        for (int i = 0; i < fiveBandGains.length; i++) {
            fiveBandGains[i] = 0f;
            fiveBandQs[i] = FIVE_BAND_DEFAULT_Q;
        }
    }

    private static float[] defaultFiveBandQs() {
        float[] qs = new float[FIVE_BAND_FREQS.length];
        for (int i = 0; i < qs.length; i++) {
            qs[i] = FIVE_BAND_DEFAULT_Q + i * FIVE_BAND_Q_STEP;
        }
        return qs;
    }

    /**
     * 图形 EQ 的响应。
     *
     * <p>默认用 10 个 PEAK 滤波器（Q=1.41，约一个倍频程带宽）叠加，和参数页的段
     * 共用同一套 RBJ biquad；每段是真正的峰值，而不是 10 个点插值后硬塞进系统频段。
     * 把 {@link #GRAPHIC_AS_PEAKS} 改成 false 就回到旧的对数插值实现。
     */
    public float graphicDbAt(float freq) {
        if (!GRAPHIC_AS_PEAKS) {
            return interpLog(GRAPHIC_FREQS, graphicGains, freq);
        }
        float sum = 0f;
        for (int i = 0; i < GRAPHIC_FREQS.length; i++) {
            float gain = graphicGains[i];
            if (gain != 0f) {
                sum += dbAtCoeffs(coeffs(ParamBand.PEAK, GRAPHIC_FREQS[i], gain, GRAPHIC_PEAK_Q), freq);
            }
        }
        return sum;
    }

    /** 只算参数段的响应。 */
    public float parametricDbAt(float freq) {
        float sum = 0f;
        for (ParamBand b : bands) {
            if (b.enabled) {
                sum += paramDbAt(b, freq);
            }
        }
        return sum;
    }

    private static float interpLog(float[] xs, float[] ys, float x) {
        if (xs.length == 0) {
            return 0f;
        }
        if (x <= xs[0]) {
            return ys[0];
        }
        if (x >= xs[xs.length - 1]) {
            return ys[ys.length - 1];
        }
        for (int i = 1; i < xs.length; i++) {
            if (x <= xs[i]) {
                float t = (float) (Math.log(x / xs[i - 1]) / Math.log(xs[i] / xs[i - 1]));
                return ys[i - 1] + (ys[i] - ys[i - 1]) * t;
            }
        }
        return ys[ys.length - 1];
    }

    /** RBJ cookbook 二阶滤波器在 freq 处的幅度响应（dB）。 */
    private static float paramDbAt(ParamBand band, float freq) {
        return dbAtCoeffs(coeffs(band), freq);
    }

    private static float dbAtCoeffs(double[] c, float freq) {
        double w = 2.0 * Math.PI * freq / SAMPLE_RATE;
        double cw = Math.cos(w), sw = Math.sin(w), c2w = Math.cos(2 * w), s2w = Math.sin(2 * w);
        double numRe = c[0] + c[1] * cw + c[2] * c2w;
        double numIm = c[1] * sw + c[2] * s2w;
        double denRe = c[3] + c[4] * cw + c[5] * c2w;
        double denIm = c[4] * sw + c[5] * s2w;
        double mag = Math.sqrt((numRe * numRe + numIm * numIm) / Math.max(1e-12, denRe * denRe + denIm * denIm));
        return (float) (20.0 * Math.log10(Math.max(1e-6, mag)));
    }

    /** 返回归一化后的 {b0,b1,b2,a0,a1,a2}。 */
    private static double[] coeffs(ParamBand b) {
        return coeffs(b.type, b.freq, b.gain, b.q);
    }

    private static double[] coeffs(String type, float freq, float gain, float q) {
        double f0 = clamp(freq, 10f, SAMPLE_RATE * 0.49f);
        double qq = Math.max(0.05, q);
        double A = Math.pow(10.0, gain / 40.0);
        double w0 = 2.0 * Math.PI * f0 / SAMPLE_RATE;
        double cw = Math.cos(w0), sw = Math.sin(w0);
        double alpha = sw / (2.0 * qq);
        double b0, b1, b2, a0, a1, a2;

        switch (type) {
            case ParamBand.LOW_SHELF: {
                double sa = sw / 2.0 * Math.sqrt((A + 1 / A) * (1 / 1.0 - 1) + 2);
                b0 = A * ((A + 1) - (A - 1) * cw + 2 * Math.sqrt(A) * sa);
                b1 = 2 * A * ((A - 1) - (A + 1) * cw);
                b2 = A * ((A + 1) - (A - 1) * cw - 2 * Math.sqrt(A) * sa);
                a0 = (A + 1) + (A - 1) * cw + 2 * Math.sqrt(A) * sa;
                a1 = -2 * ((A - 1) + (A + 1) * cw);
                a2 = (A + 1) + (A - 1) * cw - 2 * Math.sqrt(A) * sa;
                break;
            }
            case ParamBand.HIGH_SHELF: {
                double sa = sw / 2.0 * Math.sqrt((A + 1 / A) * (1 / 1.0 - 1) + 2);
                b0 = A * ((A + 1) + (A - 1) * cw + 2 * Math.sqrt(A) * sa);
                b1 = -2 * A * ((A - 1) + (A + 1) * cw);
                b2 = A * ((A + 1) + (A - 1) * cw - 2 * Math.sqrt(A) * sa);
                a0 = (A + 1) - (A - 1) * cw + 2 * Math.sqrt(A) * sa;
                a1 = 2 * ((A - 1) - (A + 1) * cw);
                a2 = (A + 1) - (A - 1) * cw - 2 * Math.sqrt(A) * sa;
                break;
            }
            case ParamBand.LOW_PASS: {
                b0 = (1 - cw) / 2;
                b1 = 1 - cw;
                b2 = (1 - cw) / 2;
                a0 = 1 + alpha;
                a1 = -2 * cw;
                a2 = 1 - alpha;
                break;
            }
            case ParamBand.HIGH_PASS: {
                b0 = (1 + cw) / 2;
                b1 = -(1 + cw);
                b2 = (1 + cw) / 2;
                a0 = 1 + alpha;
                a1 = -2 * cw;
                a2 = 1 - alpha;
                break;
            }
            case ParamBand.NOTCH: {
                b0 = 1;
                b1 = -2 * cw;
                b2 = 1;
                a0 = 1 + alpha;
                a1 = -2 * cw;
                a2 = 1 - alpha;
                break;
            }
            default: { // PEAK
                b0 = 1 + alpha * A;
                b1 = -2 * cw;
                b2 = 1 - alpha * A;
                a0 = 1 + alpha / A;
                a1 = -2 * cw;
                a2 = 1 - alpha / A;
                break;
            }
        }
        return new double[]{b0 / a0, b1 / a0, b2 / a0, 1.0, a1 / a0, a2 / a0};
    }

    private static float[] buildCutoffs() {
        float[] out = new float[ENGINE_FREQS.length];
        for (int i = 0; i < out.length - 1; i++) {
            out[i] = (float) Math.sqrt(ENGINE_FREQS[i] * ENGINE_FREQS[i + 1]);
        }
        out[out.length - 1] = 20000f;
        return out;
    }

    // ─── 编辑 ──────────────────────────────────────────────────

    public void resetGraphic() {
        for (int i = 0; i < graphicGains.length; i++) {
            graphicGains[i] = 0f;
        }
        preampDb = 0f;
    }

    public ParamBand addBand() {
        if (bands.size() >= MAX_PARAM_BANDS) {
            return null;
        }
        ParamBand b = new ParamBand();
        b.freq = freeFreq();
        bands.add(b);
        return b;
    }

    private float freeFreq() {
        // 候选数跟着已有段数走：8 段时落在常见倍频程，64 段时也能铺开
        int count = Math.max(8, Math.min(128, bands.size() + 1));
        double lo = Math.log10(20.0), hi = Math.log10(20000.0);
        for (int i = 0; i < count; i++) {
            float f = (float) Math.pow(10, lo + (hi - lo) * i / (count - 1));
            boolean used = false;
            for (ParamBand b : bands) {
                if (Math.abs(Math.log(b.freq / f)) < 0.04) {
                    used = true;
                    break;
                }
            }
            if (!used) {
                return f;
            }
        }
        return 1000f;
    }

    /** 恢复全部默认：两套 EQ、前级、所有系统效果器。总开关保持不动。 */
    public void resetAll() {
        parametric = false;
        graphicEnabled = true;
        parametricEnabled = true;
        fiveBandEnabled = true;
        resetGraphic();
        resetFiveBand();
        bands.clear();
        bands.add(new ParamBand());
        effects.bassBoostOn = false;
        effects.bassBoost = 0;
        effects.virtualizerOn = false;
        effects.virtualizer = 0;
        effects.loudnessOn = false;
        effects.loudnessGainDb = 0;
        effects.limiter = true;
    }

    public void applyPreset(int index) {
        parametric = false;
        resetGraphic();
        float[][] presets = {
                {0, 0, 0, 0, 0, 0, 0, 0, 0, 0},
                {6, 5, 4, 2, 0, 0, -1, -1, -1, -1},
                {-2, -2, -1, 0, 2, 3, 3, 2, 1, 0},
                {-2, -1, 0, 0, 1, 2, 4, 5, 5, 4},
                {8, 7, 5, 2, 0, -1, 0, 2, 4, 3}
        };
        if (index >= 0 && index < presets.length) {
            graphicGains = presets[index].clone();
        }
        preampDb = index == 4 ? -3f : 0f;
    }

    // ─── 存档 ──────────────────────────────────────────────────

    public void save(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, GSON.toJson(this)).apply();
    }

    public static EqConfig load(Context context) {
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String json = sp.getString(KEY, null);
        if (json != null) {
            try {
                EqConfig cfg = GSON.fromJson(json, EqConfig.class);
                if (cfg != null) {
                    return cfg.fix();
                }
            } catch (Exception ignored) {
                // 存档坏了就按默认值走，不阻断启动
            }
        }
        EqConfig cfg = new EqConfig();
        cfg.fix();
        return cfg;
    }

    /** 把越界值拉回合法范围，并补齐 JSON 里缺失的字段。 */
    public EqConfig fix() {
        if (graphicGains == null || graphicGains.length != GRAPHIC_FREQS.length) {
            graphicGains = new float[GRAPHIC_FREQS.length];
        }
        for (int i = 0; i < graphicGains.length; i++) {
            graphicGains[i] = clamp(graphicGains[i], MIN_DB, MAX_DB);
        }
        if (fiveBandGains == null || fiveBandGains.length != FIVE_BAND_FREQS.length) {
            fiveBandGains = new float[FIVE_BAND_FREQS.length];
        }
        for (int i = 0; i < fiveBandGains.length; i++) {
            fiveBandGains[i] = clamp(fiveBandGains[i], PARAM_MIN_DB, PARAM_MAX_DB);
        }
        if (fiveBandQs == null || fiveBandQs.length != FIVE_BAND_FREQS.length) {
            fiveBandQs = defaultFiveBandQs();
        }
        if (!fiveBandQsMigrated) {
            // 上一版五段 Q 全是 1.3，升级时换成逐段递增的默认值
            fiveBandQs = defaultFiveBandQs();
            fiveBandQsMigrated = true;
        }
        for (int i = 0; i < fiveBandQs.length; i++) {
            fiveBandQs[i] = clamp(fiveBandQs[i], MIN_Q, MAX_Q);
        }
        preampDb = clamp(preampDb, PREAMP_MIN_DB, PREAMP_MAX_DB);
        if (bands == null) {
            bands = new ArrayList<>();
        }
        while (bands.size() > MAX_PARAM_BANDS) {
            bands.remove(bands.size() - 1);
        }
        for (ParamBand b : bands) {
            b.freq = clamp(b.freq, 20f, 20000f);
            b.gain = clamp(b.gain, PARAM_MIN_DB, PARAM_MAX_DB);
            b.q = clamp(b.q, MIN_Q, MAX_Q);
            if (b.type == null) {
                b.type = ParamBand.PEAK;
            }
        }
        if (effects == null) {
            effects = new Effects();
        }
        effects.bassBoost = (int) clamp(effects.bassBoost, 0, 100);
        effects.virtualizer = (int) clamp(effects.virtualizer, 0, 100);
        effects.loudnessGainDb = (int) clamp(effects.loudnessGainDb, 0, 12);
        // 旧存档没有三套 EQ 的开关字段（Gson 会留零值），迁移一次
        if (!mixMigrated) {
            graphicEnabled = true;
            parametricEnabled = true;
            fiveBandEnabled = true;
            mixMigrated = true;
        }
        // 旧存档只有数值没有开关，数值非 0 视为用户开过；只迁移一次
        if (!effects.migrated) {
            if (effects.bassBoost > 0) {
                effects.bassBoostOn = true;
            }
            if (effects.virtualizer > 0) {
                effects.virtualizerOn = true;
            }
            if (effects.loudnessGainDb > 0) {
                effects.loudnessOn = true;
            }
            effects.migrated = true;
        }
        return this;
    }

    public static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
