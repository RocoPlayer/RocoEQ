package com.rocoplayer.rocoeq.core;

import android.media.audiofx.AudioEffect;
import android.media.audiofx.BassBoost;
import android.media.audiofx.DynamicsProcessing;
import android.media.audiofx.LoudnessEnhancer;
import android.media.audiofx.Virtualizer;
import android.util.Log;

/**
 * 挂在 Session 0（全局输出混音）上的一组系统效果器。
 *
 * <p>核心只有一个 DynamicsProcessing（曲线 + 限幅），BassBoost / Virtualizer /
 * LoudnessEnhancer 按需创建：它们不是每个输出都支持（USB-C 耳机上就可能创建失败），
 * 一次性全建会把 effect 链占满，核心 EQ 反而起不来。
 *
 * <p>限幅是 DynamicsProcessing 的运行时参数，切换它不再重建整个 effect ——
 * 重建失败会连带把 EQ 一起弄没，这是之前「设置过 EQ 后限幅打不开」的根因。
 */
public class EqEngine {

    public static final int SESSION_GLOBAL = 0;

    private static final int PRIORITY = 1000;
    private static final float LIMITER_THRESHOLD_DB = -1.5f;
    private static final float LIMITER_ATTACK_MS = 1.5f;
    private static final float LIMITER_RELEASE_MS = 35f;
    private static final float LIMITER_RATIO = 15f;

    private DynamicsProcessing dpe;
    private BassBoost bass;
    private Virtualizer virtualizer;
    private LoudnessEnhancer loudness;

    private int sessionId = -1;
    private int bandCount;
    private float[] cutoffs;
    private float[] centers;
    private boolean enabled;
    private String lastError = "";

    // true = 可用或尚未尝试；false = 已经确认这个输出不支持
    private boolean bassAvailable = true;
    private boolean virtualizerAvailable = true;
    private boolean loudnessAvailable = true;
    private boolean limiterActive = true;

    // ─── 连接 / 重建 ───────────────────────────────────────────

    public boolean attach(int sessionId, EqConfig cfg) {
        release();
        this.sessionId = sessionId;

        bandCount = createDpe(sessionId);
        Log.i("RocoEQ", "attach session " + sessionId + " bands=" + bandCount);
        if (bandCount <= 0) {
            lastError = "DynamicsProcessing 不可用";
            return false;
        }

        // 辅助效果器先不建，等用户真的打开再建
        bassAvailable = true;
        virtualizerAvailable = true;
        loudnessAvailable = true;
        limiterActive = cfg.effects.limiter;

        apply(cfg);
        return true;
    }

    public void release() {
        disableAll();
        if (dpe != null) {
            try { dpe.setControlStatusListener(null); } catch (Throwable ignored) { }
            try { dpe.release(); } catch (Throwable ignored) { }
            dpe = null;
        }
        if (bass != null) {
            try { bass.release(); } catch (Throwable ignored) { }
            bass = null;
        }
        if (virtualizer != null) {
            try { virtualizer.release(); } catch (Throwable ignored) { }
            virtualizer = null;
        }
        if (loudness != null) {
            try { loudness.release(); } catch (Throwable ignored) { }
            loudness = null;
        }
        bandCount = 0;
        sessionId = -1;
        enabled = false;
    }

    /** 频段数从多到少试，任何一种能建起来就用它。97 段约 1/6 倍频程，Q=30 的窄峰也能抓住。 */
    private int createDpe(int sessionId) {
        int[] candidates = {97, 61, 31, 15, 10, 5};
        for (int bands : candidates) {
            try {
                dpe = buildDpe(sessionId, bands);
                cutoffs = cutoffsFor(bands);
                centers = centersFor(cutoffs);
                return bands;
            } catch (Throwable t) {
                lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            }
        }
        return -1;
    }

    private DynamicsProcessing buildDpe(int sessionId, int bands) {
        // limiter 的 inUse 固定 true；开不开是运行时 Limiter.enabled，不用重建
        DynamicsProcessing.Config.Builder builder = new DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2,
                true, bands,
                false, 0,
                false, 0,
                true);

        float[] cs = cutoffsFor(bands);
        DynamicsProcessing.Eq eq = new DynamicsProcessing.Eq(true, true, bands);
        for (int i = 0; i < bands; i++) {
            eq.setBand(i, new DynamicsProcessing.EqBand(true, cs[i], 0f));
        }
        builder.setPreEqAllChannelsTo(eq);

        DynamicsProcessing.Limiter lim = buildLimiter(true);
        builder.setLimiterByChannelIndex(0, lim);
        builder.setLimiterByChannelIndex(1, lim);

        DynamicsProcessing dp = new DynamicsProcessing(PRIORITY, sessionId, builder.build());
        dp.setControlStatusListener((effect, granted) -> {
            if (!granted) {
                lastError = "控制权被其他应用接管";
            }
        });
        return dp;
    }

    private DynamicsProcessing.Limiter buildLimiter(boolean on) {
        return new DynamicsProcessing.Limiter(
                true, on, 0,
                LIMITER_ATTACK_MS, LIMITER_RELEASE_MS, LIMITER_RATIO,
                LIMITER_THRESHOLD_DB, 0f);
    }

    // ─── 按需创建辅助效果器 ────────────────────────────────────

    private BassBoost ensureBass() {
        if (bass != null || !bassAvailable) {
            return bass;
        }
        try {
            bass = new BassBoost(PRIORITY, sessionId);
            bass.setEnabled(false);
        } catch (Throwable t) {
            bassAvailable = false;
            lastError = "BassBoost: " + t.getMessage();
        }
        return bass;
    }

    private Virtualizer ensureVirtualizer() {
        if (virtualizer != null || !virtualizerAvailable) {
            return virtualizer;
        }
        try {
            virtualizer = new Virtualizer(PRIORITY, sessionId);
            virtualizer.setEnabled(false);
        } catch (Throwable t) {
            virtualizerAvailable = false;
            lastError = "Virtualizer: " + t.getMessage();
        }
        return virtualizer;
    }

    private LoudnessEnhancer ensureLoudness() {
        if (loudness != null || !loudnessAvailable) {
            return loudness;
        }
        try {
            loudness = new LoudnessEnhancer(sessionId);
            loudness.setTargetGain(0);
            loudness.setEnabled(false);
        } catch (Throwable t) {
            loudnessAvailable = false;
            lastError = "LoudnessEnhancer: " + t.getMessage();
        }
        return loudness;
    }

    // ─── 应用参数 ──────────────────────────────────────────────

    public void apply(EqConfig cfg) {
        if (dpe == null) {
            Log.w("RocoEQ", "apply: dpe=null");
            return;
        }
        enabled = cfg.enabled;
        Log.d("RocoEQ", "apply enabled=" + enabled + " bands=" + bandCount);

        if (!enabled) {
            disableAll();
            return;
        }

        // 先启用再写参数：部分 ROM 在 effect 处于 disabled 时会丢掉第一次写入
        try {
            int rc = dpe.setEnabled(true);
            if (rc != AudioEffect.SUCCESS) {
                lastError = "启用 DynamicsProcessing 失败 rc=" + rc;
            }
        } catch (Throwable t) {
            lastError = "启用 DynamicsProcessing 失败: " + t.getMessage();
        }

        writeCurve(cfg);
        writeGain(cfg);
        writeLimiter(cfg);
        writeBass(cfg);
        writeVirtualizer(cfg);
        writeLoudness(cfg);
    }

    private void writeCurve(EqConfig cfg) {
        try {
            DynamicsProcessing.Eq eq = new DynamicsProcessing.Eq(true, true, bandCount);
            for (int i = 0; i < bandCount; i++) {
                float low = i == 0 ? 20f : cutoffs[i - 1];
                float high = cutoffs[i];
                float db = sampleBand(cfg, low, high);
                eq.setBand(i, new DynamicsProcessing.EqBand(true, cutoffs[i], db));
            }
            dpe.setPreEqAllChannelsTo(eq);
        } catch (Throwable t) {
            lastError = "写曲线失败: " + t.getMessage();
        }
    }

    /**
     * 一个底层频段覆盖 [low, high]。只看中心点会漏掉 Q 很大的窄峰，
     * 所以在区间两端再各取一点，保留绝对偏差最大的那个。
     */
    private float sampleBand(EqConfig cfg, float low, float high) {
        float center = (float) Math.sqrt(Math.max(20f, low) * high);
        float db = cfg.dbAt(center);
        float a = cfg.dbAt(low + (high - low) * 0.06f);
        float b = cfg.dbAt(high - (high - low) * 0.06f);
        if (Math.abs(a) > Math.abs(db)) {
            db = a;
        }
        if (Math.abs(b) > Math.abs(db)) {
            db = b;
        }
        return EqConfig.clamp(db, EqConfig.PARAM_MIN_DB, EqConfig.PARAM_MAX_DB);
    }

    private void writeGain(EqConfig cfg) {
        try {
            dpe.setInputGainAllChannelsTo(cfg.preampDb);
        } catch (Throwable ignored) { }
    }

    private void writeLimiter(EqConfig cfg) {
        limiterActive = cfg.effects.limiter;
        try {
            DynamicsProcessing.Limiter lim = buildLimiter(limiterActive);
            dpe.setLimiterByChannelIndex(0, lim);
            dpe.setLimiterByChannelIndex(1, lim);
        } catch (Throwable t) {
            lastError = "限幅设置失败: " + t.getMessage();
        }
    }

    private void writeBass(EqConfig cfg) {
        boolean want = cfg.effects.bassBoostOn && cfg.effects.bassBoost > 0;
        if (!want && bass == null) {
            return;
        }
        BassBoost bb = want ? ensureBass() : bass;
        if (bb == null) {
            return;
        }
        try {
            if (bb.getStrengthSupported()) {
                bb.setStrength((short) (cfg.effects.bassBoost * 10));
            }
            int rc = bb.setEnabled(want);
            if (want && rc != AudioEffect.SUCCESS) {
                bassAvailable = false;
                lastError = "BassBoost 启用失败 rc=" + rc;
            }
        } catch (Throwable t) {
            bassAvailable = false;
            lastError = "BassBoost: " + t.getMessage();
        }
    }

    private void writeVirtualizer(EqConfig cfg) {
        boolean want = cfg.effects.virtualizerOn && cfg.effects.virtualizer > 0;
        if (!want && virtualizer == null) {
            return;
        }
        Virtualizer v = want ? ensureVirtualizer() : virtualizer;
        if (v == null) {
            return;
        }
        try {
            if (v.getStrengthSupported()) {
                v.setStrength((short) (cfg.effects.virtualizer * 10));
            }
            int rc = v.setEnabled(want);
            if (want && rc != AudioEffect.SUCCESS) {
                virtualizerAvailable = false;
                lastError = "Virtualizer 启用失败 rc=" + rc;
            }
        } catch (Throwable t) {
            virtualizerAvailable = false;
            lastError = "Virtualizer: " + t.getMessage();
        }
    }

    private void writeLoudness(EqConfig cfg) {
        boolean want = cfg.effects.loudnessOn && cfg.effects.loudnessGainDb > 0;
        if (!want && loudness == null) {
            return;
        }
        LoudnessEnhancer le = want ? ensureLoudness() : loudness;
        if (le == null) {
            return;
        }
        try {
            int gain = cfg.effects.loudnessGainDb * 100;
            le.setTargetGain(gain);
            int rc = le.setEnabled(want);
            if (want && rc != AudioEffect.SUCCESS) {
                loudnessAvailable = false;
                lastError = "LoudnessEnhancer 启用失败 rc=" + rc;
            }
        } catch (Throwable t) {
            loudnessAvailable = false;
            lastError = "LoudnessEnhancer: " + t.getMessage();
        }
    }

    /** 通话/铃声期间整体让开，不释放句柄；结束后由 Service 重新 attach。 */
    public void pause() {
        enabled = false;
        disableAll();
    }

    private void disableAll() {
        try { if (dpe != null) dpe.setEnabled(false); } catch (Throwable ignored) { }
        try { if (bass != null) bass.setEnabled(false); } catch (Throwable ignored) { }
        try { if (virtualizer != null) virtualizer.setEnabled(false); } catch (Throwable ignored) { }
        try { if (loudness != null) loudness.setEnabled(false); } catch (Throwable ignored) { }
    }

    // ─── 状态 ──────────────────────────────────────────────────

    /** binder 是否还能调通。enabled 被仲裁关掉时它仍然为 true，用来区分"暂停"和"死了"。 */
    public boolean isReachable() {
        if (dpe == null) {
            return false;
        }
        try {
            dpe.getEnabled();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean hasControl() {
        try {
            return dpe != null && dpe.hasControl();
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean isAttached() {
        return dpe != null && sessionId >= 0;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public int bandCount() {
        return bandCount;
    }

    public boolean bassAvailable() { return bassAvailable; }
    public boolean virtualizerAvailable() { return virtualizerAvailable; }
    public boolean loudnessAvailable() { return loudnessAvailable; }
    public boolean limiterActive() { return limiterActive; }

    public String lastError() {
        return lastError;
    }

    public String statusText() {
        if (dpe == null) {
            return lastError.isEmpty() ? "未连接" : lastError;
        }
        return bandCount + " 段硬件 EQ"
                + (limiterActive ? " · 限幅开" : "")
                + (hasControl() ? "" : " · 控制权丢失");
    }

    // ─── 频点 ──────────────────────────────────────────────────

    private static float[] cutoffsFor(int bands) {
        if (bands == EqConfig.ENGINE_CUTOFFS.length) {
            return EqConfig.ENGINE_CUTOFFS;
        }
        // 20 Hz..20 kHz 对数均分，返回每段的最高频率
        float[] out = new float[bands];
        double lo = Math.log10(20.0), hi = Math.log10(20000.0);
        for (int i = 0; i < bands; i++) {
            out[i] = (float) Math.pow(10, lo + (hi - lo) * (i + 1) / bands);
        }
        return out;
    }

    private static float[] centersFor(float[] cutoffs) {
        float[] out = new float[cutoffs.length];
        float prev = 0f;
        for (int i = 0; i < cutoffs.length; i++) {
            out[i] = prev <= 0f ? cutoffs[i] * 0.7f : (float) Math.sqrt(prev * cutoffs[i]);
            prev = cutoffs[i];
        }
        return out;
    }
}
