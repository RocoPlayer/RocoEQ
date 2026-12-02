package com.rocoplayer.rocoeq.component;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.InputType;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.rocoplayer.rocoeq.R;
import com.rocoplayer.rocoeq.util.ColorScheme;

/**
 * 高端旋钮 — 旋转拖拽 + 悬浮精调按钮 + 双击复原 + 长按输入
 * <p>
 * 交互：
 * 1. 弧上旋转拖拽
 * 2. 单击 → 出现悬浮 ● 按钮 → 上下满屏拖拽精调（2秒无操作自动隐藏）
 * 3. 双击 → 复位
 * 4. 长按 → 输入
 */
public class KnobView extends View {

    private float minValue = 0f, maxValue = 100f, step = 0.5f, defaultValue = 0f, value = 0f;
    private String unit = "", label = "";
    private int decimalPlaces = 1;

    private static final float ARC_SWEEP = 270f;
    private static final float ARC_START = 135f;
    private static final float HANDLE_RADIUS = 14f;
    private static final long FLOATING_HIDE_DELAY = 2000;

    // 旋转拖拽
    private boolean isRotaryDragging = false;
    private float lastAngle = 0f;
    private float rotaryStartValue = 0f;
    private float cumulativeAngle = 0f;

    // 悬浮精调
    private boolean floatingVisible = false;
    private boolean floatingDragging = false;
    private float floatingStartX, floatingStartY;
    private float floatingCumulativeDelta;
    private float floatingStartValue;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideFloating = () -> { floatingVisible = false; invalidate(); };
    private final Runnable longPressRunnable = this::showInputDialog;
    private boolean longPressConfirmed = false, doubleTapConfirmed = false;
    private long lastTapTime = 0;
    private static final long DOUBLE_TAP_TIMEOUT = 300;
    private static final long LONG_PRESS_TIMEOUT = 500;

    private OnValueChangeListener listener;

    // 画笔
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotValPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.RectF arcRect = new android.graphics.RectF();
    private boolean darkMode = true;

    public interface OnValueChangeListener { void onValueChanged(KnobView knob, float value); }

    /**
     * 数值显示格式化。默认按 {@code decimalPlaces} 打小数，但有些量不能这么显示 ——
     * 频率和 Q 值在旋钮内部是取过对数的（否则 20Hz–20kHz 线性铺在 270° 上，
     * 1kHz 以下只占 5% 弧长），回读时得换回原值并带单位。
     */
    public interface ValueFormatter { @NonNull String format(float value); }

    /**
     * 长按输入框的显示/解析。频率和 Q 的内部值是 log10，直接按内部值填输入框
     * 会显示 "3.0" 而不是 "1000" —— 用户输入 1000 还会被当成 log 值 clamp 到上限。
     */
    public interface InputAdapter {
        @NonNull String display(float value);
        float parse(String text);
    }

    private ValueFormatter formatter;
    private InputAdapter inputAdapter;

    public void setValueFormatter(ValueFormatter f) { this.formatter = f; invalidate(); }

    public void setInputAdapter(InputAdapter adapter) { this.inputAdapter = adapter; }

    public KnobView(Context context) { super(context); init(); }
    public KnobView(Context context, @Nullable AttributeSet attrs) { super(context, attrs); init(); }

    private boolean isDarkMode() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    private void init() {
        darkMode = isDarkMode();
        trackPaint.setStyle(Paint.Style.STROKE); trackPaint.setStrokeWidth(7f);
        trackPaint.setStrokeCap(Paint.Cap.ROUND); trackPaint.setAntiAlias(true);
        fillPaint.setStyle(Paint.Style.STROKE); fillPaint.setStrokeWidth(7f);
        fillPaint.setStrokeCap(Paint.Cap.ROUND); fillPaint.setAntiAlias(true);
        valuePaint.setTextAlign(Paint.Align.CENTER); valuePaint.setAntiAlias(true);
        valuePaint.setFakeBoldText(true);
        labelPaint.setTextAlign(Paint.Align.CENTER); labelPaint.setAntiAlias(true);
        thumbPaint.setStyle(Paint.Style.FILL); thumbPaint.setAntiAlias(true);
        thumbStrokePaint.setStyle(Paint.Style.STROKE); thumbStrokePaint.setStrokeWidth(2f);
        thumbStrokePaint.setAntiAlias(true);
        glowPaint.setStyle(Paint.Style.FILL); glowPaint.setAntiAlias(true);
        dotBgPaint.setAntiAlias(true);
        dotPaint.setStyle(Paint.Style.FILL); dotPaint.setAntiAlias(true);
        dotValPaint.setTextAlign(Paint.Align.CENTER); dotValPaint.setAntiAlias(true);
        dotValPaint.setFakeBoldText(true);
        applyColors();
    }

    private void applyColors() {
        Context c = getContext();
        int fg = ColorScheme.foreground(c);
        trackPaint.setColor(ColorScheme.withAlpha(fg, darkMode ? 0.13f : 0.10f));
        valuePaint.setColor(fg);
        labelPaint.setColor(ColorScheme.muted(c));
        thumbPaint.setColor(darkMode ? 0xFFFFFFFF : 0xFFFAFAFA);
        thumbStrokePaint.setColor(ColorScheme.accent(c));
        dotPaint.setColor(0xFFFFFFFF);
        dotValPaint.setColor(fg);
        dotBgPaint.setColor(ColorScheme.accent(c));
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        darkMode = isDarkMode();
        applyColors();
        invalidate();
    }

    public void setRange(float min, float max, float step, float defVal) {
        this.minValue = min; this.maxValue = max; this.step = Math.abs(step);
        this.defaultValue = defVal; this.value = defVal; invalidate();
    }
    public void setUnit(String u) { this.unit = u; invalidate(); }
    public void setDecimalPlaces(int dp) { this.decimalPlaces = dp; invalidate(); }
    public void setLabel(String l) { this.label = l; invalidate(); }
    public void setValue(float val) { this.value = clamp(val); invalidate(); }
    public float getValue() { return value; }
    public float getNormalized() { return (value - minValue) / (maxValue - minValue); }
    public void setOnValueChangeListener(OnValueChangeListener l) { this.listener = l; }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int s = Math.min(MeasureSpec.getSize(wSpec), MeasureSpec.getSize(hSpec));
        setMeasuredDimension(s, s);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        float cx = w / 2f, cy = h / 2f, r = Math.min(w, h) / 2f - 6f;
        arcRect.set(cx - r, cy - r, cx + r, cy + r);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        float w = getWidth(), h = getHeight(), cx = w / 2f, cy = h / 2f;
        float radius = Math.min(w, h) / 2f - 14f;
        float angle = getAngleForValue(value);

        canvas.drawArc(arcRect, ARC_START, ARC_SWEEP, false, trackPaint);

        float fillSweep = angle - ARC_START;
        if (fillSweep > 1f) {
            fillPaint.setShader(ColorScheme.accentHorizontal(getContext(), cx - radius, cx + radius));
            fillPaint.setStrokeWidth(7f);
            canvas.drawArc(arcRect, ARC_START, fillSweep, false, fillPaint);
        }

        float tRad = (float) Math.toRadians(angle);
        float tx = cx + radius * (float) Math.cos(tRad);
        float ty = cy + radius * (float) Math.sin(tRad);
        if (isRotaryDragging) {
            glowPaint.setColor(ColorScheme.withAlpha(ColorScheme.accent(getContext()), 0.13f));
            canvas.drawCircle(tx, ty, HANDLE_RADIUS + 10f, glowPaint);
        }
        canvas.drawCircle(tx, ty, HANDLE_RADIUS, thumbPaint);
        canvas.drawCircle(tx, ty, HANDLE_RADIUS + 2f, thumbStrokePaint);

        // 曾经这里在圆心画过一个 4px 的小圆当定位点，但它和下面居中对齐的数值文字
        // 必然重叠：小旋钮（5 段页 86dp）上数值的小数点正好落在圆心，那个圆环直接
        // 把小数点糊成一个空心方块。它不承载任何信息，去掉。
        float txt = Math.min(w, h) * 0.22f;
        valuePaint.setTextSize(txt);
        String text = formatter != null ? formatter.format(value)
                : String.format("%." + decimalPlaces + "f", value);
        canvas.drawText(text, cx, cy + txt * 0.35f, valuePaint);
        if (!unit.isEmpty()) {
            labelPaint.setTextSize(txt * 0.5f);
            canvas.drawText(unit, cx, cy + txt * 0.35f + txt * 0.5f + 4f, labelPaint);
        }
        if (!label.isEmpty()) {
            labelPaint.setTextSize(txt * 0.4f);
            canvas.drawText(label, cx, h - 6f, labelPaint);
        }

        // 悬浮精调按钮（数值与弧边之间）
        if (floatingVisible) {
            float dotR = 12f;
            float dx = cx, dy = cy + radius * 0.65f;

            // 底部光晕
            glowPaint.setColor(ColorScheme.withAlpha(ColorScheme.accent(getContext()), 0.25f));
            canvas.drawCircle(dx, dy, dotR + 10f, glowPaint);

            // 圆底
            canvas.drawCircle(dx, dy, dotR, dotBgPaint);

            // 上下箭头指示（可拖拽）
            dotPaint.setColor(0xFFFFFFFF);
            float arm = dotR * 0.4f;
            float gap = dotR * 0.15f;
            canvas.drawLine(dx, dy - arm, dx, dy - gap, dotPaint);
            canvas.drawLine(dx, dy + gap, dx, dy + arm, dotPaint);
            // 左右小箭头
            canvas.drawLine(dx - arm, dy, dx - gap, dy, dotPaint);
            canvas.drawLine(dx + gap, dy, dx + arm, dy, dotPaint);
        }
    }

    private float getAngleForValue(float val) {
        float norm = (val - minValue) / (maxValue - minValue);
        return ARC_START + norm * ARC_SWEEP;
    }
    private float clamp(float v) { return Math.max(minValue, Math.min(maxValue, v)); }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!isEnabled()) {
            return false;
        }
        float x = ev.getX(), y = ev.getY();
        float cx = getWidth() / 2f, cy = getHeight() / 2f;

        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                // 旋钮在 NestedScrollView 里：不先抢手势的话，悬浮精调的上下拖动
                // 会被父级当成滚动，值一点不动
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                longPressConfirmed = false;
                doubleTapConfirmed = false;
                long now = System.currentTimeMillis();
                if (now - lastTapTime < DOUBLE_TAP_TIMEOUT) {
                    doubleTapConfirmed = true;
                    handler.removeCallbacks(longPressRunnable);
                    resetToDefault();
                    return true;
                }
                lastTapTime = now;
                handler.postDelayed(longPressRunnable, LONG_PRESS_TIMEOUT);

                // 弧上旋转
                float dist = (float) Math.sqrt((x - cx) * (x - cx) + (y - cy) * (y - cy));
                float r = Math.min(getWidth(), getHeight()) / 2f - 14f;
                if (Math.abs(dist - r) < 45f) {
                    handler.removeCallbacks(longPressRunnable);
                    isRotaryDragging = true;
                    rotaryStartValue = value;
                    lastAngle = getTouchAngle(x, y, cx, cy);
                    cumulativeAngle = 0f;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    invalidate();
                    return true;
                }
                return true;
            }

            case MotionEvent.ACTION_MOVE: {
                // 悬浮精调模式检测（先于取消长按，确保长按触发的滑动也生效）
                if (!floatingDragging && floatingVisible && !isRotaryDragging) {
                    float dx2 = x - cx, dy2 = y - cy;
                    if (Math.sqrt(dx2 * dx2 + dy2 * dy2) > 30f) {
                        floatingDragging = true;
                        floatingStartX = x;
                        floatingStartY = y;
                        floatingCumulativeDelta = 0f;
                        floatingStartValue = value;
                        handler.removeCallbacks(hideFloating);
                        getParent().requestDisallowInterceptTouchEvent(true);
                        invalidate();
                        return true;
                    }
                }

                if (floatingDragging) {
                    handler.removeCallbacks(longPressRunnable);
                    float dy2 = floatingStartY - y;
                    float dx2 = x - floatingStartX;
                    float totalRange = maxValue - minValue;
                    // 使用绝对值更大的方向（上下或左右），支持双向手势
                    float delta = Math.abs(dy2) > Math.abs(dx2) ? dy2 : -dx2;
                    // 极慢速：满屏约走量程15%，精细微调手感
                    float normDelta = delta / (float) getHeight() * 0.15f;
                    float raw = floatingStartValue + normDelta * totalRange;
                    float newVal = clamp(raw);
                    if (step > 0) newVal = clamp(Math.round(newVal / step) * step);
                    if (Math.abs(newVal - value) > 0.0001f) {
                        value = newVal;
                        postInvalidateOnAnimation();
                        if (listener != null) listener.onValueChanged(this, value);
                    }
                    return true;
                }

                if (isRotaryDragging) {
                    handler.removeCallbacks(longPressRunnable);
                    float currentAngle = getTouchAngle(x, y, cx, cy);
                    float delta = currentAngle - lastAngle;
                    if (delta > 180) delta -= 360;
                    if (delta < -180) delta += 360;
                    cumulativeAngle += delta;
                    lastAngle = currentAngle;

                    float raw = rotaryStartValue + (cumulativeAngle / ARC_SWEEP) * (maxValue - minValue);
                    float newVal = clamp(raw);
                    if (step > 0) newVal = clamp(Math.round(newVal / step) * step);
                    if (Math.abs(newVal - value) > 0.0001f) {
                        value = newVal;
                        postInvalidateOnAnimation();
                        if (listener != null) listener.onValueChanged(this, value);
                        try {
                            Vibrator v = (Vibrator) getContext().getSystemService(Context.VIBRATOR_SERVICE);
                            if (v != null && v.hasVibrator())
                                v.vibrate(VibrationEffect.createOneShot(2, VibrationEffect.DEFAULT_AMPLITUDE));
                        } catch (Exception ignored) {}
                    }
                    return true;
                }

                float dx2 = x - cx, dy2 = y - cy;
                if (Math.sqrt(dx2 * dx2 + dy2 * dy2) > 40f) {
                    handler.removeCallbacks(longPressRunnable);
                }
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                handler.removeCallbacks(longPressRunnable);
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }

                if (floatingDragging) {
                    floatingDragging = false;
                    handler.postDelayed(hideFloating, FLOATING_HIDE_DELAY);
                    invalidate();
                    return true;
                }

                if (isRotaryDragging) {
                    isRotaryDragging = false;
                    invalidate();
                    return true;
                }

                if (!doubleTapConfirmed && !longPressConfirmed) {
                    floatingVisible = true;
                    handler.removeCallbacks(hideFloating);
                    handler.postDelayed(hideFloating, FLOATING_HIDE_DELAY);
                    invalidate();
                }
                return true;
            }
        }
        return super.onTouchEvent(ev);
    }

    private float getTouchAngle(float tx, float ty, float cx, float cy) {
        float a = (float) Math.toDegrees(Math.atan2(ty - cy, tx - cx));
        if (a < 0) a += 360;
        return a;
    }

    private void resetToDefault() {
        ValueAnimator anim = ValueAnimator.ofFloat(value, defaultValue);
        anim.setDuration(200);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            value = clamp((Float) a.getAnimatedValue());
            postInvalidateOnAnimation();
            if (listener != null) listener.onValueChanged(this, value);
        });
        anim.start();
    }

    private void showInputDialog() {
        longPressConfirmed = true;
        final Context ctx = getContext();
        if (ctx == null) return;
        android.app.Activity act = ctx instanceof android.app.Activity ? (android.app.Activity) ctx : null;
        if (act == null || act.isFinishing()) return;

        act.runOnUiThread(() -> {
            LinearLayout layout = new LinearLayout(ctx);
            layout.setOrientation(LinearLayout.VERTICAL);
            layout.setPadding(48, 24, 48, 24);
            EditText input = new EditText(ctx);
            input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
            input.setText(inputAdapter != null
                    ? inputAdapter.display(value)
                    : String.format("%." + decimalPlaces + "f", value));
            input.setGravity(Gravity.CENTER);
            // 圆角矩形：bg_glass_circle 是 oval，撑在这个横宽的输入框上会变成两头尖的胶囊
            input.setBackgroundResource(R.drawable.bg_input_glass);
            input.setPadding(16, 12, 16, 12);
            input.setTextColor(darkMode ? 0xFFFFFFFF : 0xFF1C1C1E);
            input.setHintTextColor(darkMode ? 0x59FFFFFF : 0x598E8E93);
            input.selectAll();
            TextView ul = new TextView(ctx);
            ul.setText(unit); ul.setTextColor(darkMode ? 0x90FFFFFF : 0xCC636366);
            ul.setGravity(Gravity.CENTER); ul.setTextSize(14f);
            layout.addView(input); layout.addView(ul);

            new AlertDialog.Builder(ctx, android.R.style.Theme_Material_Dialog)
                    .setTitle("输入数值").setView(layout)
                    .setPositiveButton("确定", (d, w) -> {
                        try {
                            String text = input.getText().toString();
                            float v = inputAdapter != null
                                    ? inputAdapter.parse(text)
                                    : Float.parseFloat(text);
                            setValue(v);
                            if (listener != null) listener.onValueChanged(this, value);
                        } catch (NumberFormatException ignored) {
                        }
                    }).setNegativeButton("取消", null).show();
        });
    }
}
