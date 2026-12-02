package com.rocoplayer.rocoeq.component;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import com.rocoplayer.rocoeq.core.EqConfig;
import com.rocoplayer.rocoeq.util.ColorScheme;

/**
 * 只读频率响应曲线：给 5 段高低音页用。
 * 不画控制点、不处理触摸，数据由 {@link Provider} 提供。
 */
public class ResponseCurveView extends View {

    public interface Provider {
        float response(float freq);
    }

    private static final float MIN_DB = EqConfig.PARAM_MIN_DB;
    private static final float MAX_DB = EqConfig.PARAM_MAX_DB;
    private static final float LOG_MIN = (float) Math.log10(20.0);
    private static final float LOG_MAX = (float) Math.log10(20000.0);
    private static final float[] GRID_FREQS = {50, 100, 200, 500, 1000, 2000, 5000, 10000, 20000};

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint zeroPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint curvePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF plot = new RectF();

    private Provider provider;

    public ResponseCurveView(Context context) {
        super(context);
        init();
    }

    public ResponseCurveView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        gridPaint.setStrokeWidth(dp(1f));
        gridPaint.setColor(ColorScheme.withAlpha(ColorScheme.foreground(getContext()), 0.08f));
        zeroPaint.setStrokeWidth(dp(1.4f));
        zeroPaint.setColor(ColorScheme.withAlpha(ColorScheme.foreground(getContext()), 0.25f));

        curvePaint.setStyle(Paint.Style.STROKE);
        curvePaint.setStrokeWidth(dp(2.4f));
        curvePaint.setPathEffect(new CornerPathEffect(dp(6f)));
        fillPaint.setStyle(Paint.Style.FILL);

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(ColorScheme.muted(getContext()));
    }

    public void setProvider(Provider p) {
        provider = p;
        invalidate();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        plot.set(dp(30f), dp(10f), Math.max(dp(31f), w - dp(10f)), Math.max(dp(11f), h - dp(24f)));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (provider == null || plot.width() <= 0) {
            return;
        }
        drawGrid(canvas);
        drawCurve(canvas);
        drawLabels(canvas);
    }

    private void drawGrid(Canvas canvas) {
        for (int db = (int) MIN_DB; db <= MAX_DB; db += 15) {
            float y = dbToY(db);
            canvas.drawLine(plot.left, y, plot.right, y, db == 0 ? zeroPaint : gridPaint);
        }
        for (float f : GRID_FREQS) {
            float x = freqToX(f);
            canvas.drawLine(x, plot.top, x, plot.bottom, gridPaint);
        }
    }

    private void drawCurve(Canvas canvas) {
        int points = 180;
        Path line = new Path();
        Path fill = new Path();
        for (int i = 0; i < points; i++) {
            float t = (float) i / (points - 1);
            float f = (float) Math.pow(10, LOG_MIN + t * (LOG_MAX - LOG_MIN));
            float db = EqConfig.clamp(provider.response(f), MIN_DB, MAX_DB);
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

    private void drawLabels(Canvas canvas) {
        textPaint.setTextSize(dp(9f));
        for (float f : GRID_FREQS) {
            canvas.drawText(formatFreq(f), freqToX(f), plot.bottom + dp(16f), textPaint);
        }
        textPaint.setTextAlign(Paint.Align.RIGHT);
        for (int db = (int) MIN_DB; db <= MAX_DB; db += 15) {
            canvas.drawText(String.valueOf(db), plot.left - dp(4f), dbToY(db) + dp(3f), textPaint);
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

    private float dbToY(float db) {
        float t = (db - MIN_DB) / (MAX_DB - MIN_DB);
        return plot.bottom - t * plot.height();
    }
}
