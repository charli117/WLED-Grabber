# 性能监控页验证证据（2026-11-26）

> 关联设计：[性能监控技术方案](../../../../../design/performance-monitor.md)。本目录保留上线参考用的压测/验证原始数据；结论与复跑方法见下。

## 环境

- 模拟器 `wled-tv-api34`（API 34，1920×1080 dpi320，swiftshader_indirect GPU，production build 不可 adb root）。
- 工具链：AGP 8.7.2 / Gradle 8.9 / JDK 17（`.toolchains/jdk-17.0.21+9`）。
- 测试设备状态注入（等价用户操作，清应用数据可还原）：`startup_setup.xml` 的 `completed_v1=true`（跳过首启门禁）；`files/performance/history.json` 注入 24h 合成历史。

## 结论矩阵

| 门 | 结果 | 证据 |
|---|---|---|
| JVM 单测（performance 包 4 类 30 例） | 全绿 | `jvm/TEST-*.xml` |
| 设备测试 `TvPerformanceSettingsTest`（3 用例） | 6 轮 × 3 用例全绿 | `device/final-run-1..6.txt` |
| QA-1 全量回归（三模块 JVM+lint+debug/release+doc links+legacy 审计） | 通过 | `qa1-local-regression.log` |
| 文档链接 | 34 文件 366 链接 0 错误 | 同上日志末尾 |
| 视觉核对 | 通过 | `device/performance-page-24h.png`、`device/hub-entry-above-about.png` |
| 图谱复核 detect_changes | risk low、无执行流破坏 | 会话记录（提交前复跑） |

## 视觉证据说明

- 页面图：内存橙线 / CPU 浅灰蓝线，24h 窗口、6h 刻度；~11:47 处 30 分钟断线（合成进程死亡间隙）诚实断开；右缘孤立点为实时样本（与种子尾间隔 >180s 正确分段）；实时行 `CPU 25.5% · Memory 47 MB` 为真实 PSS/计数器读数。
- hub 图：性能行（含描述）位于关于正上方；BACK 从页面返回 hub 原页。

## 种子数据

- `seed/history-24h.json`：1412 点（1441 减 29 分钟间隙）、24h 跨度、内存 202–328MB、CPU 0–42.7%、间隙后首样本 CPU 缺失（NaN）。
- `seed/generate-seed.py`：生成器（`python3 -I generate-seed.py > history.json`）。
- 注入：`adb shell "run-as com.abrenoch.wledgrabber sh -c 'cat > files/performance/history.json'" < history.json` 后 force-stop 重启应用。注意 monitor 每 5 分钟落盘会以内存历史覆写该文件。

## flaky 根因与测试演进（上线参考重点）

基线 `TvAboutSettingsTest` 在同环境 1/3 轮 flaky（`device/baseline-about-run-*.txt`）——**先前存在的框架/环境问题，非本功能引入**。探针与失败捕获确认的 Leanback GuidedStep 约束：

1. 实为 D-pad-only：触摸不滚动列表、不点击行（tap 仅移焦点）。
2. 先 click 行会建立 EditText input connection，IME 吞方向键。
3. 初始焦点 pane 不定（行列表 / 按钮 pane / 无焦点），按钮 pane 内 DOWN 不滚动行列表。
4. `GridLayoutManager.onInterceptFocusSearch` 在列表滚动回收期间抛 `IllegalArgumentException`（`device/leanback-focus-search-crash-capture.txt`）。
5. BACK finish 任务根活动触发 espresso `NoActivityResumedException`；非 Activity context 启动需 NEW_TASK，同 affinity 复用 hub 任务可解。

演进日志：`settle700-*` → `budget2x-*` → `touch-*` → `anchor-*` → `split-*` → `hub-*` → `final-*`。最终自动断言只覆盖确定性契约（入口位置、编辑模式隐藏、页面实时行与 BACK 回 hub）；**真遥控激活路径人工验证**：`tools/navigate-to-performance.py`（MainActivity → 扫描页 MANUAL SETUP → hub → DOWN 滚动 → tap 聚焦性能行 → DPAD_CENTER 打开；BACK 回 hub）。

## 监控开销预算（设计 §8 实测口径）

- 历史采样 60s 一次（计数器读取 + `Debug.getMemoryInfo`，后台 HandlerThread，毫秒级）；每 5 样本落盘一次（≈60KB JSON）。
- 实时 1s 读取仅页面 resumed 期间，onPause 即停。
- 1440 样本内存数十 KB；不进采集帧路径，无每帧分配。
- 本轮未做长时间真机压测；上线前建议按架构 §11 在 Sony 目标机复测采样开销与 24h 落盘磨损。

## 复跑命令

```sh
export JAVA_HOME="$PWD/.toolchains/jdk-17.0.21+9/Contents/Home"
./gradlew :common:testDebugUnitTest --tests "com.abrenoch.wledgrabber.common.performance.*"
./gradlew :tv:assembleDebug :tv:assembleDebugAndroidTest
adb install -r tv/build/outputs/apk/debug/tv-debug.apk
adb install -r tv/build/outputs/apk/androidTest/debug/tv-debug-androidTest.apk
adb shell am instrument -w -e class com.abrenoch.wledgrabber.tv.TvPerformanceSettingsTest \
  com.abrenoch.wledgrabber.test/androidx.test.runner.AndroidJUnitRunner
bash scripts/qa/local-regression.sh
```

## 遗留（不在本变更集修）

- `BootActivity.onDestroy` 无条件释放进程级 AutomaticStart hold（配置变更重建可致双授权流程）——review 发现，先前存在，同模式亦见 `StartCaptureActivity`；建议后续加所有权 token 或 `isChangingConfigurations()` 守卫。
- `TvAboutSettingsTest` 焦点 walk flaky（上述根因 1–4）。