package com.rocoplayer.rocoeq.component;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

import com.rocoplayer.rocoeq.core.EqConfig;
import com.rocoplayer.rocoeq.util.ColorScheme;

/**
 * 参数均衡器曲线。每个参数段是曲线上的一个可拖点：横向改频率，纵向改增益。
 * 低通/高通/陷波这类没有增益意义的段，只允许横向拖动。
 */
public class ParametricCurveView extends View {

    public interface Listener {
        void onBandSelected(int index);

        void onBandChanged(int index);
    }

    private static final float VIEW_MIN_DB = EqConfig.PARAM_MIN_DB;
    private static final float VIEW_MAX_DB = EqConfig.PARAM_MAX_DB;
    private static final float LOG_MIN = (float) Math.log10(20.0);
    private static final float LOG_MAX = (float) Math.log10(20000.0);
    private static final float[] GRID_FREQS = {20, 50, 100, 200, 500, 1000, 2000, 5000, 10000, 20000};

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint zeroPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint curvePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF plot = new RectF();
    private EqConfig config;
    private int selected = -1;
    private int dragging = -1;
    private Listener listener;

    public ParametricCurveView(Context context) {
        super(context);
        init();
    }

    public ParametricCurveView(Context context, @Nullable AttributeSet attrs) {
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
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(dp(2f));
        strokePaint.setColor(ColorScheme.accent(getContext()));

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(ColorScheme.muted(getContext()));
        valuePaint.setTextAlign(Paint.Align.CENTER);
        valuePaint.setFakeBoldText(true);
    }

    public void setConfig(EqConfig cfg) {
        config = cfg;
        invalidate();
    }

    public void setSelected(int index) {
        selected = index;
        invalidate();
    }

    public void setListener(Listener l) {
        listener = l;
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
        if (config == null || plot.width() <= 0) {
            return;
        }
        drawGrid(canvas);
        drawCurve(canvas);
        drawDots(canvas);
        drawLabels(canvas);
    }

    private void drawGrid(Canvas canvas) {
        for (int db = -30; db <= 30; db += 15) {
            float y = dbToY(db);
            canvas.drawLine(plot.left, y, plot.right, y, db == 0 ? zeroPaint : gridPaint);
        }
        for (float f : GRID_FREQS) {
            float x = freqToX(f);
            canvas.drawLine(x, plot.top, x, plot.bottom, gridPaint);
        }
    }

    private void drawCurve(Canvas canvas) {
        int points = 200;
        Path line = new Path();
        Path fill = new Path();
        for (int i = 0; i < points; i++) {
            float t = (float) i / (points - 1);
            float f = (float) Math.pow(10, LOG_MIN + t * (LOG_MAX - LOG_MIN));
            // 参数页显示两套叠加后的整体响应，图形均衡的贡献也会体现在这里
            float db = EqConfig.clamp(config.dbAt(f), VIEW_MIN_DB, VIEW_MAX_DB);
            float x = plot.left + t * plot.width();
            float y = dbToY(db);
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
        int accent = ColorScheme.accent(getContext());
        int fg = ColorScheme.foreground(getContext());
        for (int i = 0; i < config.bands.size(); i++) {
            EqConfig.ParamBand band = config.bands.get(i);
            float x = freqToX(band.freq);
            float y = dbToY(dbToDraw(band));
            boolean active = i == selected || i == dragging;

            if (active) {
                strokePaint.setColor(ColorScheme.withAlpha(accent, 0.16f));
                canvas.drawCircle(x, y, dp(20f), strokePaint);
                strokePaint.setColor(fg);
            }
            dotPaint.setColor(active ? fg : ColorScheme.withAlpha(fg, 0.82f));
            canvas.drawCircle(x, y, dp(11f), dotPaint);
            canvas.drawCircle(x, y, dp(12.5f), strokePaint);
            dotPaint.setColor(accent);
            canvas.drawCircle(x, y, dp(3.2f), dotPaint);

            if (active) {
                valuePaint.setTextSize(dp(13f));
                valuePaint.setColor(fg);
                String gainText = band.hasGain()
                        ? String.format(java.util.Locale.US, "%+.1f", band.gain) : band.typeLabel();
                canvas.drawText(gainText, x, y - dp(18f), valuePaint);
            }
        }
        strokePaint.setColor(accent);
    }

    private float dbToDraw(EqConfig.ParamBand band) {
        return band.hasGain() ? band.gain : 0f;
    }

    private void drawLabels(Canvas canvas) {
        textPaint.setTextSize(dp(10f));
        for (float f : GRID_FREQS) {
            canvas.drawText(formatFreq(f), freqToX(f), plot.bottom + dp(19f), textPaint);
        }
        textPaint.setTextAlign(Paint.Align.RIGHT);
        for (int db = -30; db <= 30; db += 15) {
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

    private float freqToX(float f) {
        float t = ((float) Math.log10(Math.max(20f, f)) - LOG_MIN) / (LOG_MAX - LOG_MIN);
        return plot.left + EqConfig.clamp(t, 0f, 1f) * plot.width();
    }

    private float xToFreq(float x) {
        float t = EqConfig.clamp((x - plot.left) / plot.width(), 0f, 1f);
        return (float) Math.pow(10, LOG_MIN + t * (LOG_MAX - LOG_MIN));
    }

    private float dbToY(float db) {
        float t = (db - VIEW_MIN_DB) / (VIEW_MAX_DB - VIEW_MIN_DB);
        return plot.bottom - t * plot.height();
    }

    private float yToDb(float y) {
        return VIEW_MIN_DB + (plot.bottom - y) / plot.height() * (VIEW_MAX_DB - VIEW_MIN_DB);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        float x = ev.getX();
        float y = ev.getY();
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                int hit = findClosest(x, y);
                if (hit < 0) {
                    return false;
                }
                selected = hit;
                dragging = hit;
                if (listener != null) {
                    listener.onBandSelected(hit);
                }
                getParent().requestDisallowInterceptTouchEvent(true);
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (dragging >= 0 && dragging < config.bands.size()) {
                    EqConfig.ParamBand band = config.bands.get(dragging);
                    band.freq = EqConfig.clamp(xToFreq(x), 20f, 20000f);
                    if (band.hasGain()) {
                        band.gain = EqConfig.clamp(yToDb(y), EqConfig.PARAM_MIN_DB, EqConfig.PARAM_MAX_DB);
                    }
                    invalidate();
                    if (listener != null) {
                        listener.onBandChanged(dragging);
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                dragging = -1;
                invalidate();
                return true;
            }
            default:
                return super.onTouchEvent(ev);
        }
    }

    private int findClosest(float x, float y) {
        if (config == null) {
            return -1;
        }
        int best = -1;
        float bestDist = dp(36f);
        for (int i = 0; i < config.bands.size(); i++) {
            EqConfig.ParamBand band = config.bands.get(i);
            float dx = x - freqToX(band.freq);
            float dy = y - dbToY(dbToDraw(band));
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        return best;
    }
}
