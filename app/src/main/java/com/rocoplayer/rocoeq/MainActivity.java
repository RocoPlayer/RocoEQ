package com.rocoplayer.rocoeq;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Toast;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import com.rocoplayer.rocoeq.util.WindowInsetsUtils;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.tabs.TabLayout;
import com.rocoplayer.rocoeq.core.EqConfig;
import com.rocoplayer.rocoeq.databinding.ActivityMainBinding;
import com.rocoplayer.rocoeq.service.EqService;
import com.rocoplayer.rocoeq.ui.EffectsFragment;
import com.rocoplayer.rocoeq.ui.FiveBandFragment;
import com.rocoplayer.rocoeq.ui.GraphicEqFragment;
import com.rocoplayer.rocoeq.ui.ParametricEqFragment;

/**
 * 单 Activity + 三个页签。配置只有一份，由这里持有；页签改完统一走
 * {@link #onConfigChanged()} 落盘并推给服务。
 */
public class MainActivity extends AppCompatActivity {

    public interface ConfigAware {
        void refresh();
    }

    private ActivityMainBinding b;
    private EqConfig config;
    private EqService service;
    private Fragment[] pages;
    private int current;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((EqService.LocalBinder) binder).service();
            service.apply(config);
            render();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
            render();
        }
    };

    private final Runnable statusTick = new Runnable() {
        @Override
        public void run() {
            renderStatus();
            handler.postDelayed(this, 2000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        b = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        WindowInsetsUtils.applyInsets(b.getRoot());
        config = EqConfig.load(this);

        pages = new Fragment[]{
                new GraphicEqFragment(),
                new ParametricEqFragment(),
                new FiveBandFragment(),
                new EffectsFragment()
        };
        String[] titles = {
                getString(R.string.tab_graphic),
                getString(R.string.tab_parametric),
                getString(R.string.tab_five_band),
                getString(R.string.tab_effects)
        };
        for (String title : titles) {
            b.tabs.addTab(b.tabs.newTab().setText(title));
        }

        getSupportFragmentManager().beginTransaction()
                .add(R.id.content, pages[1]).hide(pages[1])
                .add(R.id.content, pages[2]).hide(pages[2])
                .add(R.id.content, pages[3]).hide(pages[3])
                .add(R.id.content, pages[0])
                .commitNow();
        current = 0;

        b.tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                switchPage(tab.getPosition());
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
        });

        b.masterSwitch.setOnCheckedChangeListener((view, on) -> {
            config.enabled = on;
            config.save(this);
            if (service != null) {
                service.setEnabled(on);
            }
            render();
            notifyCurrent();
        });

        b.about.setOnClickListener(v -> showAbout());
        b.resetAll.setOnClickListener(v -> showResetAll());

        Intent intent = new Intent(this, EqService.class);
        startForegroundService(intent);
        bindService(intent, connection, BIND_AUTO_CREATE);

        // 上次编辑的是哪套曲线，就回到哪一页；不然引擎在跑参数曲线、界面却停在图形页
        if (config.parametric && pages.length > 1) {
            b.tabs.getTabAt(1).select();
        }

        render();
        handler.postDelayed(statusTick, 2000L);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        try {
            unbindService(connection);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    private void switchPage(int index) {
        if (index == current) {
            return;
        }
        getSupportFragmentManager().beginTransaction()
                .hide(pages[current])
                .show(pages[index])
                .commit();
        current = index;
        notifyCurrent();
    }

    // ─── 给 Fragment 的入口 ────────────────────────────────────

    public EqConfig config() {
        return config;
    }

    public EqService service() {
        return service;
    }

    /** 参数改完的统一出口：修正 → 落盘 → 推给服务 → 刷新界面。 */
    public void onConfigChanged() {
        config.fix().save(this);
        if (service != null) {
            service.apply(config);
        }
        render();
        notifyCurrent();
    }

    /** 限幅器的 inUse 只能在构造 Config 时决定，切换它必须重建引擎。 */
    public void rebuildEngine() {
        if (service != null) {
            service.rebuild();
        }
    }

    private void notifyCurrent() {
        if (pages != null && current < pages.length
                && pages[current].getView() != null
                && pages[current] instanceof ConfigAware) {
            ((ConfigAware) pages[current]).refresh();
        }
    }

    private void render() {
        b.masterSwitch.setOnCheckedChangeListener(null);
        b.masterSwitch.setChecked(config.enabled);
        b.masterSwitch.setOnCheckedChangeListener((view, on) -> {
            config.enabled = on;
            config.save(this);
            if (service != null) {
                service.setEnabled(on);
            }
            render();
            notifyCurrent();
        });
        renderStatus();
    }

    private void renderStatus() {
        boolean on = config.enabled;
        b.statusTitle.setText(on ? R.string.master_on : R.string.master_off);
        if (!on) {
            b.statusDesc.setText(R.string.master_desc_off);
            return;
        }
        // 三套 EQ 各自独立开关，只显示当前启用的
        StringBuilder text = new StringBuilder();
        if (config.graphicEnabled) {
            text.append("图形 ").append(config.graphicGains.length).append(" 段  ");
        }
        if (config.parametricEnabled) {
            text.append("参数 ").append(config.bands.size()).append(" 段  ");
        }
        if (config.fiveBandEnabled) {
            text.append("5 段  ");
        }
        if (text.length() == 0) {
            text.append("EQ 全部关闭  ");
        }
        if (config.effects.limiter) {
            text.append("· 限幅");
        }
        b.statusDesc.setText(text.toString().trim());
    }

    private void showResetAll() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.reset_all_title)
                .setMessage(R.string.reset_all_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.reset_all, (dialog, which) -> {
                    config.resetAll();
                    onConfigChanged();
                })
                .show();
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable ignored) {
        }
    }

    private void showAbout() {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_about, null);
        ((android.widget.TextView) view.findViewById(R.id.version))
                .setText("版本 " + BuildConfig.VERSION_NAME);

        view.findViewById(R.id.open_website).setOnClickListener(
                v -> openUrl(getString(R.string.about_website)));
        view.findViewById(R.id.open_github).setOnClickListener(
                v -> openUrl(getString(R.string.about_github)));

        view.findViewById(R.id.copy_qq).setOnClickListener(v -> {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            cm.setPrimaryClip(ClipData.newPlainText("QQ 群", getString(R.string.about_qq)));
            Toast.makeText(this, R.string.about_copied, Toast.LENGTH_SHORT).show();
        });

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.about_title)
                .setView(view)
                .setPositiveButton(R.string.about_close, null)
                .show();
    }
}
