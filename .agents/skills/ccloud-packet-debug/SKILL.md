---
name: ccloud-packet-debug
description: Use when diagnosing CCloud application network traffic with packet capture, tcpdump, Wireshark or TShark, including DNS, TLS, HTTP, retransmission, reset and zero-window symptoms. 当用户要对鲸云应用抓包，或用 tcpdump、Wireshark、TShark 排查 DNS、TLS、HTTP、重传、reset、zero-window 等网络报文问题时使用。
metadata:
  author: tangzhenhuang
  version: 2.0.8
---

# ccloud-packet-debug

**REQUIRED SUB-SKILL:** 使用 `ccloud-cli` 的通用目标选择、安全和输出协议。

## 独立执行约束

即使根 Skill 未同时加载，也必须遵守：ID 只取用户明确输入、`config show` 或前序 action 返回，多候选时先询问；危险操作先单独确认并传 `--yes`；写请求不得重放；metadata 与 `--args-file` YAML 使用 lowerCamelCase，CLI flags 使用 kebab-case；可选列表只用参数文件中的 YAML `[]` 清空。

抓包会收集真实业务流量，可能包含账号、Cookie、Authorization、Token 和业务正文。始终缩小目标、BPF、时长与字节上限，不自动上传、复制或提交 pcap。

## 固定工作流

1. 从用户输入、`config show` 或 `app pods` 获得准确的 appId、clusterId、podName。多个 Pod 必须展示候选并让用户选择。
2. 运行 `capture doctor`。该命令是本地、免登录入口，后端不可达时也应可用。
3. TShark 不可用时，明确说明不能返回结构化证据；询问用户是否接受 `--no-analyze`，不得自行降级。要求实时 GUI 时，Wireshark 不可用则停止。
4. 按故障范围选择尽可能小的 BPF、时长和 `maxBytes`；不确定时说明默认 60 秒、64 MiB、全包 snap length 的影响。
5. 展示应用、集群、Pod、过滤器、时长、字节上限和敏感数据风险，取得本次抓包的单独确认后，只执行一次 `app tcpdump --yes`。
6. 先阅读返回的安全摘要；需要解释 DNS/HTTP/TCP 或 LinkerX 多 stream 现象时，按需读取 [references/analysis-playbook.md](references/analysis-playbook.md)，不要在只做环境检测或目标选择时加载。需要定位帧时使用 `capture packets --display-filter`，它只返回固定元数据字段，不返回 payload。
7. 只有摘要和 packets 仍不足时，说明可能暴露的敏感内容并再次确认，然后执行 `capture inspect/follow --yes`。
8. 结论引用 captureId、frame number、display filter 和 `truncated` 状态；Authorization、Cookie、Token 与正文默认脱敏。
9. 超时、断连或远端状态不明时不得自动重放抓包，先报告已知终态和本地是否保留 pcap。
10. 用户要求清理时执行 `capture delete --yes`；否则说明本地抓包 24 小时后惰性清理。

## 跨 psdcloud 行为

CLI 仍只连接配置的统一鲸云入口，不需要也不得要求用户切换 API base URL。CLI 直接以 API key 连接固定抓包 WebSocket，并发送一次 `start` 消息；不再申请 Capture ticket。目标集群属于其他 psdcloud 时，服务端内部透明使用 HyperCloud Generic WebSocket 单跳转发；命令、本地保存和 TShark/Wireshark 流程保持不变，内部 service、method 和目标地址不会暴露给 Agent。

若返回 `HYPERCLOUD_STREAM_ERROR` 或远端连接中断，应说明这是跨云流式链路或目标端不可用。不得退回统一入口直连目标 Kubernetes，不得改用另一个 CLI 后端，也不得自动重放抓包。完整抓包审计位于实际管理目标集群的 psdcloud。

## 命令参考

执行前读取 [references/packet-debug.md](references/packet-debug.md)。
