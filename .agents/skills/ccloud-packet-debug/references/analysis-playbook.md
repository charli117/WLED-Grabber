# CCloud 抓包分析 Playbook

仅在已经拿到 `capture summary`、需要解释结构化证据或选择下一条 display filter 时读取。它不是抓包前置步骤，也不能替代对业务协议和拓扑的了解。

## 先确认分析边界

1. 记录 `captureId`、`status`、`analysisSchemaVersion`、抓包时长和 `captureContext`。
2. `TRUNCATED` 表示达到服务端字节上限后正常保留，结论必须注明末尾可能不完整；普通异常不会保留 `.part`。
3. `snapLength` 非 0 时，应用层字段缺失可能只是单包被截短，不能直接推断协议不存在。
4. `logicalTrafficDeduplicated=false` 表示摘要统计的是抓包点实际看见的 TCP stream，不是业务请求数。
5. 先使用 summary 和 `capture packets`；只有必须查看 header/body 时，才二次确认后执行 `inspect/follow --yes`。
6. `captureArtifacts.cookedHeaderLengthMismatch` 是对 Linux `any` 设备 SLL/SLL2 固定合成头长度差的保守识别；它通常是抓包元数据伪影，不是应用或网络故障证据。只有长度差或封装类型不符合该特征时，原始 malformed error 才继续出现在 `expert` 中。

## DNS

优先查看 `dns.queries`、`responses`、`linkedResponses`、`rcodeCounts`、`responseTimeMs` 和失败样本。

- `queries > responses` 只能说明当前抓包窗口内未看到同等数量的响应；可能是超时、过滤范围、窗口边界、采样截断或走了其他 DNS 通道，不能直接断言服务端丢包。
- `linkedResponses` 由响应侧 `dns.response_to` 给出；它低于 `responses` 时说明 TShark 无法在当前文件中关联请求。
- `rcodeCounts` 中非零响应码是明确的 DNS 协议证据；结合失败帧查看 name、client/server endpoint。
- `responseTimeMs` 只统计已被 TShark 关联的响应，不代表未响应查询的超时时间。

常用安全定位：

```bash
ccloud-cli capture packets --capture-id <captureId> --display-filter "dns.flags.response == 1 && dns.flags.rcode != 0" --limit 50
ccloud-cli capture packets --capture-id <captureId> --display-filter "dns.response_to" --limit 50
```

## HTTP/1

查看 `http.requests`、`responses`、`linkedResponses`、`statusCodeCounts`、`responseTimeMs` 和样本。

- 关联关系来自响应侧 `http.request_in`，时延来自 `http.time`；实现不使用 two-pass analysis，因此只报告 dissector 当前能够关联的结果。
- 4xx/5xx 是应用协议响应，不等同于网络失败；先按 status 和 endpoint 定位，再结合 TCP 异常判断。
- HTTPS 未解密时通常只能看到 TCP/TLS，不能因为 HTTP 计数为 0 就断言没有 HTTP 请求。
- HTTP/2、gRPC 或 WebSocket 不应套用 HTTP/1 request/response 计数做完整业务请求量判断。

```bash
ccloud-cli capture packets --capture-id <captureId> --display-filter "http.response.code >= 400" --limit 50
ccloud-cli capture packets --capture-id <captureId> --display-filter "http.request || http.response" --limit 50
```

## TLS

先看 SNI、版本、ALPN 和 alert。SNI/ALPN 来自握手可见字段；TLS 1.3 加密内容、会话复用、抓包从连接中途开始都可能使字段缺失。

- 有 alert 帧时引用具体 frame number 与 alert；不要仅凭 TCP reset 推断 TLS 握手失败。
- SNI 与目标域名不一致是路由/客户端配置线索，但还需结合目标 endpoint 和证书或服务端日志验证。

```bash
ccloud-cli capture packets --capture-id <captureId> --display-filter "tls.alert_message || tls.handshake.type == 1" --limit 50
```

## TCP

先从 `tcpStreams.streams` 找到 endpoint、方向字节、SYN/SYN-ACK/FIN/RST 和异常计数，再用 stream ID 定位。

- retransmission、duplicate ACK、out-of-order、lost-segment 是 Wireshark 基于当前观察点和序列号推导的分析标记。镜像丢包、抓包性能、GRO/LRO/TSO、从连接中途开始等都可能造成假象。
- reset 是明确看到 RST，但发起方要按该帧方向判断；不能把所有 reset 归因于服务端。
- zero-window 表示接收方通告窗口为零，结合方向识别哪一侧消费变慢。
- 单个 stream 中只有单向包，可能是过滤器、抓包窗口或网络路径非对称；不能直接等价为回包丢失。

```bash
ccloud-cli capture packets --capture-id <captureId> --display-filter "tcp.stream == <id> && (tcp.flags.reset == 1 || tcp.analysis.retransmission || tcp.analysis.zero_window)" --limit 100
```

## LinkerX Service Mesh 对 stream 的影响

先检查 manifest 的 `captureContext.linkerx`。只有 `enabled=true` 且代理端口来自目标 Pod 实际注入配置时，才使用 LinkerX 解释；端口或模式为 `UNKNOWN` 时必须保留不确定性。

Pod 网络命名空间内常见的可见关系：

- inbound：可能看到 `client ↔ linkerx-proxy` 与 `linkerx-proxy ↔ upstream application` 两个 TCP stream，payload 可能相同。
- outbound：在 REDIRECT/NAT 场景中可能看到 client 到 outbound proxy、NAT 改写方向上的额外可见 stream，以及 proxy 到 upstream，表现为三个相邻或近邻 stream。

原因是 packet socket/pcap 在网络栈抓取点观察报文，而 iptables REDIRECT 对不同方向的改写时机不对称。inbound 包可能先在抓包点以原目的端口出现，再被重定向；outbound 包可能先被改写为代理端口，再被抓包点看见。因此 inbound proxy 端口可能完全不可见，而 outbound proxy 端口更容易出现。这是观察模型，不是对所有内核、网卡、CNI 和 offload 配置的保证。

解释规则：

1. `visibleInboundProxyStreamIds` / `visibleOutboundProxyStreamIds` 只按实际代理端口标记“可见候选”，不是逻辑请求分组。
2. stream ID 连续只表示 TShark 在文件中按发现顺序编号，最多作为弱线索；不得仅凭连续 ID 合并 stream。
3. 只有 endpoint、时间窗口、方向字节、TCP flags、应用层字段等多项证据同时吻合，才可描述为“疑似同一 LinkerX 转发链路”。仍保持原 stream 分开展示。
4. REDIRECT 与 TPROXY 的保留源地址、路由和可见端口不同；`inboundProxyMode=UNKNOWN` 时不得套用 REDIRECT 的两段/三段模型。
5. BPF 在抓包点过滤。只按业务端口过滤可能漏掉 NAT 后代理腿；只按代理端口过滤又可能漏掉改写前流量。首次验证 mesh 拓扑时优先按目标 host 缩小范围，再在分析阶段使用 display filter 区分端口。
6. 不把重复可见 stream 从协议、端点、包数或字节数中自动扣除；任何业务请求数结论都必须明确“未做 LinkerX 逻辑去重”。

可先比较候选 stream：

```bash
ccloud-cli capture packets --capture-id <captureId> --display-filter "tcp.stream in {<id1> <id2> <id3>}" --limit 200
```

只有确需验证 payload 相同时，才二次确认后逐条执行 `capture follow --protocol tcp --stream-id <id> --yes`，并在回答中脱敏。

## 形成结论

输出按“现象 → 结构化证据 → 限制/替代解释 → 下一步”组织。每个关键结论引用 captureId、stream/frame number、display filter 与截断状态；不要把相邻 stream、单个异常标记或缺失字段包装成确定因果。
