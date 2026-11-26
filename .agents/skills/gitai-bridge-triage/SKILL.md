---
name: gitai-bridge-triage
description: "git-ai bridge 守护进程'设备离线/守护进程崩溃'根因分类器。读 bridge.log → 分类根因 → 指向已知 fix commit + 嫌疑符号 → 只在无匹配时建议新诊断。用户报'设备离线'/'bridge 崩溃'、贴 git-ai bridge status 输出、或移动端报 'target bridge is offline' 时必读。Triggers: bridge 离线、设备离线、bridge 崩溃、bridge status、守护进程崩溃、target bridge offline、移动端离线、bridge.log、ws_client 断连、No pong、transcript_path refused、spool evicted、symlink、Network is unreachable、nodename。"
---

# Bridge 离线/崩溃 — 根因分类器

## 核心原则:症状是旋转木马,不是单 bug

bridge"设备离线"每次根因都不同(DNS → transcript 超限 → symlink 自拒 → wake 离线 → reset/pong → launchd)。**每次先分类,别从零诊断**。详见 `docs/ops/checks/bridge-daemon-stability.md`(13 项检查手册)与 `docs/fixes/2026-07-05-bridge-daemon-stability-audit.md`。

**关键不变量**:transcript 处理在 listener 线程,WS 心跳在独立线程,**互不阻塞**。1000+ transcript 拒绝告警 ≠ 离线根因,别被误导(见 [[bridge_offline_root_cause]])。

## Step 0:取证(每次第一步)

```bash
git-ai diagnose --health                # bridge 锁 + 进程角色普查（多开误判先看这里）
git-ai bridge status                    # Recent issues 概览
tail -300 ~/.git-ai/bridge/bridge.log   # 看时序,不是看单条
grep -E 'WebSocket read error|No pong|reconnecting|nodename|Network is unreachable|refusing transcript|spool evicted|target bridge|symlink' ~/.git-ai/bridge/bridge.log | tail -50
```

## Step 1:按特征分类(匹配即停)

| 类别 | log 特征 | 已知 fix | 嫌疑符号 | 处置 |
|------|---------|---------|---------|------|
| DNS/网络环境 | `nodename nor servname` / `Network is unreachable` | `235f59f57`(去 DNS_CACHE_TTL 门,fresh DNS 失败总试上次好 IP) | `ws_client.rs::choose_connect_addrs` | 确认 235f59f57 已在运行版本;离线应秒级自愈。属环境性,非 bug |
| transcript 超限 | `refusing transcript_path over 16777216 bytes` | `8ed72c116`(512KB tail-read) | `bridge/ingress.rs` | 确认 tail-read 已落地;长会话末消息不再丢 |
| transcript symlink 自拒 | `refusing transcript_path (symlink)` | **未完全覆盖**(audit §12b,2026-07-05 新发现) | `bridge/ingress.rs` transcript 路径校验 | 真 bug:tail-read 修复未覆盖 symlink 路径,需补 |
| spool 满 | `spool evicted oldest file (spool full at 50 MB)` | spool 容量管理 | bridge spool 模块 | 评估 spool 上限 / 清理策略 |
| wake 离线 | `target bridge for machine … is offline` | `885e6627e` / `ab70cd9fe` / `275a18035`(排队兜底) | `services/ws_hub.rs::wake_queue` / `api/ws.rs::handle_mobile_rpc_call` | 离线时 enqueue,上线 drain;移动端 `ClaudeResumeResult.queued` |
| reset/pong/代理回收 | `Connection reset` / `No pong` / `TLS connection without close_notify` | `97619bb1f` / `5ebf6e9bd`(快重连) | `ws_client.rs` 重连逻辑 | 已容错,~2s 重连属正常 |
| session detection 零会话 | 会话列表空但应有活跃会话 | session 检测逻辑 | `commands/bridge.rs` session 扫描 | 单独排查 session 识别 |
| launchd 自启动 | `Bridge daemon: not running`(状态查询显示未运行) | 非通信架构问题 | macOS launchd plist | 独立排查 launchd 自启动配置,与 bridge 通信链路无关 |

## Step 2:匹配到已知类别

→ 确认对应 fix commit 是否在运行版本(`git log --oneline | grep <commit>` 或看客户端版本)。已落地则属环境性 / 偶发,无需新代码;未落地则按嫌疑符号定位补修。

## Step 3:无匹配(真新问题)

按 `ws_client.rs`(连接/重连/心跳)→ `services/ws_hub.rs`(服务端路由/唤醒队列)→ `bridge/ingress.rs`(事件归一化/transcript 校验)顺序排查。先 `gitnexus_impact({target:"嫌疑符号",direction:"upstream"})` 评估爆炸半径再改。

## Step 4:修复后

- `cargo test -p git-ai-server --lib services::ws_hub`(或对应模块)
- `task lint`(clippy `-D warnings`)+ `task format:check`
- 同步 `docs/ops/checks/bridge-daemon-stability.md`(新增检查项)与 `docs/enterprise/17-remote-dev-assistant.md` §17.3.3(架构/调用链变更时)
- 提交前 `gitnexus_detect_changes()` 校验影响范围
- **不 push**(项目 Git 推送纪律),停下汇报等用户审核

## 常见误判

- ❌ 把 transcript 拒绝告警当离线根因 → 它们在独立线程,与 WS 心跳互不阻塞
- ❌ 把 `not running` 当通信架构问题 → 它是 launchd 自启动,独立链路
- ❌ 每次离线都从零 grep → 先用 Step 1 分类表匹配
- ❌ termux 替代 → audit 已论证不可行(iOS 缺失 / NAT 仍需中继 / 桌面仍需 daemon / 丢离线推送+历史+多设备+E2E)
- ❌ 把"稳定性糟糕"体感当架构问题 → audit 实测真根因是用户网络环境(91 次 Network is unreachable)
