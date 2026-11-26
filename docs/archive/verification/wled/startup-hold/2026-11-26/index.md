# 自动启动 hold 所有权修复验证证据（2026-11-26）

> 修复 commit `b198cc5`（🐛 fix(startup): 自动启动门禁 hold 按所有权释放），已快进合入 main。
> 缺陷来源：性能页交付时的独立 code-review 发现（先前存在）：BootActivity/StartCaptureActivity
> onDestroy 无条件释放进程级 AutomaticStart hold，配置变更重建或迟到 finish 可致双授权流程/误清新 hold。

## 方案摘要

- 纯 Java `AttemptHold`（所有权 id + 注入 Clock）：仅当前持有者 release 清门禁；0/未知 id 空操作。
- `AutomaticStart.request()` 先持有→id 随 intent 下发→启动被拒按 id 释放。
- 两门禁 Activity 仅 `!isChangingConfigurations()` 时按 id 释放；重建经 intent/Bundle 继承 id，
  `onNewIntent` 采纳更新尝试 id。设计契约同步于 architecture.md §6.2.2。

## 验证矩阵

| 门 | 结果 | 证据 |
|---|---|---|
| AttemptHoldTest（JVM，fake clock） | 6/6 绿（独立复跑） | worktree 会话记录 |
| 全量 JVM（common 299 / tv 1 / mobile 1） | 全绿 | agent 报告 |
| lint common/tv | Error 0 | agent 报告 |
| 启动契约仪器化（AutomaticStartTest + BootActivityStatusInstrumentedTest） | 12/12 绿（wled-tv-api34） | 会话记录 |
| tv 全量仪器化（49 例） | 3 败，全部甄别为环境/先前存在 | `tv-full-regression.log` |
| 甄别：worktree 隔离复跑 3 类 | 22 跑 1 败 | `triage-worktree.txt` |
| 甄别：main（无修复）同 3 类 | 22 跑 1 败，**同测试同 setUp 行同断言** | `triage-main.txt` |

## 甄别结论

- `TvTestPatternSlowNetworkTest.unreachableDeviceStillReachesTerminalUnconfirmed`：setUp:77
  配置保存前置断言失败（errors 为空但 isValid=false），**在无修复的 main APK 上 identical 复现**
  → 先前存在/环境问题（模拟器配置保存前置），非修复回归。
- `TvLayoutEditorTest.openingCalibrationAndBackingOut...`：pressBack 窗口焦点等待超时；
  校准路径与 hold 代码零耦合（调用面仅 TvWledGrabberApp/MainActivity）；隔离复跑转绿 → 套件负载 flaky。
- `TvSetupUiTest.configuredHubHidesAddressing...`：setUp 配置未成立的连锁反应（hub 显示寻址字段）；
  隔离复跑转绿 → 同上。

## 遗留

- SlowNetwork setUp 的配置保存前置失败值得另开排查（main 亦现，与本修复无关）。
- GitNexus 方法级 impact 在索引滞后时为 UNKNOWN，已用穷尽文本搜索补全调用集；合并后索引已刷新。