package com.rocoplayer.rocoeq.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.audiofx.AudioEffect;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.rocoplayer.rocoeq.MainActivity;
import com.rocoplayer.rocoeq.R;
import com.rocoplayer.rocoeq.core.EqConfig;
import com.rocoplayer.rocoeq.core.EqEngine;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * 持有 Session 0 效果器的前台服务。
 *
 * <p>蓝牙 / USB 输出不经过本地 output mix，Session 0 管不到。这条路上改挂播放器
 * announce 出来的 per-session effect（{@code OPEN_AUDIO_EFFECT_CONTROL_SESSION}）。
 * 两边不能同时开，否则同一个声音会被 EQ 两次 —— 仲裁统一在 {@link #updateArbitration()}。
 */
public class EqService extends Service {

    private static final String TAG = "RocoEQ";
    private static final String CHANNEL_ID = "rocoeq";
    private static final int NOTIFICATION_ID = 1001;
    private static final long HEALTH_INTERVAL_MS = 2000L;

    private static EqService instance;

    private EqEngine engine;
    private final Map<Integer, EqEngine> sessionEngines = new HashMap<>();
    private EqConfig config;
    private AudioManager audioManager;
    private Handler handler;
    private boolean pausedForCall;

    public class LocalBinder extends Binder {
        public EqService service() {
            return EqService.this;
        }
    }

    private final IBinder binder = new LocalBinder();

    public static EqService get() {
        return instance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        handler = new Handler(Looper.getMainLooper());
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        config = EqConfig.load(this);
        engine = new EqEngine();

        createChannel();
        startForeground(NOTIFICATION_ID, buildNotification());
        audioManager.registerAudioDeviceCallback(deviceCallback, handler);
        registerSessionReceiver();

        rebuild();
        handler.postDelayed(healthCheck, HEALTH_INTERVAL_MS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        config = EqConfig.load(this);
        // onCreate 已经挂过一次；这里只补"服务被系统拉起但引擎没挂上"的情况
        if (config.enabled && !engine.isAttached()) {
            rebuild();
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        try {
            audioManager.unregisterAudioDeviceCallback(deviceCallback);
        } catch (Throwable ignored) {
        }
        try {
            unregisterReceiver(sessionReceiver);
        } catch (Throwable ignored) {
        }
        if (engine != null) {
            engine.release();
        }
        for (EqEngine e : sessionEngines.values()) {
            e.release();
        }
        sessionEngines.clear();
        instance = null;
        super.onDestroy();
    }

    // ─── 对 UI 的入口 ──────────────────────────────────────────

    public EqConfig config() {
        return config;
    }

    public EqEngine engine() {
        return engine;
    }

    /** UI 每改一个参数都走这里：先落盘，再交给引擎，最后刷新通知。 */
    public void apply(EqConfig cfg) {
        config = cfg;
        config.fix().save(this);
        if (!pausedForCall) {
            if (config.enabled && !engine.isAttached()) {
                attachSession0();
            } else {
                engine.apply(config);
            }
            for (EqEngine e : sessionEngines.values()) {
                e.apply(config);
            }
            // 刚 apply 过，只有路由状态真的变了才需要在仲裁里再写一次
            updateArbitration(false);
        }
        updateNotification();
    }

    public void setEnabled(boolean on) {
        config.enabled = on;
        config.save(this);
        Log.i(TAG, "setEnabled " + on + " call=" + isInCall()
                + " attached=" + engine.isAttached());
        if (on) {
            pausedForCall = isInCall();
            if (!pausedForCall) {
                // 已经挂着就别重建：重建会重新占用 effect 链，正是之前失败的回退路径
                if (engine.isAttached()) {
                    engine.apply(config);
                } else {
                    attachSession0();
                }
                for (EqEngine e : sessionEngines.values()) {
                    e.apply(config);
                }
            }
        } else {
            engine.pause();
            for (EqEngine e : sessionEngines.values()) {
                e.pause();
            }
        }
        if (on && !pausedForCall) {
            // 开启瞬间输出设备可能已经变了，重新做一次二选一
            updateArbitration(true);
        }
        updateNotification();
    }

    public void rebuild() {
        if (!config.enabled) {
            return;
        }
        pausedForCall = isInCall();
        if (pausedForCall) {
            return;
        }
        attachSession0();
        updateArbitration(true);
        updateNotification();
    }

    /**
     * attach 之后 200ms 再补一次 apply：部分 ROM 在 effect 刚创建时会把第一次
     * setPreEqAllChannelsTo 丢掉，表现就是「刚启用没效果，动一下设置才活」。
     */
    private void attachSession0() {
        engine.attach(EqEngine.SESSION_GLOBAL, config);
        handler.removeCallbacks(reapplyRunnable);
        handler.postDelayed(reapplyRunnable, 200L);
    }

    private final Runnable reapplyRunnable = () -> {
        if (config.enabled && !pausedForCall && engine.isAttached()) {
            // 走仲裁：外部输出且 per-session 在场时，session 0 仍然要让开
            updateArbitration(true);
        }
    };

    // ─── per-session ──────────────────────────────────────────

    private final BroadcastReceiver sessionReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int id = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1);
            if (id <= 0) {
                return;
            }
            String action = intent.getAction();
            if (AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION.equals(action)) {
                attachSessionEngine(id);
            } else if (AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION.equals(action)) {
                detachSessionEngine(id);
            }
        }
    };

    private void registerSessionReceiver() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION);
        filter.addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION);
        // 这个广播由系统发出，payload 只有一个 session id，没有敏感数据
        ContextCompat.registerReceiver(this, sessionReceiver, filter,
                ContextCompat.RECEIVER_EXPORTED);
    }

    private void attachSessionEngine(int sessionId) {
        if (sessionEngines.containsKey(sessionId) || !config.enabled || pausedForCall) {
            return;
        }
        EqEngine e = new EqEngine();
        if (e.attach(sessionId, config)) {
            sessionEngines.put(sessionId, e);
            Log.i(TAG, "per-session attach " + sessionId + " (" + sessionEngines.size() + ")");
            updateArbitration(true);
            updateNotification();
        } else {
            e.release();
        }
    }

    private void detachSessionEngine(int sessionId) {
        EqEngine e = sessionEngines.remove(sessionId);
        if (e != null) {
            e.release();
            Log.i(TAG, "per-session detach " + sessionId + " (" + sessionEngines.size() + ")");
            updateArbitration(true);
            updateNotification();
        }
    }

    /**
     * 蓝牙 / USB 输出时 per-session 接管，Session 0 让开；其余时候反过来。
     * 两边同时开会把同一路声音 EQ 两次，所以这里只能是二选一。
     */
    private boolean lastUseSessions;

    /**
     * @param force 配置变了要重写曲线；只是健康检查来问一声时，路由状态没变就别碰 ——
     *              每 2 秒全量重写 97 段会让音频一直有细微的重建抖动
     */
    private void updateArbitration(boolean force) {
        boolean useSessions = config.enabled && !pausedForCall
                && externalOutput() && !sessionEngines.isEmpty();
        if (!force && useSessions == lastUseSessions) {
            return;
        }
        lastUseSessions = useSessions;
        if (useSessions) {
            engine.pause();
            for (EqEngine e : sessionEngines.values()) {
                e.apply(config);
            }
        } else {
            for (EqEngine e : sessionEngines.values()) {
                e.pause();
            }
            if (config.enabled && !pausedForCall) {
                engine.apply(config);
            }
        }
    }

    /**
     * 只有真正绕过本地 output mix 的通路才需要 per-session。
     * USB-C 耳机虽然挂在 USB 上，但它是本地输出，Session 0 能覆盖 ——
     * 把它算成 external 会让 session 0 被 pause，效果反而没了。
     */
    private boolean externalOutput() {
        for (AudioDeviceInfo d : audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int type = d.getType();
            if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                    || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    || type == AudioDeviceInfo.TYPE_BLE_HEADSET
                    || type == AudioDeviceInfo.TYPE_HEARING_AID) {
                return true;
            }
        }
        return false;
    }

    // ─── 健康检查 ──────────────────────────────────────────────

    private final Runnable healthCheck = new Runnable() {
        @Override
        public void run() {
            try {
                if (config.enabled) {
                    boolean call = isInCall();
                    if (call != pausedForCall) {
                        pausedForCall = call;
                        if (call) {
                            engine.pause();
                            for (EqEngine e : sessionEngines.values()) {
                                e.pause();
                            }
                        } else {
                            engine.attach(EqEngine.SESSION_GLOBAL, config);
                            for (EqEngine e : sessionEngines.values()) {
                                e.apply(config);
                            }
                        }
                        updateNotification();
                    }

                    // 播放器退出后 session effect 会失效，清掉再从 OPEN 广播重建
                    Iterator<Map.Entry<Integer, EqEngine>> it = sessionEngines.entrySet().iterator();
                    while (it.hasNext()) {
                        EqEngine e = it.next().getValue();
                        if (!e.isReachable()) {
                            e.release();
                            it.remove();
                        }
                    }

                    // 只用 binder 可达性判断，不拿 getEnabled() 当判据 —— 这台 ROM 上
                    // DynamicsProcessing 的 getEnabled() 读回 false，但 setEnabled 返回 0、
                    // 效果实际生效；用它判健康会导致每 2 秒重建一次，声音跟着断
                    if (!pausedForCall && !externalOutput()
                            && (!engine.isAttached() || !engine.isReachable())) {
                        Log.i(TAG, "rebuild session 0: attached=" + engine.isAttached()
                                + " reachable=" + engine.isReachable());
                        engine.attach(EqEngine.SESSION_GLOBAL, config);
                    }
                    // 健康检查只在路由状态真变了时才重写曲线
                    updateArbitration(false);
                }
            } catch (Throwable t) {
                Log.w(TAG, "health check failed", t);
            }
            handler.postDelayed(this, HEALTH_INTERVAL_MS);
        }
    };

    private boolean isInCall() {
        int mode = audioManager.getMode();
        return mode == AudioManager.MODE_IN_CALL
                || mode == AudioManager.MODE_IN_COMMUNICATION
                || mode == AudioManager.MODE_RINGTONE;
    }

    private final AudioDeviceCallback deviceCallback = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
            rebuild();
            updateArbitration(true);
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
            rebuild();
            updateArbitration(true);
        }
    };

    // ─── 通知 ──────────────────────────────────────────────────

    private void createChannel() {
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "系统音效", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("RocoEQ 运行状态");
        channel.setSound(null, null);
        channel.enableVibration(false);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        String title = config != null && config.enabled ? "RocoEQ 运行中" : "RocoEQ 已关闭";
        String text = config != null && config.enabled
                ? engine != null ? engine.statusText() : "正在连接"
                : "点按打开控制台";

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_dsp_graphic_eq)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .setSilent(true)
                .build();
    }

    private void updateNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.notify(NOTIFICATION_ID, buildNotification());
    }
}
