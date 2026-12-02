package com.rocoplayer.rocoeq.util;

import android.content.Context;
import android.graphics.LinearGradient;
import android.graphics.Shader;

import androidx.annotation.ColorInt;
import androidx.core.content.ContextCompat;

import com.rocoplayer.rocoeq.R;

/** 自绘 View 的统一取色入口，与 RocoDSP 同一套品牌渐变。 */
public final class ColorScheme {

    private ColorScheme() {
    }

    @ColorInt
    public static int accent(Context c) {
        return ContextCompat.getColor(c, R.color.dsp_accent);
    }

    @ColorInt
    public static int accentStart(Context c) {
        return ContextCompat.getColor(c, R.color.dsp_accent_start);
    }

    @ColorInt
    public static int accentMid(Context c) {
        return ContextCompat.getColor(c, R.color.dsp_accent_mid);
    }

    @ColorInt
    public static int accentEnd(Context c) {
        return ContextCompat.getColor(c, R.color.dsp_accent_end);
    }

    @ColorInt
    public static int foreground(Context c) {
        return ContextCompat.getColor(c, R.color.dsp_fg);
    }

    @ColorInt
    public static int muted(Context c) {
        return ContextCompat.getColor(c, R.color.dsp_fg_muted);
    }

    @ColorInt
    public static int negative(Context c) {
        return ContextCompat.getColor(c, R.color.dsp_db_negative);
    }

    @ColorInt
    public static int withAlpha(@ColorInt int color, float alpha) {
        int a = Math.round(Math.max(0f, Math.min(1f, alpha)) * 255f);
        return (color & 0x00FFFFFF) | (a << 24);
    }

    public static LinearGradient accentHorizontal(Context c, float left, float right) {
        return new LinearGradient(left, 0f, right, 0f,
                new int[]{accentStart(c), accentMid(c), accentEnd(c)},
                null, Shader.TileMode.CLAMP);
    }

    public static LinearGradient accentFillVertical(Context c, float top, float bottom) {
        return new LinearGradient(0f, top, 0f, bottom,
                new int[]{withAlpha(accentStart(c), 0.26f), withAlpha(accentStart(c), 0f)},
                null, Shader.TileMode.CLAMP);
    }
}
