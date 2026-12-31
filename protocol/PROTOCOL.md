# AirBoard-Collab 通信协议（v1）

> 适用版本：`protocolVersion = 1`（与 `AppConfig.PROTOCOL_VERSION` 一致）  
> 传输：局域网内 HTTP/1.1 + WebSocket（JSON 文本帧）  
> 字段命名：英文 camelCase；枚举值：小写英文（错误码除外，使用大写）。  
> 本文档是 `ProtocolModels.kt`、`StrokeStore.kt`、`web/www/index.html`、`protocol/relay-regression.js` 的唯一契约来源。

---

## 1. 角色与连接流程

| 角色 | 说明 |
| --- | --- |
| 发起端（Host） | Android App / PC 桌面应用。采集屏幕并通过 HTTP 提供接收端页面与最新画面，通过 WebSocket 维护标注状态机，并在本地渲染标注。 |
| 浏览器客户端（Client） | 任意现代浏览器。访问 `http://<发起端IP>:<端口>/`，输入 6 位配对码后观看画面并绘制标注。 |

整体流程：

```text
浏览器                        发起端 HTTP/WS 服务
  │  GET /                       │
  │ ───────────────────────────► │ 返回内置接收端页面 index.html（内联注入本次页面令牌 frameToken）
  │  GET /frame.jpg?token=…（认证后轮询） │
  │ ───────────────────────────► │ 200 image/jpeg 或 503（尚无帧）/ 403（令牌无效）
  │  GET /status（可选）          │
  │ ───────────────────────────► │ 200 application/json
  │                              │
  │  WS Upgrade /ws              │
  │ ───────────────────────────► │ 101 Switching Protocols
  │  hello {code, clientId?, name?}
  │ ───────────────────────────► │ 校验配对码 / protocolVersion / clientId
  │ ◄─────────────────────────── │ state_snapshot（认证成功，携带 clientId、全部有效笔画）
  │                              │
  │  draw_start / draw_move / draw_end / undo / clear_all
  │ ───────────────────────────► │ 串行写入 StrokeStore，revision + 1
  │ ◄─────────────────────────── │ draw_relay / undo_ack / clear_ack（广播给其他/全部客户端）
  │                              │
  │ ◄─────────────────────────── │ permission_update（发起端允许/禁止浏览器标注、隐藏/恢复批注层）
  │ ◄─────────────────────────── │ error（非致命业务错误，连接通常保持）
```

约定：

1. 客户端只有在收到 `state_snapshot` 之后才视为已认证、已连接。
2. 浏览器认证通过后才开始轮询 `/frame.jpg`；收到首帧并确定画面宽高比后，才允许在画布上绘制。
3. 协议为**全量快照 + 增量广播**模型，不要求客户端在重连后补发离线期间的标注。

---

## 2. HTTP 接口

服务默认监听 `0.0.0.0:8080`；端口被占用时依次尝试 `8080..8099`（见 `AppConfig`），首页展示实际端口。所有响应带 `Cache-Control: no-store`。

| 方法 | 路径 | 成功响应 | 失败响应 | 说明 |
| --- | --- | --- | --- | --- |
| `GET` | `/` | `200 text/html; charset=utf-8` | — | 内置浏览器接收端页面，与 `/index.html` 返回同一内容；每次请求签发一个页面级 `frameToken` 并内联注入页面。 |
| `GET` | `/index.html` | `200 text/html; charset=utf-8` | — | 同上；文件源为仓库 `web/www/index.html`，打包后内置于发起端。 |
| `GET` | `/frame.jpg?token=<frameToken>` | `200 image/jpeg` | `403 application/json`：缺少或失效的页面令牌；`503 application/json`：尚无可用帧（AKA 未开始共享、首帧未生成或采集已暂停） | 返回最新一帧 JPEG（最长边 ≤ 1280，质量约 80）。响应头附加 `X-Frame-Seq`、`X-Frame-Width`、`X-Frame-Height`。**语义不变**：无新帧时不返回 `304`/`ETag`，仍返回缓存中的最新一帧。 |
| `GET` | `/status` | `200 application/json` | — | 运行状态 JSON。**不得包含配对码、画面内容或标注内容。** |
| `GET` | `/ws`（`Upgrade: websocket`） | `101 Switching Protocols` | 非 WebSocket 请求：`426 Upgrade Required` | 标注与协作信令通道，见第 3 节。 |
| 其他 | 任意未知路径 | — | `404 application/json` `{"error":"NOT_FOUND"}` | 不做 SPA 回退。 |
| 非 `GET` | 已定义路径 | — | `405 application/json` `{"error":"METHOD_NOT_ALLOWED"}` | 带 `Allow: GET`。 |

### 2.1 `GET /frame.jpg` 示例

> **新增约定（页面级一次性令牌）**：`/frame.jpg` 不再允许匿名访问。服务端在响应 `GET /` 或 `GET /index.html` 时生成一个随机令牌（48 位十六进制字符），并替换页面内联脚本中的 `__AIRBOARD_FRAME_TOKEN__` 占位符（`window.__AIRBOARD_BOOT__ = { frameToken: "..." }`）；浏览器轮询时必须携带 `/frame.jpg?token=<frameToken>`。当前实现为**页面内联下发 + FIFO 256 淘汰**：令牌按页面请求签发，最多保留 256 个，超出后按先进先出淘汰（支持同页刷新/多标签页），不单独设置 TTL；令牌在本次服务会话内有效，服务停止或重启后全部失效（旧页面会收到 403，需要刷新页面重新获取）。后续版本可能改为 **TTL + 活跃连接保活** 的生命周期策略（例如按最近使用/活跃页面延长有效期、清理闲置令牌），仅调整服务端令牌淘汰策略，页面内联注入、`token` 查询参数与 `403 INVALID_TOKEN` 的对外语义保持不变，也不提升 `protocolVersion`。令牌校验通过常量时间比较完成；未通过时返回 `403` JSON：
>
> ```json
> { "error": "INVALID_TOKEN", "message": "缺少或失效的页面令牌，请刷新页面" }
> ```
>
> 该变更为客户端与发起端页面同版本同步发布，不涉及标注协议与 `hello`，故 `protocolVersion` 仍为 `1`；`/status` 与 `/ws` 不受令牌影响。

成功（有帧）：

```http
GET /frame.jpg?token=9f2c... HTTP/1.1
HTTP/1.1 200 OK
Content-Type: image/jpeg
Content-Length: 48213
Cache-Control: no-store, no-cache, must-revalidate
Pragma: no-cache
X-Frame-Seq: 42
X-Frame-Width: 960
X-Frame-Height: 540
```

无帧时（`503 Service Unavailable`），返回 JSON，并带 `Retry-After: 1`：

```json
{
  "error": "FRAME_NOT_READY",
  "message": "发起端尚未开始屏幕共享或首帧尚未就绪"
}
```

> 浏览器对 `403`、`503` 与网络错误均不得把错误 JSON 当作图片显示；应保留占位/上一帧并降低轮询频率。`403` 时提示“画面令牌已失效，请刷新页面后重新配对”。令牌机制用于防止局域网内未加载页面的第三方直连抓帧，不等同于强身份认证；配对码仍然保护交互与标注入口。

> **Phase 3-2 语义澄清（不改变协议结构与 `protocolVersion=1`）**：发起端采集端启用变化检测后，`frameSeq` 仅在画面发生显著变化并写入新帧时递增；画面无变化时帧缓存不更新、`frameSeq` 不变，`/frame.jpg` 仍返回缓存中的最新一帧（不返回 `304`、不新增 `ETag`）。浏览器通过轮询 `/status` 对比 `frameSeq`，未变化时跳过 `/frame.jpg` 请求（轮询间隔自适应：动态 125ms，连续 10 次未变化后降为 500ms，变化后立即恢复 125ms）。`/status` 与 `/frame.jpg` 的 HTTP 请求会刷新发起端的“最近 HTTP 活动时间”，与 WS 客户端数一起用于无客户端暂停/恢复判定；这不改变接口的响应内容与失败语义。

### 2.2 `GET /status` 示例

```json
{
  "app": "AirBoard",
  "version": "1.0.0",
  "protocolVersion": 1,
  "running": true,
  "sharing": true,
  "frameAvailable": true,
  "frameSeq": 42,
  "frameWidth": 960,
  "frameHeight": 540,
  "clients": 2,
  "allowAnnotation": true,
  "port": 8080,
  "addresses": ["192.168.1.23"],
  "uptimeMs": 125000
}
```

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `app` | string | 固定 `"AirBoard"`。 |
| `version` | string | 应用版本（`AppConfig.APP_VERSION`）。 |
| `protocolVersion` | int | 协议版本，当前 `1`。 |
| `running` | bool | 本地服务是否已启动并接受连接。 |
| `sharing` | bool | 是否已开始屏幕共享。 |
| `frameAvailable` | bool | 当前是否存在可读取的帧。 |
| `frameSeq` | int64 | 帧序号，每写入一帧递增；启用变化检测后仅画面显著变化（首帧或检测到变化）才写入并递增，无变化时保持不变；无帧时为 `0`。 |
| `frameWidth` / `frameHeight` | int | 当前帧像素尺寸；无帧时为 `0`。 |
| `clients` | int | 已认证的浏览器客户端数量（按 `clientId` 去重）。 |
| `allowAnnotation` | bool | 是否允许浏览器绘制标注（有效值；批注层隐藏期间为 `false`，见 5.6）。 |
| `port` | int | 实际监听端口（端口避让后的结果）。 |
| `addresses` | string[] | 发起端局域网 IPv4 地址列表（可能为空）。 |
| `uptimeMs` | int64 | 服务启动至今的毫秒数。 |

---

## 3. WebSocket `/ws`

### 3.1 握手与认证

1. 客户端对 `ws://<host>:<port>/ws` 发起标准 WebSocket Upgrade；不使用子协议，不通过 URL 查询参数传配对码。
2. 连接建立后，客户端必须在 **5000 ms** 内发送第一条应用消息 `hello`。超时按 `HELLO_TIMEOUT` 处理。
3. 连接建立后服务端以 WebSocket ping 探活（**20 s 周期，60 s 超时**）：客户端无需额外实现（浏览器 / WS 库自动回 pong）；超时未收到 pong 时服务端主动关闭连接并清理会话（用于回收 Wi-Fi 掉线、进程冻结等静默断连的客户端）。该机制属于传输层探活，不改变 `protocolVersion` 与任何应用消息类型。
4. 服务端按以下顺序校验：
   - JSON 可解析、`type = "hello"`、`protocolVersion = 1`；
   - `code` 为 6 位纯数字字符串，与服务端当前配对码一致（常量时间比较）；
   - 同一来源 IP 在 60 秒内失败次数超过 10 次时返回 `RATE_LIMITED`；
   - `clientId` 可选：缺省、格式不合法时由服务端生成；合法格式为 `^[A-Za-z0-9_-]{8,64}$`；
   - `name` 可选：服务端裁剪到最多 32 个字符，缺省为 `"浏览器"`。
5. 认证成功：
   - 服务端登记客户端（以 `clientId` 唯一标识）；若同一 `clientId` 已有连接，旧连接收到 `error{code:"SUPERSEDED"}` 后以 `4003` 关闭，新连接接管该 `clientId`；
   - 服务端**不单独发送 hello_ack**，而是直接发送一条 `state_snapshot`，其中包含分配给该客户端的 `clientId`、`sessionId`、`revision`、`allowAnnotation`、`hostName`、在线 `clients` 与当前 `strokes`；
   - 客户端把 `state_snapshot` 视为认证成功回执，并**整体替换**本地画布状态。
6. 认证失败或握手阶段异常：服务端先发送 `error`，随后按第 5.3 节关闭码关闭连接。客户端收到 `INVALID_CODE` / `RATE_LIMITED` / `UNSUPPORTED_VERSION` 后不得自动重试，应回到配对遮罩等待用户操作。

`hello` 示例（首次连接，客户端不传 `clientId`）：

```json
{
  "type": "hello",
  "protocolVersion": 1,
  "code": "246810",
  "name": "Chrome"
}
```

重连示例（携带上次服务端分配的 `clientId`）：

```json
{
  "type": "hello",
  "protocolVersion": 1,
  "code": "246810",
  "clientId": "c-7f3a91d2",
  "name": "Chrome"
}
```

> 配对码只用于局域网友好校验，不是强身份认证。服务端应限制失败尝试频率，且不得在 `/status`、URL、日志或页面 HTML 中泄露配对码。

### 3.2 消息封装与通用规则

- 所有 WebSocket 消息为 UTF-8 JSON 文本帧，顶层必须有 `type` 字段（kotlinx.serialization 的 `classDiscriminator = "type"`）。
- 客户端消息不得携带可信的 `clientId` 字段来声明身份；服务端一律使用当前 WebSocket 会话绑定的 `clientId`，并在广播的 `draw_relay`、`undo_ack`、`clear_ack` 中回填真实归属。
- 客户端与服务端都应忽略未知字段与未知消息类型（向前兼容）；需要不兼容变更时提升 `protocolVersion`。
- **消息长度上限**：单条文本消息 UTF-8 编码后不得超过 **65536 字节（64 KiB）**。超限时服务端返回 `MESSAGE_TOO_LARGE` 并以 `4004` 关闭连接。客户端发送端也必须做同样上限保护。
- 二进制帧不支持：服务端忽略并返回 `INVALID_MESSAGE`，不改变状态。
- 高频 `draw_move`：客户端应按最小位移采样（建议归一化坐标最小距离约 `0.0015`）并限制单条笔画点数；服务端对超过 `MAX_POINTS_PER_STROKE = 4096` 的后续点丢弃且不再广播该点。

---

## 4. 消息类型总览

| 类型 `type` | 方向 | 作用 |
| --- | --- | --- |
| `hello` | 客户端 → 服务端 | 提交配对码与可选 `clientId`、显示名，申请加入会话。 |
| `state_snapshot` | 服务端 → 客户端 | 认证成功回执 + 全量当前状态（客户端必须用其替换本地状态）。 |
| `draw_start` | 客户端 → 服务端 | 开始一条笔画。 |
| `draw_move` | 客户端 → 服务端 | 追加/更新当前笔画。 |
| `draw_end` | 客户端 → 服务端 | 结束当前笔画。 |
| `draw_relay` | 服务端 → 其他客户端（强制结束时可含本人） | 转发已提交的笔画增量。 |
| `undo` | 客户端 → 服务端 | 请求撤销自己的一条已完成笔画。 |
| `undo_ack` | 服务端 → 客户端 | 撤销结果（成功时广播给全部客户端）。 |
| `clear_all` | 客户端 → 服务端 | 请求清空全部笔画。 |
| `clear_ack` | 服务端 → 全部客户端 | 清空结果确认。 |
| `permission_update` | 服务端 → 全部客户端 | 发起端切换“允许/禁止浏览器标注”。 |
| `error` | 服务端 → 单个客户端 | 错误通知。致命错误后关闭连接，非致命错误保持连接。 |

> **新增约定**：相对于 README 列举的消息，本协议新增了 `error`、`undo`、`undo_ack` 三类消息及关闭码，用于明确认证失败、非法消息与撤销语义。

### 4.1 公共数据结构

#### `Point`

```json
{ "x": 0.12, "y": 0.34 }
```

- `x`、`y` 为有限浮点数，归一化到 `[0, 1]`，见第 6 节。
- 非有限值（`NaN`、`Infinity`）属于非法消息；有限但越界的值由服务端裁剪到 `[0, 1]`。

#### `Stroke`

```json
{
  "strokeId": "c-7f3a91d2-1-a1b2c3",
  "clientId": "c-7f3a91d2",
  "tool": "pen",
  "lineWidth": 4,
  "points": [
    { "x": 0.12, "y": 0.34 },
    { "x": 0.15, "y": 0.36 }
  ],
  "finished": true,
  "color": "#007AFF"
}
```

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `strokeId` | string | 全局唯一笔画 ID，`^[A-Za-z0-9_-]{8,64}$`。建议格式 `c-<clientSuffix>-<递增序号>-<随机hex>`。 |
| `clientId` | string | 笔画所属客户端。 |
| `tool` | enum | `pen` / `rect` / `arrow` / `eraser`。 |
| `lineWidth` | int | 仅允许 `2` / `4` / `8`，含义见第 6.2 节。 |
| `points` | Point[] | `pen` / `eraser`：首点加后续轨迹点；`rect` / `arrow`：始终为 `[起点, 终点]`（未结束时为 `[起点, 最新点]`）。 |
| `finished` | bool | 已完成笔画为 `true`；仍在绘制中的笔画为 `false`。**编码时始终显式输出。** |
| `color` | string | 可选，画笔颜色 `#RRGGBB`（6 位十六进制，大小写不敏感，服务端统一规范化为大写）。缺省或非法值视为默认 accent `#FF6B35`（等于默认 accent 时编码可省略）。每笔独立存储，之后切换颜色不影响已有笔画。 |

#### `ClientInfo`

```json
{ "clientId": "c-7f3a91d2", "name": "Chrome" }
```

#### 枚举

- `tool`: `pen`、`rect`、`arrow`、`eraser`
- `lineWidth`: `2`、`4`、`8`
- `event`（`draw_relay`）: `start`、`move`、`end`
- `error.code`: 见第 5.2 节

---

## 5. 消息详解

### 5.1 `hello`（客户端 → 服务端）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `type` | `"hello"` | 是 | 消息类型。 |
| `protocolVersion` | int | 否 | 缺省 `1`；不为 `1` 时返回 `UNSUPPORTED_VERSION`。 |
| `code` | string | 是 | 6 位数字配对码，保留前导零，例如 `"002468"`。 |
| `clientId` | string | 否 | 重连时回传上次分配的 ID；不合法或缺失时由服务端生成。 |
| `name` | string | 否 | 客户端显示名，最多 32 字符；缺省 `"浏览器"`。 |

```json
{ "type": "hello", "protocolVersion": 1, "code": "002468", "clientId": "c-7f3a91d2", "name": "Chrome" }
```

### 5.2 `state_snapshot`（服务端 → 客户端）

认证成功后服务端发送的第一条消息；也可用于调试端点主动触发全量同步（当前版本仅认证时发送）。批注层隐藏状态不占用快照字段，由服务端在快照后立即向该连接补发 `permission_update` 同步（见 5.6）。

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `type` | `"state_snapshot"` | 消息类型。 |
| `protocolVersion` | int | 服务端协议版本，当前 `1`。 |
| `sessionId` | string | 本次共享会话 ID（服务重启后变化）。 |
| `clientId` | string | 分配给**当前接收者**的客户端 ID。 |
| `revision` | int64 | 快照生成时的状态版本号。 |
| `allowAnnotation` | bool | 当前是否允许浏览器绘制。 |
| `hostName` | string | 发起端设备名。 |
| `clients` | ClientInfo[] | 当前在线客户端快照（按 `clientId` 唯一）。 |
| `strokes` | Stroke[] | 当前全部有效笔画，按绘制顺序排列，包含未完成笔画与橡皮擦笔画。 |

```json
{
  "type": "state_snapshot",
  "protocolVersion": 1,
  "sessionId": "s-3f9c2a71",
  "clientId": "c-7f3a91d2",
  "revision": 12,
  "allowAnnotation": true,
  "hostName": "AirBoard-Pixel",
  "clients": [
    { "clientId": "c-7f3a91d2", "name": "Chrome" },
    { "clientId": "c-51ab09e4", "name": "Edge" }
  ],
  "strokes": [
    {
      "strokeId": "c-51ab09e4-1-9e7d01",
      "clientId": "c-51ab09e4",
      "tool": "rect",
      "lineWidth": 4,
      "points": [{ "x": 0.2, "y": 0.3 }, { "x": 0.6, "y": 0.7 }],
      "finished": true
    },
    {
      "strokeId": "c-7f3a91d2-1-a1b2c3",
      "clientId": "c-7f3a91d2",
      "tool": "pen",
      "lineWidth": 2,
      "points": [{ "x": 0.1, "y": 0.1 }, { "x": 0.12, "y": 0.14 }],
      "finished": false
    }
  ]
}
```

**快照语义**：`strokes` 即当前可见标注的全部绘制操作（含 `eraser` 擦除笔画），客户端必须按数组顺序重放；客户端收到后必须先丢弃本地所有笔画及进行中的本地手势，再以快照重建，禁止把快照追加到旧状态之后。每条 `Stroke` 可携带 `color`（`#RRGGBB`），缺省按默认 accent `#FF6B35` 渲染。

### 5.3 绘制消息

#### `draw_start`（客户端 → 服务端）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `type` | `"draw_start"` | 是 | 消息类型。 |
| `strokeId` | string | 是 | 新笔画 ID，需满足格式与唯一性约束。 |
| `tool` | enum | 是 | `pen` / `rect` / `arrow` / `eraser`。 |
| `lineWidth` | int | 是 | `2` / `4` / `8`。 |
| `point` | Point | 是 | 起点。 |
| `color` | string | 否 | 画笔颜色 `#RRGGBB`（如 `#007AFF`）；缺省或非法格式/长度时服务端回退为默认 accent `#FF6B35`（不返回错误）；合法值统一规范化为大写。只影响本条新笔画，已创建笔画颜色不变。 |

```json
{ "type": "draw_start", "strokeId": "c-7f3a91d2-1-a1b2c3", "tool": "pen", "lineWidth": 4, "color": "#007AFF", "point": { "x": 0.12, "y": 0.34 } }
```

#### `draw_move`（客户端 → 服务端）

```json
{ "type": "draw_move", "strokeId": "c-7f3a91d2-1-a1b2c3", "point": { "x": 0.15, "y": 0.36 } }
```

#### `draw_end`（客户端 → 服务端）

```json
{ "type": "draw_end", "strokeId": "c-7f3a91d2-1-a1b2c3", "point": { "x": 0.18, "y": 0.39 } }
```

- `pen` / `eraser`：`draw_move` 逐点追加；`draw_end` 的 `point` 作为最后一点追加（若与当前末点相同则不重复追加）。
- `rect` / `arrow`：`draw_move` 与 `draw_end` 的 `point` 用于更新/确定第二个点，不保留中间轨迹点。
- 只点击不移动时，最终笔画为起点与终点重合的两点（`rect` / `arrow` 退化为不可见，`pen` / `eraser` 为圆点）。

#### `draw_relay`（服务端 → 其他客户端）

服务端接受一条绘制消息并写入状态机后，自增 `revision`，再向**除发送者以外**的已认证客户端广播对应 `event`。强制结束（`permission_update(false)` 触发，见 5.6）时例外：结束事件会广播给全部客户端，包括笔画所有者。

| 字段 | 类型 | start | move | end | 说明 |
| --- | --- | --- | --- | --- | --- |
| `type` | `"draw_relay"` | ✓ | ✓ | ✓ | 消息类型。 |
| `event` | enum | ✓ | ✓ | ✓ | `start` / `move` / `end`。 |
| `strokeId` | string | ✓ | ✓ | ✓ | 笔画 ID。 |
| `clientId` | string | ✓ | ✓ | ✓ | 笔画真实所有者（服务端回填）。 |
| `tool` | enum | ✓ | — | — | 仅 `start` 携带。 |
| `lineWidth` | int | ✓ | — | — | 仅 `start` 携带。 |
| `color` | string | ✓ | — | — | 仅 `start` 携带：规范化后的笔画颜色 `#RRGGBB`（缺省/非法输入已回退为 `#FF6B35`）。`move` / `end` 不携带，颜色以 `start`（或 `state_snapshot.strokes[].color`）为准。 |
| `point` | Point | ✓ | ✓ | ✓ | 本次增量点：start=起点，move=最新点，end=终点。 |
| `revision` | int64 | ✓ | ✓ | ✓ | 该次变更提交后的状态版本号。 |

```json
{ "type": "draw_relay", "event": "start", "strokeId": "c-7f3a91d2-1-a1b2c3", "clientId": "c-7f3a91d2", "tool": "pen", "lineWidth": 4, "color": "#007AFF", "point": { "x": 0.12, "y": 0.34 }, "revision": 13 }
```

```json
{ "type": "draw_relay", "event": "move", "strokeId": "c-7f3a91d2-1-a1b2c3", "clientId": "c-7f3a91d2", "point": { "x": 0.15, "y": 0.36 }, "revision": 14 }
```

```json
{ "type": "draw_relay", "event": "end", "strokeId": "c-7f3a91d2-1-a1b2c3", "clientId": "c-7f3a91d2", "point": { "x": 0.18, "y": 0.39 }, "revision": 15 }
```

客户端应用 `draw_relay` 的幂等规则：

- `start`：若 `strokeId` 已存在，直接忽略（不重复创建、不重复渲染）。
- `move` / `end`：若 `strokeId` 不存在或已 `finished`，直接忽略；`end` 将笔画标记为 `finished=true`。
- 发射端（本地乐观绘制）不应收到自己的 `draw_relay`；若因强制结束收到自己的 `end`，仅完成本地笔画，不得追加新笔画。

### 5.4 撤销：`undo` / `undo_ack`

**撤销模型（新增约定）**：撤销的对象是“当前仍存在的、属于请求者的、已完成的笔画”。被撤销的笔画从状态中**直接删除**，不保留墓碑记录；因此 `state_snapshot` 永远只包含有效笔画，重放快照与实时增量得到的结果一致。

#### `undo`（客户端 → 服务端）

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `type` | `"undo"` | 是 | 消息类型。 |
| `targetStrokeId` | string | 否 | 指定要撤销的笔画；缺省时撤销请求者“最近完成的一条”笔画。 |

```json
{ "type": "undo" }
```

```json
{ "type": "undo", "targetStrokeId": "c-7f3a91d2-2-9e7d01" }
```

规则：

- 缺省时按当前 `strokes` 顺序，选择 `clientId` 等于请求者且 `finished=true` 的最后一条。
- 带 `targetStrokeId` 时，仅当该笔画存在、属于请求者且已完成才撤销；否则为无操作（no-op）。
- 不可撤销其他客户端的笔画；不可撤销进行中的笔画（`finished=false`）；`clear_all` 之后没有可撤销的历史。
- 成功时：删除笔画、`revision + 1`，向**全部已认证客户端（含请求者）**广播 `undo_ack`。
- 无可撤销对象时：不改变状态、不增加 `revision`，仅向请求者发送 `undo_ack`，`removedStrokeId` 为 `null`。

#### `undo_ack`（服务端 → 全部或单个客户端）

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `type` | `"undo_ack"` | 消息类型。 |
| `removedStrokeId` | string \| null | 被删除的笔画 ID；`null` 表示本次撤销未生效。序列化时缺省值 `null` 可能被省略，客户端按“缺失 = null”处理。 |
| `clientId` | string | 发起撤销的客户端 ID（请求者身份）。 |
| `revision` | int64 | 操作后的状态版本号。 |

成功（广播）：

```json
{ "type": "undo_ack", "removedStrokeId": "c-7f3a91d2-1-a1b2c3", "clientId": "c-7f3a91d2", "revision": 16 }
```

无操作（仅发给请求者）：

```json
{ "type": "undo_ack", "removedStrokeId": null, "clientId": "c-7f3a91d2", "revision": 16 }
```

### 5.5 清空：`clear_all` / `clear_ack`

#### `clear_all`（客户端 → 服务端）

```json
{ "type": "clear_all" }
```

- 清空当前全部笔画（包含所有客户端的已完成与进行中笔画）。
- 清空不可撤销：被清空的笔画不进入任何撤销栈，后续 `undo` 只能作用于清空后新画的笔画。
- 若清空前存在至少一条笔画：`revision + 1`；若本来就是空画布：`revision` 不变。无论是否变化，都向全部已认证客户端（含请求者）广播 `clear_ack`。

#### `clear_ack`（服务端 → 全部客户端）

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `type` | `"clear_ack"` | 消息类型。 |
| `by` | string | 发起清空的客户端 ID。 |
| `revision` | int64 | 清空后的状态版本号。 |

```json
{ "type": "clear_ack", "by": "c-7f3a91d2", "revision": 17 }
```

客户端收到 `clear_ack` 后必须清空本地 `strokes`、索引与任何进行中的本地手势；正在按住指针的用户需重新落笔才能继续绘制。

### 5.6 `permission_update`（服务端 → 全部客户端）

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `type` | `"permission_update"` | 消息类型。 |
| `allowAnnotation` | bool | `true`：允许浏览器绘制；`false`：浏览器进入只读观看模式。 |
| `revision` | int64 | 变更后的状态版本号。 |
| `annotationsVisible` | bool（可选） | 批注层是否可见，缺省 `true`。`false`：发起端隐藏了批注层，浏览器隐藏 canvas 标注且不可绘制；`true`：批注层可见。向后兼容：老服务端/未携带该字段时按 `true` 处理；老客户端忽略该未知字段即可。 |

```json
{ "type": "permission_update", "allowAnnotation": false, "revision": 18 }
{ "type": "permission_update", "allowAnnotation": false, "annotationsVisible": false, "revision": 19 }
```

字段省略约定：因协议 JSON 使用 `encodeDefaults = false`，`annotationsVisible = true`（默认）时服务端不输出该字段，仅在隐藏批注层（`false`）时显式输出。

语义：

- 有效标注权限 = `allowAnnotation && annotationsVisible`。服务端内部拆分为两个状态：`allowAnnotationUser`（首页“浏览器标注”开关，用户设置）与 `annotationsHidden`（工具栏“隐藏批注层”按钮，进程内状态、不持久化，服务启动/停止恢复 `false`）；广播值 `allowAnnotation = allowAnnotationUser && !annotationsHidden`、`annotationsVisible = !annotationsHidden`。
  - 隐藏批注层：`annotationsHidden = true` → 广播 `allowAnnotation=false, annotationsVisible=false`；
  - 恢复批注层：`annotationsHidden = false` → 广播 `annotationsVisible=true`，`allowAnnotation` 恢复为 `allowAnnotationUser`（保留用户此前设置）。
- 有效 `allowAnnotation` 为 `false`（“允许浏览器标注”关闭或批注层隐藏）时，服务端先对**所有进行中的笔画**以最后有效点强制结束（每结束一条：`revision + 1`，并向全部客户端（含所有者）广播对应 `draw_relay{event:"end"}`），再广播 `permission_update`；已有已完成笔画保留（隐藏批注层时数据仍保留在服务端，仅浏览器不显示）。
- 有效 `allowAnnotation=false` 期间，客户端发送的 `draw_start` / `draw_move` / `draw_end` / `undo` / `clear_all` 一律拒绝，仅向请求者返回 `error{code:"ANNOTATION_DISABLED"}`，不改变状态、不广播；连接保持。
- 浏览器收到 `allowAnnotation=false` 后立即禁用工具栏与画布指针事件、取消未完成的本地手势；收到 `true` 后恢复。收到 `annotationsVisible=false` 时隐藏 canvas 标注（本地 `strokes` 数据保留，不清空状态）、顶栏徽标复用“只读观看”、工具栏保持禁用；收到 `annotationsVisible=true` 后按原数据显示标注，并按 `allowAnnotation` 决定是否恢复绘制。
- 批注层隐藏期间新认证或重连的浏览器：服务端发送 `state_snapshot`（其中 `allowAnnotation` 为有效值 `false`）后，会立即向该连接补发一条 `permission_update{allowAnnotation:false, annotationsVisible:false}`，使隐藏状态同步生效；`state_snapshot` 不新增字段、既有字段语义不变（缺失 `annotationsVisible` 时按 `true` 处理）。
- `permission_update` 仅作用于 WebSocket 客户端（浏览器）；发起端（Android 悬浮批注层 / PC 置顶批注层）作为共享发起方不受 `allowAnnotation` 限制，仍可在本地绘制与撤销/清空，其提交走与服务端相同状态机并广播 `draw_relay` / `undo_ack` / `clear_ack`（`clientId` 固定为 `android-overlay` / `desktop-overlay`，详见 5.9）。批注层隐藏时发起端本地由工具栏控制不显示标注，属于本地 UI 行为。
- 客户端不得发送该消息；服务端收到来自客户端的 `permission_update` 按 `INVALID_MESSAGE` 处理。

### 5.7 `error`（服务端 → 单个客户端）

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `type` | `"error"` | 消息类型。 |
| `code` | enum | 机器可读错误码，见第 5.8 节。 |
| `message` | string | 面向调试/提示的中文简述，不保证稳定，不得作为逻辑判断依据。 |
| `revision` | int64 \| null | 错误发生时的当前版本号；握手阶段可为空。 |

```json
{ "type": "error", "code": "ANNOTATION_DISABLED", "message": "发起端已暂停浏览器标注" }
```

### 5.8 错误码与关闭码

#### 应用错误码 `error.code`

| 错误码 | 触发场景 | 连接处理 |
| --- | --- | --- |
| `INVALID_MESSAGE` | JSON 解析失败、未知或缺失 `type`、字段缺失/类型错误、非法 `tool` / `lineWidth` / `strokeId`、坐标为 `NaN`/`Infinity`、已认证后重复 `hello`、客户端发送仅限服务端的消息 | 保持连接（持续滥用时服务端可关闭，见 1008）；握手阶段（未完成 `hello`）发送非法 JSON 或缺字段 `hello`，服务端返回 `INVALID_MESSAGE` 并以关闭码 `1008` 关闭 |
| `NOT_AUTHENTICATED` | 首条消息不是 `hello` | 关闭 `4001` |
| `INVALID_CODE` | 配对码格式错误或与服务端不一致 | 关闭 `4001` |
| `UNSUPPORTED_VERSION` | `hello.protocolVersion != 1` | 关闭 `4001` |
| `HELLO_TIMEOUT` | 连接后 5000 ms 内未收到 `hello` | 关闭 `4002` |
| `SUPERSEDED` | 相同 `clientId` 的新连接接管会话 | 关闭 `4003` |
| `MESSAGE_TOO_LARGE` | 单条文本消息超过 65536 字节 | 关闭 `4004` |
| `RATE_LIMITED` | 认证失败次数超限，或短时间消息速率异常 | 认证场景关闭 `4005`；连接内限流可仅返回错误并保持 |
| `ANNOTATION_DISABLED` | 有效 `allowAnnotation=false`（“允许浏览器标注”关闭或批注层隐藏 `annotationsVisible=false`）期间发送绘制/撤销/清空 | 保持连接 |
| `STROKE_LIMIT_REACHED` | 笔画数已达 `MAX_STROKES = 2000`，无法再新增笔画 | 保持连接 |
| `STROKE_ID_CONFLICT` | `draw_start` 的 `strokeId` 已被其他客户端占用 | 保持连接 |
| `STROKE_NOT_OWNED` | 对不属于自己的已存在笔画发送 `draw_move` / `draw_end` | 保持连接 |
| `INTERNAL_ERROR` | 服务端内部异常 | 保持连接（不可恢复时以 `1011` 关闭） |

`draw_move` / `draw_end` 指向不存在或已完成的笔画时，**不返回错误、不广播**，视为幂等无操作（用于吸收 `undo` / `clear_all` 与在途消息之间的竞争）。重复的 `draw_start`（相同 `strokeId` 且属于同一客户端）同样幂等忽略。

#### WebSocket 关闭码

| 关闭码 | 含义 | 客户端行为 |
| --- | --- | --- |
| `1000` | 正常关闭 | 不重连 |
| `1001` | 服务端停止（Going Away） | 可自动重连 |
| `1011` | 服务端内部错误 | 可退避重连 |
| `4001` | 认证失败（`INVALID_CODE` / `UNSUPPORTED_VERSION` / `NOT_AUTHENTICATED`） | **禁止自动重连**，回到配对遮罩显示错误 |
| `4002` | `HELLO_TIMEOUT` | 不自动重连，提示后由用户重试 |
| `4003` | `SUPERSEDED`（同一 `clientId` 在别处接管） | **禁止自动重连**，提示“会话已在另一页面打开” |
| `4004` | `MESSAGE_TOO_LARGE` | 不自动重连，记录错误 |
| `4005` | `RATE_LIMITED`（认证限流） | 不自动重连，提示稍后重试 |
| `1008` | 策略违规（持续发送非法消息） | 不自动重连 |

---

### 5.9 发起端本地提交（Android 悬浮批注层 / PC 置顶批注层，无新增消息）

发起端本地悬浮层**不是** WebSocket 会话，不经过 `hello` / 配对流程，但提交的标注与浏览器标注完全同构，复用现有消息类型与 `StrokeStore`：

- 服务端为本地悬浮层保留固定 `clientId = "android-overlay"`（满足 `^[A-Za-z0-9_-]{8,64}$`），不占用 `clients` 列表；浏览器在 `hello` 中声明该 `clientId` 时，服务端会将其视为普通客户端并重新分配随机 `c-xxxxxxxx`，避免冒用本地身份或触发 `SUPERSEDED`；
- 本地绘制 `draw_start` / `draw_move` / `draw_end`、撤销、清空分别写入与 WS 路径相同的状态机，`strokeId` 形如 `android-overlay-<序号>`；状态变更后向**全部**已认证 WS 客户端广播 `draw_relay`（`clientId = "android-overlay"`，`start` 携带 `tool` / `lineWidth` / `color`）、`undo_ack`（`clientId = "android-overlay"`）或 `clear_ack`（`by = "android-overlay"`），无新增消息类型；
- 本地 `start` 同样支持可选画笔颜色 `color`（缺省/非法回退 `#FF6B35`，与 WS `draw_start` 规则一致），每笔独立保存；
- PC 桌面透明置顶批注层使用固定 `clientId = "desktop-overlay"`（与 `android-overlay` 隔离），`strokeId` 前缀 `desktop-overlay-`；防冒用规则与 `android-overlay` 相同（`hello` 声明该 ID 时重新分配随机 `c-xxxxxxxx`），广播字段与撤销/清空语义一致；
- 浏览器按普通标注渲染本地笔画；`undo` 语义仍为“只撤销自己（当前 WS clientId）最近一条已完成笔画”，因此浏览器不能撤销发起端本地笔画，发起端本地撤销也只影响自己的笔画；
- `permission_update` 只限制 WS 客户端，不影响本地提交（见 5.6）；
- 本地提交不受 64 KiB 单条消息上限约束（不经过 WS 帧），仍受笔画数与点数上限（`MAX_STROKES`、`MAX_POINTS_PER_STROKE`）、坐标裁剪与 `lineWidth ∈ {2,4,8}` 等状态机限制。

## 6. 坐标、线宽与渲染约定

### 6.1 归一化坐标（已确定）

- 所有 `Point` 使用**归一化坐标**：`x ∈ [0, 1]` 从左到右，`y ∈ [0, 1]` 从上到下，原点在画面左上角，参照系为**当前帧的完整显示矩形**。
- 不传输像素坐标；不依赖帧分辨率、横竖屏、浏览器窗口大小或 `devicePixelRatio`。
- 映射公式（浏览器）：
  - 取覆盖层 canvas 的 CSS 尺寸 `cw × ch`（该 canvas 必须与画面 `<img>` 完全重合，保持帧宽高比，禁止拉伸）；
  - `cssX = x * cw`，`cssY = y * ch`；
  - 反算：`x = clamp((clientX - rect.left) / rect.width, 0, 1)`，`y = clamp((clientY - rect.top) / rect.height, 0, 1)`；
  - canvas 背景缓冲区尺寸为 `round(cw * dpr) × round(ch * dpr)`，绘制时把归一化点乘以缓冲区尺寸。
- 映射公式（发起端本地 Canvas）：`px = x * canvasWidth`，`py = y * canvasHeight`（逻辑像素），同样保持帧宽高比。
- 归一化坐标天然适配横竖屏和不同分辨率：同一份标注在 `960×540` 与 `540×960` 画面、任意大小浏览器上都会落在画面的同一相对位置。
- 如果帧尺寸/宽高比发生变化，所有坐标按新画面矩形重新映射（这是归一化坐标的预期行为）；浏览器在首帧加载前保持默认 `16:9` 占位且**不允许绘制**，避免在未知宽高比上产生错位标注。
- 服务端对有限的越界坐标做 `clamp(0, 1)`；非有限值整条消息判为 `INVALID_MESSAGE`。

### 6.2 `lineWidth` 档位与像素换算

- 仅允许 `2` / `4` / `8` 三档。
- 语义：`lineWidth` 是“参考长边 960 下的逻辑像素宽度”。渲染时按当前显示区域长边等比缩放：  
  `pixelWidth = max(1, lineWidth × max(renderedWidthCss, renderedHeightCss) / 960)`
  - PC 浏览器全屏显示约 `960px` 长边时，实际线宽即约 2 / 4 / 8 CSS px；移动端小画面按比例变细但保持与画面比例一致，且不小于 1px。
  - 发起端本地渲染使用同样的参考长边 960 与缩放公式。
- 橡皮擦（`tool = "eraser"`）：作为“矢量擦除笔画”存储并参与快照/撤销/重放，只擦除**标注层**，不擦除视频画面；其有效直径为 `2 × lineWidth` 换算后的像素宽度（`destination-out` / Compose `BlendMode.Clear`）。擦除笔画本身也是普通笔画，可被撤销；撤销后先前被擦除的内容自然恢复。
- 矩形/箭头使用 `points[0]` 作为起点、`points[last]` 作为终点；箭头由主线加箭头头部组成（头部样式属于渲染细节，两端实现应保持视觉近似）。

### 6.3 工具行为

| 工具 | 手势 | 存储点 | 说明 |
| --- | --- | --- | --- |
| `pen` | 按下拖动抬起 | 采样轨迹点（含起终点） | 圆角圆头自由曲线。 |
| `rect` | 按下拖动抬起 | `[起点, 终点]` | 轴对齐矩形描边。 |
| `arrow` | 按下拖动抬起 | `[起点, 终点]` | 起点指向终点的箭头。 |
| `eraser` | 按下拖动抬起 | 采样轨迹点 | 透明擦除轨迹，仅作用于标注层。 |

---

## 7. 生命周期、幂等、去重与重连

### 7.1 笔画生命周期

```text
客户端本地乐观创建 (finished=false)
  └─ draw_start ──► 服务端创建 (finished=false, revision+1) ──► draw_relay start（除发送者）
       └─ draw_move ──► 服务端追加/更新 (revision+1) ──► draw_relay move（除发送者）
            └─ draw_end ──► 服务端完成 (finished=true, revision+1) ──► draw_relay end（除发送者）
```

- 客户端会在本地立即渲染自己的笔画；服务端不回显发送者自己的绘制消息，避免重复。
- 未完成笔画可以被 `state_snapshot` 包含（`finished=false`），也可因 `permission_update(false)` 被服务端强制结束，或因 `clear_all` 直接消失。
- 未完成笔画不参与 `undo`。

### 7.2 `strokeId` 幂等

- `draw_start` 使用已存在的 `strokeId`：
  - 若已有笔画的 `clientId` 与请求者相同：幂等忽略（不覆盖、不增加 `revision`、不广播、不报错）。
  - 若属于其他客户端：返回 `STROKE_ID_CONFLICT`，不改状态。
- `draw_move` / `draw_end` 指向不存在或已完成的笔画：幂等忽略，不报错、不广播。
- `draw_relay start` 收到已存在的 `strokeId`：客户端忽略，保证重放/重连不产生重复笔画。
- 笔画达到 `MAX_STROKES` 后，新的 `draw_start` 返回 `STROKE_LIMIT_REACHED`；服务端**不淘汰**旧笔画，保证所有在线客户端状态一致。客户端应通过撤销/清空释放额度。

### 7.3 `clientId` 去重与重连

- 每个浏览器标签页生成并复用 `clientId`：格式建议 `c-<8位随机hex>`，也可由服务端生成。浏览器将 `clientId` 与配对码保存在 `sessionStorage`（仅当前标签页会话，关闭即清除）。
- 断线重连时，客户端在 `hello` 中携带同一 `clientId`；服务端始终按 `clientId` 唯一登记在线客户端，若旧连接仍存在则将其以 `SUPERSEDED / 4003` 关闭，再让新连接接管，因此 `clients` 不会出现重复项。
- 重连成功后的 `state_snapshot` 是唯一状态来源：客户端先**清空本地全部笔画**，再按快照重建；本地未提交完成的笔画不会补发，由快照/后续增量决定最终状态。
- 如果服务端重启：`sessionId` 变化，旧标注全部丢失；客户端重连后以新快照为准，不保留旧画布残留。
- 自动重连策略：仅在**已配对成功过**且关闭原因不是 `4001`–`4005`、`1008` 时启用；退避 `1s → 2s → 4s → 5s`（上限 5s，可加 0–300ms 抖动）；重连期间暂停画面轮询但保留最后一帧，禁止绘制。

### 7.4 顺序保证

- 单条 WebSocket 连接内消息按 TCP 顺序到达；客户端按接收顺序处理。
- 服务端在单个互斥临界区（`StrokeStore` 的 `Mutex`）内完成“校验 → 修改状态 → `revision + 1`”并确定广播内容；向各客户端发送时保持该提交顺序，因此所有客户端观察到相同的逻辑顺序。
- `revision` 从 `0` 开始，每次有效状态修改（完成的 `draw_start` / `draw_move` / `draw_end` / 成功 `undo` / 有内容的 `clear_all` / 强制结束）递增 1；幂等忽略与无操作不递增。它用于调试、快照与日志关联，不要求客户端做乱序重排。
- 浏览器客户端不实现离线补发队列；极限情况下重连直接以快照覆盖。

---

## 8. 浏览器接收端实现约定（`web/www/index.html`）

- 单文件、零构建、零 CDN/外链；内联 CSS 与 JS。
- 状态：`connecting / connected / reconnecting / disconnected / auth_failed`；顶栏状态胶囊与遮罩同步显示。
- 画面：服务端在 `GET /` 页面内联注入 `window.__AIRBOARD_BOOT__.frameToken`；配对成功后以递归 `setTimeout` 轮询 `/status`（基准 125ms，不并发重叠请求；连续 10 次 `frameSeq` 未变化后降频到 500ms，`frameSeq` 变化立即恢复），仅当 `frameSeq` 变化（或首次对齐）时才请求 `/frame.jpg?token=<frameToken>`；`fetch` + `Blob` 生成对象 URL，加载后回收旧 URL；`/status` 非 200、`/frame.jpg` 的 `503`（显示“等待画面”）/`403`（提示刷新页面）/空帧或网络错误/异常状态均退避到约 800ms。
- 画布：`<canvas>` 绝对定位覆盖在 `<img>` 上，尺寸与画面显示矩形一致；监听 `ResizeObserver` / `window.resize` 重新设置缓冲区并重绘；使用 `requestAnimationFrame` 合并重绘。收到 `permission_update.annotationsVisible=false` 时仅清空画布绘制（保留本地 `strokes` 数据，不删除状态），恢复 `true` 后重绘；隐藏期间 `canDraw()` 为 `false`、顶栏徽标显示“只读观看”。
- 输入：Pointer Events 同时支持鼠标/触控/手写笔；`touch-action: none`；本地笔画采用乐观渲染；采样最小归一化距离约 `0.0015`。
- 禁止外部请求：字体使用系统字体栈，图标使用内联 SVG。

---

## 9. 兼容性与后续扩展

- 当前 `protocolVersion = 1`。新增可选字段、新增消息类型属于向后兼容扩展，客户端忽略未知字段/类型即可。
- 修改现有字段语义、移除字段、改变坐标或认证方式属于破坏性变更，必须提升 `protocolVersion` 并同步更新本文档、`ProtocolModels.kt`、浏览器端与回归脚本。
- H.264 / WebRTC 等后续传输方案只替换画面通道，不得改变本协议的标注消息与 HTTP 状态接口。
