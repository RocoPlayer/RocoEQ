# RocoEQ

**A system-wide EQ for Android that works without root, Shizuku, or screen-capture permission.**
It hooks Android's global output effects (Session 0) and processes every app's audio.

- Graphic EQ — 10 bands, each a PEAK filter (Q = 1.41)
- Parametric EQ — up to 64 bands, PEAK / shelf / pass / notch
- 5-band tone — low / low-mid / mid / high-mid / high (70 Hz – 10 kHz)
- System effects — bass boost, virtualizer, loudness, limiter
- Each EQ layer has its own switch; layers are summed, not mutually exclusive
- Android 9 (API 28)+, no network permission, no ads, no telemetry

RocoEQ 是 Android 系统级均衡器：图形 EQ、参数 EQ、5段高低音三套独立开关，外加低音增强、环绕、响度与限幅。无需 root、Shizuku 或录屏授权，直接挂在 Android 全局输出效果器上。

挂在 Android 全局输出混音（Session 0）上的系统级均衡器。**不需要 root，也不需要 Shizuku** ——
只声明普通权限 `MODIFY_AUDIO_SETTINGS`。

支持 **Android 9（API 28）及以上**；最低版本由 `DynamicsProcessing`（API 28 引入）决定。

界面沿用 RocoDSP 的设计令牌：紫→品红品牌渐变、1dp 发丝描边卡片、18dp 圆角、等宽数值。
边到边适配与 RocoDSP 同一套：`EdgeToEdge` + `WindowInsetsUtils`，把 systemBars 和
displayCutout 的内缩累加到根布局 padding，状态栏/导航栏/刘海都不会压到内容。

## 截图

| 图形均衡 | 参数均衡 |
|---|---|
| ![图形均衡](docs/screenshots/graphic.png) | ![参数均衡](docs/screenshots/parametric.png) |

| 5 段高低音 | 系统效果器 |
|---|---|
| ![5 段高低音](docs/screenshots/five_band.png) | ![系统效果器](docs/screenshots/effects.png) |

<p align="center">
  <img src="docs/screenshots/about.png" width="320" alt="关于" />
</p>

## 功能

- **图形均衡器**：10 个控制点（31Hz–16kHz），范围 **±15dB**，拖动调增益、长按归零，前级 ±15dB，5 个预设。
  每个控制点对应一个 **PEAK 滤波器（Q=1.41，约一个倍频程带宽）**，10 段合成后采样到引擎频段；
  旧的对数插值实现保留在 `EqConfig.GRAPHIC_AS_PEAKS` 开关后面，改一行即可切回。
- **图形与参数始终叠加生效**：两套曲线串联，调其中一套不会让另一套失效；参数页曲线显示的是叠加后的整体响应。
- **参数均衡器**：
  - 最多 **64 段**，类型下拉选择峰值 / 低架 / 高架 / 低通 / 高通 / 陷波；
  - 频率 20Hz–20kHz、增益 **±30dB**、Q **0.1–30**（频率和 Q 走对数映射）；
  - 三个旋钮沿用 RocoDSP 的 `KnobView`：弧上旋转、单击悬浮精调、**双击复位**
    （频率→1kHz、增益→0、Q→0.707）、长按输入数值；
  - 曲线可拖点，低通 / 高通 / 陷波时增益旋钮自动置灰；
  - 参数页有「重置」：确认后清空所有段，回到一段 1kHz / 0dB。
- **5 段高低音**：低音 / 中低 / 中音 / 中高 / 高音五个 PEAK（70/350/1.25k/3k/10k），
  每段有独立的 Q，默认 **1.3 + i×0.2**（1.3 / 1.5 / 1.7 / 1.9 / 2.1，取自 RocoPlayerV3
  的 `FiveBandEffect.setSampleRate()`），±30dB，界面为 2-2-1 大旋钮 + 顶部响应曲线。
- **三套 EQ 各自独立开关**：图形 / 参数 / 5 段互不影响，可以只开其中一套，也可以叠加。
- **系统效果器**：BassBoost、Virtualizer、LoudnessEnhancer，以及 DynamicsProcessing 的
  **97 段** pre-EQ + -1.5dBFS 限幅。开关和数值独立：滑块拉到 0 只是强度为 0，不会替用户关开关。
- 顶部「重置」图标：图形 10 段、参数段、前级、所有系统效果器一起回到默认，
  总开关保持不变（避免按一下突然没声音）。
- 状态栏显示当前模式与实际段数（参数模式为参数段数），删除/新增后立即刷新。
- 右上角「关于」弹框：简介、官网 <https://www.rocoplayer.com>（可跳转）、
  QQ 交流群 160825679（可一键复制）、版本号。
- **per-session**：蓝牙 / USB 输出不经过本地 output mix，此时改挂播放器
  `OPEN_AUDIO_EFFECT_CONTROL_SESSION` announce 出来的 session effect；两条路互斥，不会 EQ 两次。
- 配置持久化，进程重启后自动恢复并重新挂载。
- 前台服务 + 2 秒健康检查：设备变化、控制权丢失、通话结束都会重建。

## License

[Apache License 2.0](LICENSE)

## 构建

```bash
./gradlew :app:assembleDebug
# 产物：app/build/outputs/apk/debug/RocoEQ-v0.1.0-build-1.apk
```

依赖走华为云 / 腾讯云镜像；阿里云镜像在 JDK 21 上会间歇性 TLS 握手失败。

## 实现要点

| 文件 | 职责 |
|---|---|
| `core/EqConfig.java` | 参数模型、RBJ biquad 频响、曲线采样、Gson 存档 |
| `core/EqEngine.java` | 一组系统 effect；频段数 97→61→31→15→10→5 自适应 |
| `service/EqService.java` | 前台服务、设备回调、通话暂停、健康检查、per-session 仲裁 |
| `component/KnobView.java` | 旋钮（来自 RocoDSP） |
| `component/EqCurveView.java` | 图形 EQ 曲线与拖点 |
| `component/ParametricCurveView.java` | 参数 EQ 曲线与拖点 |
| `ui/*Fragment.java` | 三个页签 |

图形 EQ 和参数 EQ 共用同一组 97 个底层频段：图形模式按 10 个控制点做对数插值，
参数模式把各段 biquad 的合成响应采样到频段中心；每个频段区间取中心 + 两端共 3 点，
保留绝对偏差最大的值，避免 Q=30 的窄峰落在采样点之间被低估。

## 真机踩过的坑

- **启动崩溃**：`commitNow()` 后立刻 `tab.select()`，Fragment 的 view 还没建，
  `refresh()` 里 activity/b 为 null。已加 `getView() != null` 和空判断。
- **Slider stepSize**：Material Slider 要求 value 是 stepSize 的整数倍，曲线拖出的
  任意浮点直接 `setValue` 会抛；所有回灌前先对齐。
- **旋钮在 ScrollView 里**：不在 ACTION_DOWN 抢手势，悬浮精调的上下拖动会被父级当滚动。
- **健康判据**：这台 ROM 上 `DynamicsProcessing.getEnabled()` 读回 false，但
  `setEnabled()` 返回 0、flinger 里实际是 Enabled。用它判健康会每 2 秒重建一次；
  改成 `isReachable()`（binder 可达）判断。

## 已知限制

- Session 0 覆盖本地输出（含 3.5 耳机和 USB-C 耳机）；只有蓝牙 / BLE / 助听器这类真正
  绕过本地 output mix 的通路才走 per-session，且依赖播放器 announce session。
- 某些输出（如部分 USB-C 耳机）上 BassBoost / Virtualizer / LoudnessEnhancer 创建失败，
  对应卡片会显示「当前设备不支持」；核心 EQ 与限幅不受影响。这三个效果器是**按需创建**
  的，不打开就不会占用 effect 链。
- 混响（PresetReverb / EnvironmentalReverb）是 aux 效果，必须由 AudioTrack 发 send，
  挂不到 Session 0，所以没有放进效果页。
- 通话 / 铃声期间整体让开，结束后自动恢复。
