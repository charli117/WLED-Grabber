# 性能监控技术方案

> 关联：[技术架构](architecture.md) §6.1 执行域、§9.1 设置 hub。本文是性能监控模块的唯一技术规范；实现按 TDD 逐接缝推进。

## 1. 目标与范围

TV 设置 hub 在「关于」上方增加「性能」入口，打开全屏性能页：最近 24 小时本应用进程的内存与 CPU 占用曲线，以及当前实时值。

- 仅 TV：手机版无关于/性能入口，不启动监控。共享核心置 common，便于日后复用。
- 不做：系统级指标、逐线程分解、云端上传、新图表依赖（自绘 Canvas，复用现有配色）。

## 2. 模块边界

| 组件 | 位置 | 职责 |
|---|---|---|
| `PerformanceSample` | common/performance，纯 Java | 单次观测：墙钟时间戳、CPU%（NaN=未知）、内存 KB |
| `PerformanceHistory` | common/performance，纯 Java | 24h 有界缓冲：追加、按墙钟裁剪、快照、版本号 |
| `PerformanceMath` | common/performance，纯 Java | CPU% 增量公式（钳制 0–100，非法增量→NaN） |
| `PerformanceChart` | common/performance，纯 Java | 曲线分段（断线/NaN）、内存轴取整 |
| `PerformanceHistoryStore` | common/performance，java.io + org.json | JSON 落盘/恢复：原子写、损坏容忍、加载裁剪 |
| `PerformanceMonitor` | common/performance，Android 适配 | 单 HandlerThread 采样调度、持久化、实时读取 |
| `PerformanceChartView` | tv/views | Canvas 渲染，消费纯逻辑分段/轴结果，不重复计算 |
| `PerformanceActivity` | tv/activities | 页面宿主：LocaleHelper、生命周期、1s 实时刷新 |
| `WledConnectionStepFragment` | tv/fragments/settings | hub 入口（纯增量 GuidedAction） |
| `TvWledGrabberApp` | tv | 进程存活期启动点（纯增量一行） |

纯逻辑优先纯 Java、JVM 可测；仅 Monitor/View/Activity 依赖 Android（架构 §2.3）。

## 3. 指标口径

- **内存**：`Debug.MemoryInfo.getTotalPss()`（KB），与 Android Studio Memory Profiler 的 Total 同口径；显示 MB。
- **CPU**：`Process.getElapsedCpuTime()` 增量(ms) ÷ `SystemClock.elapsedRealtime()` 增量(ms) ÷ `availableProcessors()` × 100，即占整机容量百分比（0–100，钳制）。首个样本无前值 → NaN：曲线断线、实时行显示「—」。
- **时间戳**：样本用 `System.currentTimeMillis()`（跨进程持久化）；进程内增量用 `elapsedRealtime`，不受墙钟跳变影响。

## 4. 采样、保留与持久化

- 启动：`TvWledGrabberApp.onCreate` → `PerformanceMonitor.start()`（幂等）。进程存活即采样，含仅采集服务运行期间；进程死亡即无数据，曲线诚实断线，不伪造。
- 线程：一条 `HandlerThread("perf-monitor", THREAD_PRIORITY_BACKGROUND)`，低频、不进帧路径；主线程不做 I/O（架构 §6.1）。
- 节奏：启动立即首采（内存有效、CPU NaN），此后每 60s；24h = 1440 点。
- 保留：追加时按墙钟裁剪，保留 `[now-24h, now]`；时钟回拨产生的陈旧样本（早于最新）丢弃。prune 实际删除样本时递增 version（UI 重绘信号不丢）。
- 落盘：`filesDir/performance/history.json`，每 5 个样本（5 分钟）tmp+rename 原子写；进程被杀最多丢 5 分钟。加载缺失/损坏 → 空历史（遥测仅展示，fail-open；区别于配置的 fail-closed）。加载校验 `v==1`，非有限 CPU（Infinity）降为 NaN，避免毒化后续落盘；rename 失败回退 delete+rename（仅 Windows 路径，POSIX 保持原子）。
- 格式：`{"v":1,"samples":[{"t":ms,"c":percent|null,"m":kb},...]}`。

## 5. 图表呈现

- 窗口固定 `[now-24h, now]`；x 轴 5 刻度（24/18/12/6/0 小时前，HH:mm）。
- 内存 y 轴：窗口最大值向上取整到 100MB 倍数，最小 100MB；CPU y 轴固定 0–100%。
- 分段：时间间隙 > 180s（3× 采样间隔）断线；CPU 另跳过 NaN 点。分段与轴计算在 `PerformanceChart`，JVM 测试。
- 聚合：渲染时每段按 ≤720 个时间桶（24h/720=2min）桶内平均，避免 1440 点逐像素描边的珠状锯齿（Grafana maxDataPoints 同款做法）。桶时间戳取桶起点（相对段首样本）：首点不移动、段间间隙只增不减，断线承诺不被聚合破坏；无有效 CPU 的桶保持 NaN。描边 2dp。
- 配色：内存 `#FF5722`（colorAccent）、CPU `#CFD8DC`（colorPrimaryLight）、背景 `#303030`、网格 `#455A64`。TV 10 英尺可读：标题 28sp、实时行 22sp、轴标签 16sp。
- 无数据：显示「暂无历史数据」，不画假曲线。

## 6. 页面与交互

- `PerformanceActivity`（exported=false，`LocaleHelper.wrap`，FragmentActivity，沿用 LayoutSettingsActivity 先例）：标题 + 实时行（1s，仅 resumed 期间）+ 两张曲线（历史版本号变化才重绘）。
- 实时读取经 Monitor 后台线程（与历史采样同一读取路径，DRY），主线程回调；实时 CPU 用独立 prev 状态，不偷历史增量。未知值（CPU NaN、内存哨兵 <0）统一显示「—」，不虚构 0。
- 曲线 x 映射钳制在绘图区内（最旧保留样本可早于绘制时刻窗口至多一个采样间隔）。
- 入口：hub `!editMode` 时在 About 上方加 GuidedAction（id 1014）；连接编辑页不显示（与 About 同规则）。
- 返回键退出页面回到原行；页面只读，无焦点控件。
- 字符串：`values`（EN）+ `values-zh-rCN`；其余语言按现有增量约定回退 EN。

## 7. 测试接缝（已与用户确认）

1. 纯逻辑 JVM：`PerformanceHistoryTest` / `PerformanceMathTest` / `PerformanceChartTest` —— 保留裁剪、公式边界、断线分段、轴取整。
2. 持久化 JVM：`PerformanceHistoryStoreTest`（临时文件）—— 往返、损坏/缺失容忍、加载裁剪、原子写。
3. TV 仪器化（wled-tv-api34 模拟器）：`TvPerformanceSettingsTest` —— 入口位于关于上方、编辑模式隐藏、页面契约（同 uid 直启 → 实时行达到百分比 → BACK finish）。
4. 真遥控路径人工验证（adb 键事件，证据归档）：D-pad 聚焦性能行 + CENTER 打开、BACK 回原行、截图核对。Leanback GuidedStep 实为 D-pad-only（触摸不滚动不点击），折叠区下行的焦点 walk 在该 hub 上不可确定性自动化（基线 `TvAboutSettingsTest` 同病 1/3 flaky，先前存在），故遥控激活不纳入自动断言。

Monitor 线程/调度适配层不做 JVM 单测（依赖 Android），由接缝 3 间接覆盖。

仪器化环境约束（探针证据，归档于 verification 目录）：Leanback GuidedStep 实为 D-pad-only（触摸不滚动、不点击，tap 仅移焦点）；先 click 行会建立 EditText input connection，IME 吞方向键；初始焦点 pane 不定（行列表/按钮 pane/无焦点）；`GridLayoutManager.onInterceptFocusSearch` 在列表滚动回收期间抛 `IllegalArgumentException`。故自动断言只覆盖确定性契约，遥控路径人工验证。基线 `TvAboutSettingsTest` 存在同类 flaky（归档基线日志 1/3 败），属框架/环境先前存在问题，不在本模块修。

## 8. 性能预算

- 每 60s 一次计数器读取 + `Debug.getMemoryInfo`（毫秒级，后台线程）；页面可见时 1s 实时读取，退出即停。
- 1440 样本 ≈ 数十 KB 内存；JSON ≈ 60KB。不进采集路径，无每帧分配（架构 §11）。