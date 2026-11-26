# WLED Grabber 系统架构图集

> 关联技术规范：[WLED Grabber 技术架构](../architecture.md) · [性能监控技术方案](../performance-monitor.md) · [品牌与图标规范](../app-icon/brand-guide.md)
> 梳理来源：`floorplan/architecture.json`（含最近增补的 `common/performance` 进程性能监控模块）与源码主线 `HEAD`。

本目录存放当前系统架构的三张可视化示意图，统一采用浅色冰蓝—薄荷绿渐变与毛玻璃卡片风格，分别从**全景能力**、**三模块分层**与**核心流程/执行域**三个视角呈现 WLED Grabber 的完整设计。

---

## 1. 系统架构全景图

![WLED Grabber 系统架构全景图](system-architecture.jpg)

- **左侧 · 双端交互与配置（`tv` / `mobile` + `common.config`）**：电视端提供遥控器引导校准、实时布局编辑器、观影场景切换与分步设置；手机端提供完整设置表单、主界面开关与快捷设置磁贴。所有配置统一经 `ConfigRepository` / `ConfigValidator` 原子校验并发布不可变 `ValidatedConfig` 快照。
- **中部 · 共享核心引擎（`common`）**：零云端、纯局域网直连。经 Android `MediaProjection` 取得屏幕画面，由 `ClassicLedLayout` / `CompiledLayout` 与 `LedColorSampler` 完成四边精确整数取色及 RGBW 合成，经三帧 `FrameLease` 池（producer / pending / inFlight 各 ≤1，latest-wins）移交给全应用唯一写出口 `LedStreamer`。
- **右侧 · WLED 实时直连（`common.network` → `WLED`）**：通过 NSD（`_wled._tcp.`）与有界局域网 HTTP 扫描发现控制器，经 `WledSession` / `DeviceReadiness` 做就绪与独占模式（`CAPTURE` / `TEST`）仲裁；数据面走 UDP（DRGB/DNRGB 默认 `21324`，RGBW 必选 DDP `4048`），控制面经 HTTP 负责首帧前开灯与停止关灯读回。

---

## 2. 模块分层架构图

![WLED Grabber 模块分层架构图](module-architecture.jpg)

对应 Gradle 三模块与 `/floorplan` 节点拓扑（注：`tests` 与 `scripts` 从外部验证三模块，运行时不参与生产依赖）：

| 层级 | 模块 / 节点 | 核心职责 |
|---|---|---|
| **宿主界面层** | `tv`（`tv.home` / `tv.setup` / `tv.settings`） | 遥控器引导校准、实时布局编辑与逐边点亮校验、观影场景切换、设置 hub 与 24h 性能曲线页 |
| **宿主界面层** | `mobile` | 原生设置表单、主界面开关、下拉快捷设置磁贴与共享布局预览宿主 |
| **共享核心层** | `common.service` / `common.capture` | `WledScreenService` 前台采集服务、三帧缓冲池、`LedStreamer` 唯一写出口与测试图案控制器 |
| **共享核心层** | `common.led`（`layout` / `sampling`） | Classic 四边布局与物理映射、整数矩形平均/逐行前缀和、RGBW 转换与 `CalibrationSolver` |
| **共享核心层** | `common.startup` | `StartCaptureActivity`、`BootActivity`、`StartupPolicy`、`BootProbeRetry` 与防重入 hold |
| **共享核心层** | `common.network`（`discovery` / `send` / `session`） | NSD + 有界扫描、`WledUdpTransport` / `WledPacketizer`、`WledHttpClient` 与会话仲裁 |
| **共享核心层** | `common.config` / `common.views` / `common.scenes` | 配置唯一原子仓库、共享 `LedLayoutPreviewView`、影院/游戏/夜间观影场景状态与存储 |
| **共享核心层** | `common.performance`（增量） | 独立 `perf-monitor` 后台线程每 60s 采样进程 CPU/内存、每 5 分钟原子落盘（不进帧路径） |
| **外部接口** | `Android 屏幕投影` / `WLED 灯带控制器` | 系统 `MediaProjection`（一次授权一次会话）；单台局域网 WLED 控制器（首套 ESP32 + 274 颗 WS2815） |
| **质量门禁** | `tests` / `scripts` | JVM 单元测试、设备仪器化测试、共享测试素材与打包/质检脚本 |

---

## 3. 核心流程与执行域流转图

![WLED Grabber 核心流程与执行域流转图](core-flows.jpg)

对应 `/floorplan` 三条核心业务流程与 `architecture.md` §6.1 执行域隔离：

1. **01 从屏幕到灯带（`capture`）**：双端/磁贴/通知触发开始 → `StartCaptureActivity` 逐项确认寻址并即时 HTTP 探测 → 申请系统录屏授权 → `WledScreenService` 建虚拟屏并在采集线程按 `CompiledLayout` 精确取色 → 三帧池 latest-wins 入队 `LedStreamer` → 首帧前开灯并经 UDP（DNRGB/DDP）实时点亮灯珠。
2. **02 受控自动启动（`autostart`）**：开机广播、打开 TV 应用、屏幕唤醒或首次设置完成走统一 `StartupPolicy` 门禁（偏好开启、首次设置完成、未手动停止、API 29 五项授权、进程内 hold 防重入）→ 开机探测最多重试 3 次 → 身份匹配后申请**全新**录屏授权建立新会话（绝不复用旧 token；不满足则仅保留提醒通知）。
3. **03 确定性停止关灯（`stop`）**：按钮、通知、息屏、授权撤销或异常统一进入停止屏障 → 封闭当前 epoch 新帧并丢弃待发帧 → 由同一写出口尽力发一帧全黑 → `POST /json/state`（`on:false, live:false, tt:0`）并在 3 秒预算内读回 `/json/state.on` 与 `/json/info.live` → 明确记录 `CONFIRMED` 或在界面提示 `UNCONFIRMED`（设备关灯未确认）。
4. **四执行域隔离**：
   - **主线程**：Activity、系统授权结果、前台化与 UI 状态（禁止 DNS/HTTP/扫描/UDP）。
   - **采集线程（capture `HandlerThread`）**：`Image` 获取/关闭、尺寸变更重编译布局与逐灯取色。
   - **发送与控制域**：单条 `sender` 线程独占 UDP 写出 + 有界控制面 executor 串行化 HTTP 状态变更（扫描 ≤4 并发，与发送完全隔离）。
   - **后台监控线程（`perf-monitor`）**：TV 进程存活期每 60s 低频采样 CPU/内存并每 5 分钟原子落盘，与采集/发送路径零共享。

---

## 产物清单

| 文件 | 分辨率 | 用途 |
|---|---|---|
| [system-architecture.jpg](system-architecture.jpg) | 1376×768 | 系统架构全景图（能力概览与端到端直连链路） |
| [module-architecture.jpg](module-architecture.jpg) | 1376×768 | Gradle 三模块与 `/floorplan` 子模块分层拓扑图 |
| [core-flows.jpg](core-flows.jpg) | 1376×768 | 三条核心业务流程与四执行域隔离流转图 |
