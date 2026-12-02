package com.rocoplayer.rocoeq.component;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

import com.rocoplayer.rocoeq.core.EqConfig;
import com.rocoplayer.rocoeq.util.ColorScheme;

/**
 * 10 段图形均衡器：曲线 + 可拖控制点。
 *
 * <p>频率轴用对数：31Hz 到 16kHz 在一屏里，线性轴会把低频全挤在左边。
 * 长按控制点归零，是调音时最常用的动作。
 */
public class EqCurveView extends View {

    public interface Listener {
        void onGainsChanged(float[] gains);
    }

    /** 曲线的真实响应。不设时退回 10 点对数插值（旧画法）。 */
    public interface CurveProvider {
        float response(float freq);
    }

    private static final float MIN_DB = EqConfig.MIN_DB;
    private static final float MAX_DB = EqConfig.MAX_DB;
    private static final float LOG_MIN = (float) Math.log10(20.0);
    private static final float LOG_MAX = (float) Math.log10(20000.0);
    private static final long LONG_PRESS_MS = 400L;

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint zeroPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint curvePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF plot = new RectF();
    private final float[] gains = new float[EqConfig.GRAPHIC_FREQS.length];
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable longPress = new Runnable() {
        @Override
        public void run() {
            if (dragIndex < 0) {
                return;
            }
            longPressed = true;
            gains[dragIndex] = 0f;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            invalidate();
            notifyChanged();
        }
    };

    private int dragIndex = -1;
    private boolean longPressed;
    private float downX, downY;
    private Listener listener;
    private CurveProvider curveProvider;

    public void setCurveProvider(CurveProvider provider) {
        this.curveProvider = provider;
        invalidate();
    }

    public EqCurveView(Context context) {
        super(context);
        init();
    }

    public EqCurveView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        gridPaint.setStrokeWidth(dp(1f));
        gridPaint.setColor(ColorScheme.withAlpha(ColorScheme.foreground(getContext()), 0.08f));
        zeroPaint.setStrokeWidth(dp(1.4f));
        zeroPaint.setColor(ColorScheme.withAlpha(ColorScheme.foreground(getContext()), 0.25f));

        curvePaint.setStyle(Paint.Style.STROKE);
        curvePaint.setStrokeWidth(dp(2.6f));
        curvePaint.setPathEffect(new CornerPathEffect(dp(6f)));
        fillPaint.setStyle(Paint.Style.FILL);

        dotPaint.setStyle(Paint.Style.FILL);
        dotStrokePaint.setStyle(Paint.Style.STROKE);
        dotStrokePaint.setStrokeWidth(dp(2f));
        dotStrokePaint.setColor(ColorScheme.accent(getContext()));

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(ColorScheme.muted(getContext()));
        valuePaint.setTextAlign(Paint.Align.CENTER);
        valuePaint.setFakeBoldText(true);
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void setGains(float[] src) {
        if (src == null || src.length != gains.length) {
            return;
        }
        System.arraycopy(src, 0, gains, 0, gains.length);
        invalidate();
    }

    public float[] getGains() {
        return gains;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float left = dp(30f);
        float right = w - dp(12f);
        float top = dp(18f);
        float bottom = h - dp(34f);
        plot.set(left, top, Math.max(left + 1, right), Math.max(top + 1, bottom));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (plot.width() <= 0) {
            return;
        }
        drawGrid(canvas);
        drawCurve(canvas);
        drawDots(canvas);
        drawLabels(canvas);
    }

    private void drawGrid(Canvas canvas) {
        for (int db = (int) MIN_DB; db <= MAX_DB; db += 5) {
            float y = dbToY(db);
            canvas.drawLine(plot.left, y, plot.right, y, db == 0 ? zeroPaint : gridPaint);
        }
        for (float f : EqConfig.GRAPHIC_FREQS) {
            float x = freqToX(f);
            canvas.drawLine(x, plot.top, x, plot.bottom, gridPaint);
        }
    }

    private void drawCurve(Canvas canvas) {
        int points = 160;
        Path line = new Path();
        Path fill = new Path();
        for (int i = 0; i < points; i++) {
            float t = (float) i / (points - 1);
            float logF = LOG_MIN + t * (LOG_MAX - LOG_MIN);
            float f = (float) Math.pow(10, logF);
            float db = EqConfig.clamp(response(f), MIN_DB, MAX_DB);
            float y = dbToY(db);
            float x = plot.left + t * plot.width();
            if (i == 0) {
                line.moveTo(x, y);
                fill.moveTo(x, plot.bottom);
                fill.lineTo(x, y);
            } else {
                line.lineTo(x, y);
                fill.lineTo(x, y);
            }
        }
        fill.lineTo(plot.right, plot.bottom);
        fill.close();

        fillPaint.setShader(ColorScheme.accentFillVertical(getContext(), plot.top, plot.bottom));
        canvas.drawPath(fill, fillPaint);
        curvePaint.setShader(ColorScheme.accentHorizontal(getContext(), plot.left, plot.right));
        canvas.drawPath(line, curvePaint);
    }

    private void drawDots(Canvas canvas) {
        int fg = ColorScheme.foreground(getContext());
        int accent = ColorScheme.accent(getContext());
        for (int i = 0; i < gains.length; i++) {
            float x = freqToX(EqConfig.GRAPHIC_FREQS[i]);
            float y = dbToY(gains[i]);
            boolean active = i == dragIndex;
            if (active) {
                dotStrokePaint.setColor(ColorScheme.withAlpha(accent, 0.16f));
                canvas.drawCircle(x, y, dp(22f), dotStrokePaint);
                dotStrokePaint.setColor(fg);
            }
            dotPaint.setColor(active ? fg : ColorScheme.withAlpha(fg, 0.82f));
            canvas.drawCircle(x, y, dp(12f), dotPaint);
            canvas.drawCircle(x, y, dp(13.5f), dotStrokePaint);
            dotPaint.setColor(accent);
            canvas.drawCircle(x, y, dp(3.5f), dotPaint);

            if (active) {
                valuePaint.setTextSize(dp(15f));
                valuePaint.setColor(fg);
                canvas.drawText(String.format(java.util.Locale.US, "%+.1f", gains[i]),
                        x, y - dp(20f), valuePaint);
            }
        }
        dotStrokePaint.setColor(accent);
    }

    private void drawLabels(Canvas canvas) {
        textPaint.setTextSize(dp(10f));
        for (float f : EqConfig.GRAPHIC_FREQS) {
            canvas.drawText(formatFreq(f), freqToX(f), plot.bottom + dp(19f), textPaint);
        }
        textPaint.setTextAlign(Paint.Align.RIGHT);
        for (int db = (int) MIN_DB; db <= MAX_DB; db += 5) {
            canvas.drawText(String.valueOf(db), plot.left - dp(5f), dbToY(db) + dp(3.5f), textPaint);
        }
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    private static String formatFreq(float f) {
        if (f >= 1000f) {
            return String.format(java.util.Locale.US, "%.0fk", f / 1000f);
        }
        return String.valueOf((int) f);
    }

    private float response(float f) {
        return curveProvider != null ? curveProvider.response(f) : interp(f);
    }

    private float interp(float f) {
        float[] xs = EqConfig.GRAPHIC_FREQS;
        if (f <= xs[0]) {
            return gains[0];
        }
        if (f >= xs[xs.length - 1]) {
            return gains[gains.length - 1];
        }
        for (int i = 1; i < xs.length; i++) {
            if (f <= xs[i]) {
                float t = (float) (Math.log(f / xs[i - 1]) / Math.log(xs[i] / xs[i - 1]));
                return gains[i - 1] + (gains[i] - gains[i - 1]) * t;
            }
        }
        return gains[gains.length - 1];
    }

    private float freqToX(float f) {
        float t = ((float) Math.log10(f) - LOG_MIN) / (LOG_MAX - LOG_MIN);
        return plot.left + EqConfig.clamp(t, 0f, 1f) * plot.width();
    }

    private float dbToY(float db) {
        float t = (db - MIN_DB) / (MAX_DB - MIN_DB);
        return plot.bottom - t * plot.height();
    }

    private float yToDb(float y) {
        return MIN_DB + (plot.bottom - y) / plot.height() * (MAX_DB - MIN_DB);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        float x = ev.getX();
        float y = ev.getY();
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                downX = x;
                downY = y;
                dragIndex = findClosest(x, y);
                if (dragIndex < 0) {
                    return false;
                }
                longPressed = false;
                handler.postDelayed(longPress, LONG_PRESS_MS);
                getParent().requestDisallowInterceptTouchEvent(true);
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (Math.abs(x - downX) > dp(8f) || Math.abs(y - downY) > dp(8f)) {
                    handler.removeCallbacks(longPress);
                }
                if (dragIndex >= 0 && !longPressed) {
                    gains[dragIndex] = EqConfig.clamp(yToDb(y), MIN_DB, MAX_DB);
                    invalidate();
                    notifyChanged();
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                handler.removeCallbacks(longPress);
                dragIndex = -1;
                longPressed = false;
                invalidate();
                return true;
            }
            default:
                return super.onTouchEvent(ev);
        }
    }

    private int findClosest(float x, float y) {
        int best = -1;
        float bestDist = dp(34f);
        for (int i = 0; i < gains.length; i++) {
            float dx = x - freqToX(EqConfig.GRAPHIC_FREQS[i]);
            float dy = y - dbToY(gains[i]);
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        return best;
    }

    private void notifyChanged() {
        if (listener != null) {
            listener.onGainsChanged(gains);
        }
    }
}
