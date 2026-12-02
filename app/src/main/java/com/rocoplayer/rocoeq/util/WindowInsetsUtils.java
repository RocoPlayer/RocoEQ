package com.rocoplayer.rocoeq.util;

import android.view.View;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * 边到边适配：把 systemBars + displayCutout 的内缩累加到 View 原有的 padding 上。
 *
 * <p>用 padding 而不是 margin：系统栏的背景要铺到屏幕边缘，只有内容让开。
 * 基准值在挂监听器之前取一次，避免 inset 多次派发时越滚越大。
 * 同时并上 displayCutout，横屏刘海在侧边时左右也会让开。
 */
public final class WindowInsetsUtils {

    private WindowInsetsUtils() {
    }

    public static void applyInsets(View view) {
        final int baseLeft = view.getPaddingLeft();
        final int baseTop = view.getPaddingTop();
        final int baseRight = view.getPaddingRight();
        final int baseBottom = view.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(view, (v, windowInsets) -> {
            Insets bars = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.displayCutout());

            v.setPadding(
                    baseLeft + bars.left,
                    baseTop + bars.top,
                    baseRight + bars.right,
                    baseBottom + bars.bottom);

            // 不消费，子 View 仍能收到
            return windowInsets;
        });
    }
}
