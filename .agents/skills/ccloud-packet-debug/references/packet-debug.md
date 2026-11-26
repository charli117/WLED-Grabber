# ccloud packet debug 命令参考

## 环境检测与目标选择

```bash
ccloud-cli capture doctor
ccloud-cli config show
ccloud-cli app pods --app-id <appId> --cluster-id <clusterId>
```

`capture doctor` 的 `localReadiness`：

- `FULL`：TShark 分析和 Wireshark GUI 均可用。
- `ANALYSIS_ONLY`：可输出结构化证据，不能打开 GUI。
- `VIEW_ONLY`：只能查看或保存 pcap；执行抓包前必须取得 `--no-analyze` 降级确认。
- `PCAP_ONLY`：只能保存 pcap；执行抓包前必须取得 `--no-analyze` 降级确认。
- `UNAVAILABLE`：抓包目录不可写，不能执行。

工具发现顺序为 `CCLOUD_TSHARK_PATH`/`CCLOUD_WIRESHARK_PATH`、`PATH`、平台常见安装目录。TShark 要求 4.0 或更高版本。
Windows 版 Wireshark 的实时输入需要 named pipe，v1 不将 `-i -` 标记为可用；Windows 上先完成抓包，再用 `capture open` 查看。

远端目标 Pod 必须为 Ready/Running，业务容器内需要有 `tcpdump`、`timeout` 和抓包权限（通常是 root 或 `CAP_NET_RAW`/`CAP_NET_ADMIN`）。`capture doctor` 只能检查本地环境，不能证明这些 Pod 内条件；远端缺失时应报告返回的 stderr，不得自动重试。

目标集群可由统一入口所在 psdcloud 管理，也可由其他 psdcloud 管理。CLI 始终连接统一入口的固定抓包 WebSocket，跨 psdcloud 时服务端内部使用单跳 HyperCloud Generic WebSocket 将原始 Text/Binary 帧转发回来；不需要额外配置 CLI 后端，也没有 Capture ticket。若目标端版本不支持、内部 WebSocket 不可达或远端异常，应原样报告明确错误，不得自动重试、切换入口或回退为入口直连 Kubernetes。

## 抓包

```bash
ccloud-cli app tcpdump --yes \
  --app-id <appId> \
  --cluster-id <clusterId> \
  --pod-name <podName> \
  [--duration-seconds 60] \
  [--capture-filter "tcp port 443"] \
  [--snap-length 0] \
  [--max-bytes 67108864] \
  [--open-wireshark]
```

TShark 不可用且用户明确接受只保留 pcap 时才可执行：

```bash
ccloud-cli app tcpdump --yes \
  --app-id <appId> \
  --cluster-id <clusterId> \
  --pod-name <podName> \
  --no-analyze
```

`--open-wireshark` 和 `--no-analyze` 是 `PCAP_STREAM` 专属本地参数，不发送给后端。`durationSeconds` 默认 60，必须在 `1..600`；`snapLength` 默认 0，必须为 `0`（全包）或 `1..262144`；`maxBytes` 默认 67108864（64 MiB），必须在 `24..268435456`（256 MiB）。参数不在范围内时不要建立抓包 WebSocket。建议按现象缩小 BPF，例如 DNS 用 `port 53`，单个 TLS 目标用 `host <ip> and tcp port 443`。

`--capture-filter` 只接受 tcpdump/libpcap BPF，例如 `tcp port 8080 and host 172.28.19.104`；不能传 `tcp.port == 8080 && ip.addr == 172.28.19.104` 这类 Wireshark display filter。后者只用于抓包完成后的 `capture packets --display-filter`。CLI 发现典型的 display filter 写法时必须在建立抓包 WebSocket 前拒绝并解释两种语法的区别。

## 安全摘要与报文列表

```bash
ccloud-cli capture list
ccloud-cli capture summary --capture-id <captureId>
ccloud-cli capture packets --capture-id <captureId> [--display-filter "tcp.analysis.retransmission"] [--limit 50]
```

summary 的 `analysisSchemaVersion=3`。它汇总协议、端点、会话、DNS/HTTP 请求响应关联与时延、TLS、TCP reset/retransmission/duplicate ACK/out-of-order/lost-segment/zero-window、TCP stream 双向统计和 expert warning/error；每类样本最多 20 条。符合 Linux cooked capture（SLL/SLL2）固定合成头长度差特征的 `Frame length is less than captured length` 不再重复列为网络错误，而是聚合到 `captureArtifacts.cookedHeaderLengthMismatch`，标记为 `INFO` 和可能良性的抓包元数据伪影；不符合该严格特征的同类错误仍保留在 expert 中。若抓包上下文确认启用了 LinkerX，还会按实际代理端口列出可见的 inbound/outbound proxy stream ID，但不会自动把它们合并或去重。packets 默认 50、最大 200 条，只输出固定元数据，不输出 payload；HTTP URI 保留路径，但 query values 统一显示为 `<redacted>`。
服务端达到字节上限时会保留 `TRUNCATED` 抓包；TShark 只在该可信终态下容忍末尾报文被截断，并继续返回此前完整报文的有界结果。

需要解释摘要或 LinkerX 多 stream 现象时，再读取 [analysis-playbook.md](analysis-playbook.md)。

## 敏感深查

以下命令可能暴露 Authorization、Cookie、Token 或业务正文。每次执行前必须单独说明风险并确认，输出会被限长并标记 `truncated`。

```bash
ccloud-cli capture inspect --capture-id <captureId> --frame-number <number> --yes
ccloud-cli capture follow --capture-id <captureId> --protocol tcp --stream-id <id> --yes
```

`follow` 的 protocol 仅支持 `tcp|http|tls`。

## 查看与清理

```bash
ccloud-cli capture open --capture-id <captureId>
ccloud-cli capture delete --capture-id <captureId> --yes
```

本地 pcap 默认保留 24 小时，总容量上限 2 GiB；相关命令运行前惰性清理并在 JSON metadata 中报告清理结果。
