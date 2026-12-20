#!/usr/bin/env node
'use strict';

/**
 * AirBoard-Collab WebSocket 标注协议回归脚本（骨架，黑盒测试 /ws）
 *
 * 依赖：ws（见 protocol/package.json），Node.js >= 18。
 * 运行：在 protocol/ 目录执行 `npm install` 后：
 *   node relay-regression.js --host 192.168.1.23 --port 8080 --code 246810
 *
 * 覆盖：
 *   1. 错误配对码被拒绝（error.code=INVALID_CODE，关闭码 4001）
 *   2. 两个客户端绘制互看（pen / rect / 线宽 2 与 8 / clientId 回填 / 发送者不回显）
 *   3. 新客户端加入收到 state_snapshot（含全部有效笔画与在线客户端）
 *   4. 撤销（所有端收到 undo_ack；快照不再包含被撤销笔画；无操作撤销为空）
 *   5. 清空（所有端收到 clear_ack；快照为空；清空后不可撤销）
 *   6. 断线重连（同一 clientId 接管；快照只含一份旧笔画；继续绘制归属一致；不重复）
 *
 * 可选 `--edges`（默认关闭）追加 6 个协议边界场景（见 PROTOCOL.md 第 5.8 节）：
 *   E1. HELLO_TIMEOUT（error + 关闭 4002）
 *   E2. NOT_AUTHENTICATED（首条非 hello：error + 关闭 4001，不写入 StrokeStore）
 *   E3. UNSUPPORTED_VERSION（hello.protocolVersion=2：error + 关闭 4001）
 *   E4. MESSAGE_TOO_LARGE（> 64 KiB 文本：error + 关闭 4004）
 *   E5. STROKE_NOT_OWNED（B 越权 move/end A 的笔画：error，状态不变）
 *   E6. 二进制帧（已认证连接收到 INVALID_MESSAGE 且保持连接）
 *
 * 注意：脚本假定当前为专用测试会话，会在开始时清空一次画布、结束时再清空一次；
 *       请在无人绘制时运行。发起端必须已开启“允许浏览器标注”。
 *       脚本不发送 permission_update（由发起端 UI 控制），该消息需按
 *       docs/DEVICE_TEST_CHECKLIST.md 第 4.2 节人工验证。
 */

const { WebSocket } = require('ws');
const { randomBytes } = require('crypto');

// ============================================================================
// CLI 参数
// ============================================================================

const DEFAULTS = {
  host: '127.0.0.1',
  port: 8080,
  code: process.env.AIRBOARD_CODE || '',
  timeout: 5000,
  skipNegative: false,
  edges: false,
  verbose: false,
  help: false,
};

let opts = { ...DEFAULTS };

function printUsage() {
  console.log(`
AirBoard 协议回归脚本（protocol v1）

用法：
  node relay-regression.js --host <host> --port <port> --code <6位数字> [选项]

选项：
  --host <ip/主机名>   发起端地址，默认 127.0.0.1（真机联调填手机局域网 IP）
  --port <端口>        发起端端口，默认 8080
  --code <6位数字>     配对码；也可通过环境变量 AIRBOARD_CODE 提供
  --timeout <毫秒>     单步等待超时，默认 5000
  --skip-negative      跳过“错误配对码被拒绝”用例（避免消耗失败尝试次数）
  --edges              追加 6 个协议边界场景（HELLO_TIMEOUT / NOT_AUTHENTICATED /
                       UNSUPPORTED_VERSION / MESSAGE_TOO_LARGE / STROKE_NOT_OWNED / 二进制帧），
                       默认关闭；HELLO_TIMEOUT 需额外等待约 5 秒
  --verbose            失败时输出完整堆栈与更多诊断
  --help               显示本帮助

示例：
  cd protocol
  npm install --no-audit --no-fund
  node relay-regression.js --host 192.168.1.23 --port 8080 --code 246810
  node relay-regression.js --host 192.168.1.23 --port 8080 --code 246810 --edges
  AIRBOARD_CODE=002468 node relay-regression.js --host 127.0.0.1

说明：
  - 依赖 ws 包；Node.js >= 18。
  - 脚本会修改当前画布：开始与结束时各执行一次 clear_all，请在专用测试会话中运行。
  - 发起端需已开始共享并开启“允许浏览器标注”（/status 的 allowAnnotation=true）。
`);
}

function parseArgs(argv) {
  const result = { ...DEFAULTS };
  const needValue = (flag, index) => {
    if (index + 1 >= argv.length) throw new Error(`参数 ${flag} 缺少取值`);
    return argv[index + 1];
  };

  for (let i = 0; i < argv.length; i += 1) {
    let arg = argv[i];
    let inlineValue = null;
    if (arg.startsWith('--') && arg.includes('=')) {
      const eq = arg.indexOf('=');
      inlineValue = arg.slice(eq + 1);
      arg = arg.slice(0, eq);
    }
    const take = () => {
      if (inlineValue !== null) return inlineValue;
      const value = needValue(arg, i);
      i += 1;
      return value;
    };

    switch (arg) {
      case '--host':
        result.host = take();
        break;
      case '--port':
        result.port = Number(take());
        break;
      case '--code':
        result.code = take();
        break;
      case '--timeout':
        result.timeout = Number(take());
        break;
      case '--skip-negative':
        result.skipNegative = true;
        break;
      case '--edges':
        result.edges = true;
        break;
      case '--verbose':
        result.verbose = true;
        break;
      case '--help':
      case '-h':
        result.help = true;
        break;
      default:
        throw new Error(`未知参数：${argv[i]}`);
    }
  }

  if (result.help) return result;

  if (!result.host || typeof result.host !== 'string') throw new Error('--host 不能为空');
  if (!Number.isInteger(result.port) || result.port < 1 || result.port > 65535) {
    throw new Error(`--port 必须是 1..65535 的整数，当前为 ${result.port}`);
  }
  if (!/^\d{6}$/.test(result.code)) {
    throw new Error('缺少或非法的配对码：请通过 --code 246810 或环境变量 AIRBOARD_CODE 提供 6 位数字');
  }
  if (!Number.isFinite(result.timeout) || result.timeout < 500 || result.timeout > 60000) {
    throw new Error('--timeout 必须在 500..60000 毫秒之间');
  }
  return result;
}

// ============================================================================
// 输出辅助
// ============================================================================

const useColor = Boolean(process.stdout.isTTY) && !process.env.NO_COLOR;
const paint = (code, text) => (useColor ? `\x1b[${code}m${text}\x1b[0m` : String(text));
const green = (text) => paint('32', text);
const red = (text) => paint('31', text);
const yellow = (text) => paint('33', text);
const cyan = (text) => paint('36', text);
const dim = (text) => paint('2', text);
const bold = (text) => paint('1', text);

function printHeading(title) {
  console.log('');
  console.log(bold(cyan(title)));
  console.log(dim('─'.repeat(64)));
}

function shortJson(value, maxLength = 260) {
  let text;
  try {
    text = JSON.stringify(value);
  } catch (err) {
    text = String(value);
  }
  if (text === undefined) return 'undefined';
  return text.length > maxLength ? `${text.slice(0, maxLength)}…` : text;
}

// ============================================================================
// 断言辅助
// ============================================================================

function assert(condition, message) {
  if (!condition) throw new Error(message);
}

function assertEqual(actual, expected, message) {
  if (actual !== expected) {
    throw new Error(`${message}：期望 ${JSON.stringify(expected)}，实际 ${JSON.stringify(actual)}`);
  }
}

function assertPoint(actual, x, y, message) {
  assert(actual && typeof actual === 'object', `${message}：缺少 point`);
  const dx = Math.abs(actual.x - x);
  const dy = Math.abs(actual.y - y);
  assert(dx <= 1e-6 && dy <= 1e-6, `${message}：期望 (${x}, ${y})，实际 (${actual.x}, ${actual.y})`);
}

function assertUnique(values, message) {
  const unique = new Set(values);
  assertEqual(unique.size, values.length, message);
}

function assertSnapshotClients(snapshot, requiredIds, message) {
  assert(Array.isArray(snapshot.clients), `${message}：clients 应为数组`);
  const ids = snapshot.clients.map((client) => client && client.clientId);
  assert(ids.every((id) => typeof id === 'string' && id.length > 0), `${message}：clients 含非法 clientId`);
  assertUnique(ids, `${message}：clients 中 clientId 不应重复`);
  for (const id of requiredIds) {
    assert(ids.includes(id), `${message}：clients 应包含 ${id}`);
  }
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

// ============================================================================
// WebSocket 测试客户端
// ============================================================================

class WsPeer {
  constructor(label, url, timeoutMs) {
    this.label = label;
    this.url = url;
    this.timeoutMs = timeoutMs;
    this.ws = null;
    this.messages = [];
    this.waiters = [];
    this.closeWaiters = [];
    this.closed = null;
    this.lastError = null;
    this.snapshot = null;
    this.clientId = null;
  }

  open() {
    return new Promise((resolve, reject) => {
      const ws = new WebSocket(this.url);
      this.ws = ws;
      let settled = false;

      const cleanup = () => {
        ws.removeListener('open', onOpen);
        ws.removeListener('error', onError);
        ws.removeListener('close', onCloseBeforeOpen);
      };
      const onOpen = () => {
        if (settled) return;
        settled = true;
        cleanup();
        this._bindSocket();
        resolve(this);
      };
      const onError = (err) => {
        if (settled) return;
        settled = true;
        cleanup();
        reject(new Error(`${this.label}: 无法连接 ${this.url}（${err && err.message ? err.message : err}）`));
      };
      const onCloseBeforeOpen = (code, reasonBuf) => {
        if (settled) return;
        settled = true;
        cleanup();
        const reason = reasonBuf ? reasonBuf.toString() : '';
        reject(new Error(`${this.label}: 连接在打开前关闭（code=${code}${reason ? `, reason=${reason}` : ''}）`));
      };

      ws.once('open', onOpen);
      ws.once('error', onError);
      ws.once('close', onCloseBeforeOpen);
    });
  }

  _bindSocket() {
    const ws = this.ws;
    ws.on('message', (data, isBinary) => {
      if (isBinary) {
        this.messages.push({ type: '__binary__', size: data.length });
      } else {
        const text = data.toString('utf8');
        let message;
        try {
          message = JSON.parse(text);
        } catch (err) {
          message = { type: '__invalid_json__', raw: text.slice(0, 200) };
        }
        this.messages.push(message);
      }
      this._notifyWaiters();
    });

    ws.on('close', (code, reasonBuf) => {
      this.closed = { code, reason: reasonBuf ? reasonBuf.toString() : '' };
      this._notifyWaiters();

      const pending = this.waiters;
      this.waiters = [];
      for (const waiter of pending) {
        clearTimeout(waiter.timer);
        waiter.reject(new Error(
          `${this.label}: 连接已关闭（code=${code}），未等到「${waiter.description}」`,
        ));
      }

      const closeWaiters = this.closeWaiters;
      this.closeWaiters = [];
      for (const waiter of closeWaiters) {
        clearTimeout(waiter.timer);
        waiter.resolve(this.closed);
      }
    });

    ws.on('error', (err) => {
      this.lastError = err;
      // 之后必然触发 close，统一在 close 中收尾
    });
  }

  send(payload) {
    if (!this.ws || this.ws.readyState !== WebSocket.OPEN) {
      throw new Error(`${this.label}: 连接未处于 OPEN 状态，无法发送 ${payload && payload.type}`);
    }
    this.ws.send(JSON.stringify(payload));
  }

  sendMany(payloads) {
    for (const payload of payloads) this.send(payload);
  }

  /** 发送原始文本帧（不做 JSON 序列化，用于超长消息边界用例）。 */
  sendRaw(text) {
    if (!this.ws || this.ws.readyState !== WebSocket.OPEN) {
      throw new Error(`${this.label}: 连接未处于 OPEN 状态，无法发送原始文本`);
    }
    this.ws.send(text);
  }

  /** 发送二进制帧（用于二进制帧边界用例）。 */
  sendBinary(buffer) {
    if (!this.ws || this.ws.readyState !== WebSocket.OPEN) {
      throw new Error(`${this.label}: 连接未处于 OPEN 状态，无法发送二进制帧`);
    }
    this.ws.send(buffer, { binary: true });
  }

  /**
   * 移除已缓存且满足 predicate 的消息，避免后续 waitFor 命中历史消息（例如旧的 clear_ack）。
   */
  dropMessages(predicate) {
    this.messages = this.messages.filter((message) => !predicate(message));
  }

  /**
   * 等待一条满足 predicate 的服务端消息。
   * 先扫描已缓存消息（避免“发送后才注册等待器”的竞态），再注册等待器。
   */
  waitFor(predicate, description, timeoutMs = this.timeoutMs) {
    const existing = this.messages.find(predicate);
    if (existing) return Promise.resolve(existing);
    if (this.closed) {
      return Promise.reject(new Error(
        `${this.label}: 连接已关闭（code=${this.closed.code}），无法等待「${description}」`,
      ));
    }
    return new Promise((resolve, reject) => {
      const waiter = { predicate, description, resolve, reject, timer: null };
      waiter.timer = setTimeout(() => {
        this.waiters = this.waiters.filter((item) => item !== waiter);
        reject(new Error(`${this.label}: 等待「${description}」超时（${timeoutMs}ms）`));
      }, timeoutMs);
      this.waiters.push(waiter);
    });
  }

  _notifyWaiters() {
    if (this.waiters.length === 0) return;
    const pending = this.waiters.slice();
    for (const waiter of pending) {
      const message = this.messages.find(waiter.predicate);
      if (!message) continue;
      clearTimeout(waiter.timer);
      this.waiters = this.waiters.filter((item) => item !== waiter);
      waiter.resolve(message);
    }
  }

  waitClose(timeoutMs = this.timeoutMs) {
    if (this.closed) return Promise.resolve(this.closed);
    return new Promise((resolve, reject) => {
      const waiter = { resolve, reject, timer: null };
      waiter.timer = setTimeout(() => {
        this.closeWaiters = this.closeWaiters.filter((item) => item !== waiter);
        reject(new Error(`${this.label}: 等待连接关闭超时（${timeoutMs}ms）`));
      }, timeoutMs);
      this.closeWaiters.push(waiter);
    });
  }

  close() {
    if (!this.ws) return;
    try {
      if (this.ws.readyState === WebSocket.OPEN) this.ws.close(1000);
      else if (this.ws.readyState === WebSocket.CONNECTING) this.ws.terminate();
    } catch (err) {
      /* 清理阶段忽略关闭异常 */
    }
  }

  /** 模拟网络断开：直接销毁 TCP 连接，不发送 WebSocket Close 帧。 */
  terminate() {
    if (!this.ws) return;
    try {
      this.ws.terminate();
    } catch (err) {
      /* 清理阶段忽略 */
    }
  }
}

// ============================================================================
// 回归场景
// ============================================================================

let wsUrl = '';
let httpBase = '';
let runTag = '';
let passedCount = 0;
let skippedNegative = false;
const trackedPeers = [];

function makeStrokeId(name) {
  return `reg-${runTag}-${name}`;
}

function helloPayload({ code, clientId, name }) {
  const payload = { type: 'hello', protocolVersion: 1, code, name };
  if (clientId) payload.clientId = clientId;
  return payload;
}

/** 建立连接并完成 hello 握手；认证失败时抛出带错误码与关闭码的异常。 */
async function joinPeer(label, { clientId = null, name = null, timeoutMs = opts.timeout } = {}) {
  const peer = new WsPeer(label, wsUrl, timeoutMs);
  trackedPeers.push(peer);
  await peer.open();

  const outcome = peer.waitFor(
    (message) => message.type === 'state_snapshot' || message.type === 'error',
    'hello 应答（state_snapshot 或 error）',
  );
  peer.send(helloPayload({ code: opts.code, clientId, name: name || label }));

  const first = await outcome;
  if (first.type === 'error') {
    let closeCode = '未知';
    try {
      const closed = await peer.waitClose(Math.min(timeoutMs, 2000));
      closeCode = closed.code;
    } catch (err) {
      /* 忽略：仅用于错误信息 */
    }
    peer.terminate();
    throw new Error(`${label}: 认证失败 code=${first.code} message=${first.message || ''} 关闭码=${closeCode}`);
  }

  assertEqual(first.protocolVersion, 1, `${label}: state_snapshot.protocolVersion`);
  assert(typeof first.clientId === 'string' && first.clientId.length >= 8, `${label}: state_snapshot 缺少合法 clientId`);
  assert(Array.isArray(first.strokes), `${label}: state_snapshot.strokes 应为数组`);
  assert(Array.isArray(first.clients), `${label}: state_snapshot.clients 应为数组`);
  assert(typeof first.revision === 'number', `${label}: state_snapshot.revision 应为数字`);

  peer.snapshot = first;
  peer.clientId = first.clientId;
  return peer;
}

async function fetchFreshSnapshot(label) {
  const peer = await joinPeer(label);
  const snapshot = peer.snapshot;
  peer.terminate();
  return snapshot;
}

async function checkHealth() {
  const url = `${httpBase}/status`;
  let response;
  try {
    response = await fetch(url, {
      headers: { accept: 'application/json' },
      signal: AbortSignal.timeout(Math.min(5000, Math.max(1000, opts.timeout))),
    });
  } catch (err) {
    const cause = err && err.cause && err.cause.message ? err.cause.message : (err && err.message ? err.message : String(err));
    throw new Error(`无法请求 ${url}：${cause}。请确认发起端已开始共享、host/port 正确且处于同一局域网`);
  }
  assertEqual(response.status, 200, `GET /status 状态码`);
  let status;
  try {
    status = await response.json();
  } catch (err) {
    throw new Error('/status 返回的不是合法 JSON');
  }
  assert(status && typeof status === 'object', '/status 应返回 JSON 对象');
  assert(!Object.prototype.hasOwnProperty.call(status, 'pairingCode'), '/status 不应包含 pairingCode 字段');
  assertEqual(status.protocolVersion, 1, '/status.protocolVersion');
  assertEqual(status.running, true, '/status.running 应为 true（本地服务未启动）');
  assertEqual(
    status.allowAnnotation,
    true,
    '/status.allowAnnotation 应为 true（请先在发起端开启“允许浏览器标注”再运行回归）',
  );
  return status;
}

function relayPredicate(strokeId, event) {
  return (message) => message
    && message.type === 'draw_relay'
    && message.strokeId === strokeId
    && message.event === event;
}

function relayMessages(peer, strokeId) {
  return peer.messages.filter((message) => message
    && message.type === 'draw_relay'
    && message.strokeId === strokeId);
}

async function test(name, fn) {
  const started = Date.now();
  process.stdout.write(`  ${dim('▸')} ${name} ... `);
  try {
    await fn();
    passedCount += 1;
    console.log(`${green('PASS')} ${dim(`(${Date.now() - started}ms)`)}`);
  } catch (err) {
    console.log(red('FAIL'));
    err.message = `「${name}」失败：${err.message}`;
    throw err;
  }
}

async function runAll() {
  const health = await checkHealth();
  console.log(`  /status: ${health.app || 'AirBoard'} ${health.version || ''} · port=${health.port} · clients=${health.clients} · allowAnnotation=${health.allowAnnotation}`);
  if (health.frameAvailable === false) {
    console.log(yellow('  ! /status 显示当前无可用画面（frameAvailable=false）；不影响 WS 标注回归，但画面链路需按检查清单另行验证。'));
  }
  if (health.sharing === false) {
    console.log(yellow('  ! /status 显示尚未开始共享（sharing=false）；请确认发起端状态。'));
  }

  let primaryA = null;
  let primaryB = null;

  try {
    // ------------------------------------------------------------------
    // 1. 错误配对码被拒绝（认证负向用例）
    // ------------------------------------------------------------------
    if (opts.skipNegative) {
      skippedNegative = true;
      console.log(`  ${dim('▸')} 错误配对码被拒绝 ... ${yellow('SKIP')} ${dim('(--skip-negative)')}`);
    } else {
      await test('错误配对码被拒绝（INVALID_CODE / close 4001）', async () => {
        const wrongCode = ((Number(opts.code) + 1) % 1000000).toString().padStart(6, '0');
        const badPeer = new WsPeer('错误配对码客户端', wsUrl, opts.timeout);
        trackedPeers.push(badPeer);
        await badPeer.open();
        const errorWait = badPeer.waitFor((message) => message.type === 'error', 'error 消息');
        badPeer.send(helloPayload({ code: wrongCode, name: 'negative-auth' }));
        const errorMessage = await errorWait;
        assertEqual(errorMessage.code, 'INVALID_CODE', '错误配对码的 error.code');
        const closed = await badPeer.waitClose(2000);
        assertEqual(closed.code, 4001, '错误配对码的 WebSocket 关闭码');
        assert(
          !badPeer.messages.some((message) => message.type === 'state_snapshot'),
          '错误配对码不应收到 state_snapshot',
        );
        badPeer.terminate();
      });
    }

    // ------------------------------------------------------------------
    // 2. 建立 A / B / C 三个客户端，并清空初始画布
    // ------------------------------------------------------------------
    primaryA = await joinPeer('客户端 A');
    const initialClearWait = primaryA.waitFor(
      (message) => message.type === 'clear_ack' && message.by === primaryA.clientId,
      '初始 clear_ack',
    );
    primaryA.send({ type: 'clear_all' });
    await initialClearWait;

    primaryB = await joinPeer('客户端 B');
    const peerC = await joinPeer('客户端 C');

    await test('初始快照与客户端登记', async () => {
      assertEqual(primaryB.snapshot.strokes.length, 0, '清空后 B 的初始快照应为空画布');
      assertEqual(peerC.snapshot.strokes.length, 0, '清空后 C 的初始快照应为空画布');
      assertSnapshotClients(primaryB.snapshot, [primaryA.clientId, primaryB.clientId], 'B 的快照客户端列表');
      assertSnapshotClients(peerC.snapshot, [primaryA.clientId, primaryB.clientId, peerC.clientId], 'C 的快照客户端列表');
    });

    // ------------------------------------------------------------------
    // 3. 双客户端绘制互看
    // ------------------------------------------------------------------
    const penA = makeStrokeId('pen-0001');
    const rectB = makeStrokeId('rect-0001');

    await test('双客户端绘制互看（pen / rect / 线宽 / clientId 回填 / 不回显发送者）', async () => {
      const bWaiters = {
        start: primaryB.waitFor(relayPredicate(penA, 'start'), 'B 收到 A 的 draw_relay start'),
        move1: primaryB.waitFor(relayPredicate(penA, 'move'), 'B 收到 A 的 draw_relay move #1'),
        end: primaryB.waitFor(relayPredicate(penA, 'end'), 'B 收到 A 的 draw_relay end'),
      };
      primaryA.sendMany([
        { type: 'draw_start', strokeId: penA, tool: 'pen', lineWidth: 2, color: '#007aff', point: { x: 0.1, y: 0.1 } },
        { type: 'draw_move', strokeId: penA, point: { x: 0.2, y: 0.2 } },
        { type: 'draw_move', strokeId: penA, point: { x: 0.3, y: 0.25 } },
        { type: 'draw_end', strokeId: penA, point: { x: 0.35, y: 0.3 } },
      ]);
      const [bStart, bMove, bEnd] = await Promise.all([bWaiters.start, bWaiters.move1, bWaiters.end]);

      // 注：两次 move 事件都可能被第一个 move 等待器匹配；这里按消息顺序过滤断言全部增量。
      const bPenRelays = relayMessages(primaryB, penA);
      assertEqual(bPenRelays.length, 4, 'B 应收到 A 的 4 条 draw_relay（start + 2×move + end）');
      assertEqual(bPenRelays[0].event, 'start', 'pen 第 1 条 relay 事件');
      assertEqual(bPenRelays[1].event, 'move', 'pen 第 2 条 relay 事件');
      assertEqual(bPenRelays[2].event, 'move', 'pen 第 3 条 relay 事件');
      assertEqual(bPenRelays[3].event, 'end', 'pen 第 4 条 relay 事件');

      const startMsg = bStart;
      assertEqual(startMsg.clientId, primaryA.clientId, 'pen relay.clientId 应为 A 的真实 clientId');
      assertEqual(startMsg.tool, 'pen', 'pen relay start.tool');
      assertEqual(startMsg.lineWidth, 2, 'pen relay start.lineWidth');
      assertEqual(startMsg.color, '#007AFF', 'pen relay start.color 应为规范化大写');
      assertPoint(startMsg.point, 0.1, 0.1, 'pen start.point');
      assertPoint(bMove.point, 0.2, 0.2, 'pen 第一条 move.point');
      assertPoint(bPenRelays[2].point, 0.3, 0.25, 'pen 第二条 move.point');
      assertPoint(bEnd.point, 0.35, 0.3, 'pen end.point');
      for (let i = 1; i < bPenRelays.length; i += 1) {
        assert(
          bPenRelays[i].revision > bPenRelays[i - 1].revision,
          `draw_relay.revision 应严格递增：${bPenRelays[i - 1].revision} -> ${bPenRelays[i].revision}`,
        );
      }
      assert(
        !primaryA.messages.some((message) => message && message.type === 'draw_relay' && message.strokeId === penA),
        '发送者 A 不应收到自己笔画 pen 的 draw_relay',
      );

      // C 也应收到广播（这里只确认 end 事件）
      const cWaitPenEnd = peerC.waitFor(relayPredicate(penA, 'end'), 'C 收到 pen 的 draw_relay end');
      await cWaitPenEnd; // 已缓存则立即返回

      // B 绘制矩形（粗线 8），A / C 观察
      const aWaiters = {
        start: primaryA.waitFor(relayPredicate(rectB, 'start'), 'A 收到 B 的 draw_relay start'),
        end: primaryA.waitFor(relayPredicate(rectB, 'end'), 'A 收到 B 的 draw_relay end'),
      };
      const cWaitRectEnd = peerC.waitFor(relayPredicate(rectB, 'end'), 'C 收到 rect 的 draw_relay end');
      primaryB.sendMany([
        { type: 'draw_start', strokeId: rectB, tool: 'rect', lineWidth: 8, color: 'not-a-color', point: { x: 0.2, y: 0.3 } },
        { type: 'draw_move', strokeId: rectB, point: { x: 0.5, y: 0.6 } },
        { type: 'draw_end', strokeId: rectB, point: { x: 0.6, y: 0.7 } },
      ]);
      const [aRectStart, aRectEnd] = await Promise.all([aWaiters.start, aWaiters.end, cWaitRectEnd]);
      const aRectRelays = relayMessages(primaryA, rectB);
      assertEqual(aRectRelays.length, 3, 'A 应收到 B 的 3 条 draw_relay（start + move + end）');
      assertEqual(aRectStart.clientId, primaryB.clientId, 'rect relay.clientId 应为 B 的真实 clientId');
      assertEqual(aRectStart.tool, 'rect', 'rect relay start.tool');
      assertEqual(aRectStart.lineWidth, 8, 'rect relay start.lineWidth');
      assertEqual(aRectStart.color, '#FF6B35', 'rect 非法 color 应回退默认 accent');
      assertPoint(aRectStart.point, 0.2, 0.3, 'rect start.point');
      assertPoint(aRectRelays[1].point, 0.5, 0.6, 'rect move.point');
      assertPoint(aRectEnd.point, 0.6, 0.7, 'rect end.point');
      assert(
        !primaryB.messages.some((message) => message && message.type === 'draw_relay' && message.strokeId === rectB),
        '发送者 B 不应收到自己笔画 rect 的 draw_relay',
      );
    });

    // ------------------------------------------------------------------
    // 4. 新客户端加入收到完整快照
    // ------------------------------------------------------------------
    await test('新客户端加入收到 state_snapshot（已有笔画 + 在线客户端）', async () => {
      const peerD = await joinPeer('客户端 D');
      const snapshot = peerD.snapshot;
      const ids = snapshot.strokes.map((stroke) => stroke.strokeId);
      assertEqual(ids.length, 2, 'D 快照应包含 2 条已完成笔画');
      assertEqual(ids[0], penA, 'D 快照第 1 条笔画顺序');
      assertEqual(ids[1], rectB, 'D 快照第 2 条笔画顺序');
      assertUnique(ids, 'D 快照 strokeId 不应重复');

      const penStroke = snapshot.strokes[0];
      assertEqual(penStroke.clientId, primaryA.clientId, 'pen 快照 clientId');
      assertEqual(penStroke.tool, 'pen', 'pen 快照 tool');
      assertEqual(penStroke.lineWidth, 2, 'pen 快照 lineWidth');
      assertEqual(penStroke.color, '#007AFF', 'pen 快照 color');
      assertEqual(penStroke.finished, true, 'pen 快照 finished');
      assertEqual(penStroke.points.length, 4, 'pen 快照 points 数量');
      assertPoint(penStroke.points[0], 0.1, 0.1, 'pen 快照首点');
      assertPoint(penStroke.points[3], 0.35, 0.3, 'pen 快照末点');

      const rectStroke = snapshot.strokes[1];
      assertEqual(rectStroke.clientId, primaryB.clientId, 'rect 快照 clientId');
      assertEqual(rectStroke.tool, 'rect', 'rect 快照 tool');
      assertEqual(rectStroke.lineWidth, 8, 'rect 快照 lineWidth');
      assertEqual(
        rectStroke.color === undefined ? '#FF6B35' : rectStroke.color,
        '#FF6B35',
        'rect 快照 color 应为默认 accent（默认色可省略编码）',
      );
      assertEqual(rectStroke.finished, true, 'rect 快照 finished');
      assertEqual(rectStroke.points.length, 2, 'rect 快照 points 数量应为 2（起点、终点）');
      assertPoint(rectStroke.points[1], 0.6, 0.7, 'rect 快照终点');

      assertSnapshotClients(
        snapshot,
        [primaryA.clientId, primaryB.clientId, peerC.clientId, peerD.clientId],
        'D 的快照客户端列表',
      );
    });

    // D 保留用于后续广播观察
    const peerD = trackedPeers[trackedPeers.length - 1];

    // ------------------------------------------------------------------
    // 5. 撤销
    // ------------------------------------------------------------------
    await test('撤销仅移除请求者最近一条已完成笔画，并同步到所有端', async () => {
      const observers = [primaryA, primaryB, peerC, peerD];
      const ackWaiters = observers.map((peer) => peer.waitFor(
        (message) => message
          && message.type === 'undo_ack'
          && message.clientId === primaryB.clientId
          && message.removedStrokeId === rectB,
        `${peer.label} 收到 B 的 undo_ack(removedStrokeId=${rectB})`,
      ));

      primaryB.send({ type: 'undo' });
      const acks = await Promise.all(ackWaiters);
      for (const ack of acks) {
        assert(ack.revision > 0, 'undo_ack.revision 应为正数');
      }

      // 新观察者快照：B 的 rect 已移除，A 的 pen 保留
      const snapshot = await fetchFreshSnapshot('客户端 E（撤销后快照）');
      const ids = snapshot.strokes.map((stroke) => stroke.strokeId);
      assert(!ids.includes(rectB), '撤销后快照不应包含被撤销的 rect');
      assert(ids.includes(penA), '撤销 B 的笔画不应影响 A 的 pen');
      assertUnique(ids, '撤销后快照 strokeId 不应重复');

      // 无操作撤销：A 指定撤销一个已不存在的目标，仅 A 收到 removedStrokeId=null
      const noopWait = primaryA.waitFor(
        (message) => message
          && message.type === 'undo_ack'
          && message.clientId === primaryA.clientId
          && (message.removedStrokeId === null || message.removedStrokeId === undefined)
          && message.revision >= acks[0].revision,
        'A 收到无操作 undo_ack',
      );
      primaryA.send({ type: 'undo', targetStrokeId: rectB });
      const noop = await noopWait;
      assert(noop.removedStrokeId === null || noop.removedStrokeId === undefined, '无操作 undo_ack.removedStrokeId 应为空');
    });

    // ------------------------------------------------------------------
    // 6. 清空
    // ------------------------------------------------------------------
    await test('清空广播 clear_ack、快照为空且清空后不可撤销', async () => {
      const observers = [primaryA, primaryB, peerC, peerD];
      // 丢弃初始化阶段缓存的旧 clear_ack（空画布清空时 revision 为 0），只等待本次清空的确认
      observers.forEach((peer) => {
        peer.dropMessages((message) => message && message.type === 'clear_ack');
      });
      const ackWaiters = observers.map((peer) => peer.waitFor(
        (message) => message
          && message.type === 'clear_ack'
          && message.by === primaryA.clientId,
        `${peer.label} 收到 A 的 clear_ack`,
      ));

      primaryA.send({ type: 'clear_all' });
      const acks = await Promise.all(ackWaiters);
      for (const ack of acks) {
        assert(ack.revision > 0, 'clear_ack.revision 应为正数');
      }

      const snapshot = await fetchFreshSnapshot('客户端 F（清空后快照）');
      assertEqual(snapshot.strokes.length, 0, '清空后新客户端快照应为空画布');

      // 清空历史不进入撤销栈：随后 undo 只能是无操作
      const noopWait = primaryA.waitFor(
        (message) => message
          && message.type === 'undo_ack'
          && message.clientId === primaryA.clientId
          && (message.removedStrokeId === null || message.removedStrokeId === undefined)
          && message.revision >= acks[0].revision,
        '清空后的无操作 undo_ack',
      );
      primaryA.send({ type: 'undo' });
      await noopWait;
    });

    // ------------------------------------------------------------------
    // 7. 断线重连：同一 clientId 的幂等与不重复渲染
    // ------------------------------------------------------------------
    const reconnectStroke = makeStrokeId('reconnect-0001');
    const afterReconnectStroke = makeStrokeId('after-reconnect-0001');
    let reconnectedA = null;

    await test('断线重连（同一 clientId 接管、快照不重复、继续绘制归属一致）', async () => {
      // A 在断线前画一条笔画，并确保 B 收到 end（服务端已提交）
      const bBeforeEnd = primaryB.waitFor(relayPredicate(reconnectStroke, 'end'), 'B 收到断线前笔画的 end');
      primaryA.sendMany([
        { type: 'draw_start', strokeId: reconnectStroke, tool: 'pen', lineWidth: 4, point: { x: 0.4, y: 0.4 } },
        { type: 'draw_move', strokeId: reconnectStroke, point: { x: 0.45, y: 0.45 } },
        { type: 'draw_end', strokeId: reconnectStroke, point: { x: 0.5, y: 0.5 } },
      ]);
      await bBeforeEnd;

      const originalClientId = primaryA.clientId;

      // 模拟断网：直接销毁底层连接，等待服务端清理该连接
      primaryA.terminate();
      await sleep(250);

      // 用同一 clientId 重连
      reconnectedA = await joinPeer('客户端 A（重连）', {
        clientId: originalClientId,
        name: '客户端 A（重连）',
      });
      primaryA = reconnectedA;

      assertEqual(reconnectedA.snapshot.clientId, originalClientId, '重连后 state_snapshot.clientId 应保持原值');
      assertSnapshotClients(
        reconnectedA.snapshot,
        [originalClientId, primaryB.clientId, peerC.clientId],
        '重连后的客户端列表',
      );
      const clientIdOccurrences = reconnectedA.snapshot.clients.filter(
        (client) => client.clientId === originalClientId,
      ).length;
      assertEqual(clientIdOccurrences, 1, '重连后在线列表同一 clientId 只能出现一次');

      const snapshotIds = reconnectedA.snapshot.strokes.map((stroke) => stroke.strokeId);
      assertUnique(snapshotIds, '重连快照中的 strokeId 不应重复');
      assertEqual(
        snapshotIds.filter((id) => id === reconnectStroke).length,
        1,
        '断线前已提交的笔画在重连快照中应恰好出现一次（不重复渲染）',
      );

      // 重连后再画一条，B 应收到归属同一 clientId 的增量
      const bAfterEnd = primaryB.waitFor(relayPredicate(afterReconnectStroke, 'end'), 'B 收到重连后新笔画的 end');
      reconnectedA.sendMany([
        { type: 'draw_start', strokeId: afterReconnectStroke, tool: 'arrow', lineWidth: 4, point: { x: 0.6, y: 0.3 } },
        { type: 'draw_move', strokeId: afterReconnectStroke, point: { x: 0.7, y: 0.4 } },
        { type: 'draw_end', strokeId: afterReconnectStroke, point: { x: 0.8, y: 0.5 } },
      ]);
      const afterEnd = await bAfterEnd;
      assertEqual(afterEnd.clientId, originalClientId, '重连后新笔画的 relay.clientId 应与原 clientId 一致');

      // 新观察者 G 的快照：旧笔画各一份，新笔画在列，无重复
      const snapshot = await fetchFreshSnapshot('客户端 G（重连后快照）');
      const ids = snapshot.strokes.map((stroke) => stroke.strokeId);
      assertUnique(ids, '重连后新客户端的快照 strokeId 不应重复');
      assertEqual(ids.filter((id) => id === reconnectStroke).length, 1, '重连后快照中 reconnectStroke 应恰好一份');
      assertEqual(ids.filter((id) => id === afterReconnectStroke).length, 1, '重连后快照中 afterReconnectStroke 应恰好一份');
      const arrow = snapshot.strokes.find((stroke) => stroke.strokeId === afterReconnectStroke);
      assert(arrow && arrow.clientId === originalClientId, '重连后新笔画应归属原 clientId');
      assertEqual(arrow.tool, 'arrow', '重连后新笔画 tool');
      assertEqual(arrow.points.length, 2, 'arrow 快照 points 数量应为 2');
      assertSnapshotClients(snapshot, [originalClientId, primaryB.clientId], '重连后新观察者的客户端列表');
      assertEqual(
        snapshot.clients.filter((client) => client.clientId === originalClientId).length,
        1,
        '重连后新观察者在线列表中同一 clientId 只能出现一次',
      );
    });

    // ------------------------------------------------------------------
    // 8. 清理画布（保持环境干净）
    // ------------------------------------------------------------------
    if (reconnectedA) primaryA = reconnectedA;
    await test('清理测试画布（clear_all）', async () => {
      primaryA.dropMessages((message) => message && message.type === 'clear_ack');
      const ackWait = primaryA.waitFor(
        (message) => message.type === 'clear_ack' && message.by === primaryA.clientId,
        '清理 clear_ack',
      );
      primaryA.send({ type: 'clear_all' });
      await ackWait;
    });

    // ------------------------------------------------------------------
    // 9. 可选：协议边界用例（--edges）
    // ------------------------------------------------------------------
    if (opts.edges) {
      await runEdges();
    }

    return 0;
  } finally {
    for (const peer of trackedPeers) {
      try { peer.terminate(); } catch (err) { /* ignore */ }
    }
  }
}

/** 建立裸连接（不发送 hello），用于握手阶段边界用例。 */
async function openBarePeer(label, timeoutMs = opts.timeout) {
  const peer = new WsPeer(label, wsUrl, timeoutMs);
  trackedPeers.push(peer);
  await peer.open();
  return peer;
}

/**
 * 协议边界场景（--edges，默认关闭）。
 * 全部断言对应 protocol/PROTOCOL.md 第 5.8 节错误码与关闭码；
 * 运行结束后保持画布为空（测试中创建的笔画会被清理）。
 */
async function runEdges() {
  printHeading('协议边界用例（--edges）');

  // E1. HELLO_TIMEOUT → error(HELLO_TIMEOUT) + close 4002
  await test('HELLO_TIMEOUT：连接后不发 hello，约 5 秒收到 error 并关闭 4002', async () => {
    const peer = await openBarePeer('超时客户端');
    // 服务端超时为 5000ms，等待窗口需留出调度余量
    const errorWait = peer.waitFor(
      (message) => message.type === 'error',
      'HELLO_TIMEOUT error',
      Math.max(peer.timeoutMs, 9000),
    );
    const errorMessage = await errorWait;
    assertEqual(errorMessage.code, 'HELLO_TIMEOUT', 'HELLO_TIMEOUT 的 error.code');
    assert(
      !peer.messages.some((message) => message && message.type === 'state_snapshot'),
      'HELLO_TIMEOUT 不应收到 state_snapshot',
    );
    const closed = await peer.waitClose(3000);
    assertEqual(closed.code, 4002, 'HELLO_TIMEOUT 的 WebSocket 关闭码');
    peer.terminate();
  });

  // E2. NOT_AUTHENTICATED → error + close 4001，且不写入 StrokeStore
  await test('NOT_AUTHENTICATED：未 hello 直接 draw_start，error + 关闭 4001 且不写入状态', async () => {
    const peer = await openBarePeer('未认证客户端');
    const strokeId = makeStrokeId('unauth-0001');
    const errorWait = peer.waitFor(
      (message) => message.type === 'error',
      'NOT_AUTHENTICATED error',
    );
    peer.send({ type: 'draw_start', strokeId, tool: 'pen', lineWidth: 2, point: { x: 0.1, y: 0.1 } });
    const errorMessage = await errorWait;
    assertEqual(errorMessage.code, 'NOT_AUTHENTICATED', '未认证 draw_start 的 error.code');
    assert(
      !peer.messages.some((message) => message && message.type === 'state_snapshot'),
      'NOT_AUTHENTICATED 不应收到 state_snapshot',
    );
    const closed = await peer.waitClose(3000);
    assertEqual(closed.code, 4001, 'NOT_AUTHENTICATED 的 WebSocket 关闭码');
    peer.terminate();

    const snapshot = await fetchFreshSnapshot('边界校验客户端（未认证后快照）');
    assert(
      !snapshot.strokes.some((stroke) => stroke.strokeId === strokeId),
      '未认证的 draw_start 不应写入 StrokeStore',
    );
  });

  // E3. UNSUPPORTED_VERSION → error + close 4001
  await test('UNSUPPORTED_VERSION：hello.protocolVersion=2 被拒绝并关闭 4001', async () => {
    const peer = await openBarePeer('版本不符客户端');
    const errorWait = peer.waitFor(
      (message) => message.type === 'error',
      'UNSUPPORTED_VERSION error',
    );
    peer.send({ type: 'hello', protocolVersion: 2, code: opts.code, name: 'edge-version' });
    const errorMessage = await errorWait;
    assertEqual(errorMessage.code, 'UNSUPPORTED_VERSION', '版本不符的 error.code');
    assert(
      !peer.messages.some((message) => message && message.type === 'state_snapshot'),
      'UNSUPPORTED_VERSION 不应收到 state_snapshot',
    );
    const closed = await peer.waitClose(3000);
    assertEqual(closed.code, 4001, 'UNSUPPORTED_VERSION 的 WebSocket 关闭码');
    peer.terminate();
  });

  // E4. MESSAGE_TOO_LARGE → error + close 4004
  await test('MESSAGE_TOO_LARGE：单条文本超过 64 KiB 被拒绝并关闭 4004', async () => {
    const peer = await joinPeer('超长消息客户端');
    const errorWait = peer.waitFor(
      (message) => message.type === 'error',
      'MESSAGE_TOO_LARGE error',
    );
    // 65536 字节上限 + 128 个 ASCII 字符
    peer.sendRaw('x'.repeat(65536 + 128));
    const errorMessage = await errorWait;
    assertEqual(errorMessage.code, 'MESSAGE_TOO_LARGE', '超长消息的 error.code');
    const closed = await peer.waitClose(3000);
    assertEqual(closed.code, 4004, 'MESSAGE_TOO_LARGE 的 WebSocket 关闭码');
    peer.terminate();
  });

  // E5. STROKE_NOT_OWNED → error，状态不变
  await test('STROKE_NOT_OWNED：B 对 A 的笔画发送 draw_move / draw_end 被拒绝且状态不变', async () => {
    const owner = await joinPeer('边界笔画所有者');
    const intruder = await joinPeer('边界越权客户端');
    const strokeId = makeStrokeId('owned-0001');
    const relayWait = intruder.waitFor(
      relayPredicate(strokeId, 'start'),
      '越权观察者收到所有者的 draw_relay start',
    );
    owner.send({
      type: 'draw_start',
      strokeId,
      tool: 'pen',
      lineWidth: 4,
      point: { x: 0.2, y: 0.2 },
    });
    await relayWait;

    const before = await fetchFreshSnapshot('边界校验客户端（越权前快照）');
    const beforeStroke = before.strokes.find((stroke) => stroke.strokeId === strokeId);
    assert(beforeStroke, '越权前应存在目标笔画');
    assertEqual(beforeStroke.finished, false, '目标笔画应仍处于进行中');
    assertEqual(beforeStroke.points.length, 1, '越权前目标笔画点数');

    const moveErrorWait = intruder.waitFor(
      (message) => message.type === 'error' && message.code === 'STROKE_NOT_OWNED',
      'draw_move 的 STROKE_NOT_OWNED',
    );
    intruder.send({ type: 'draw_move', strokeId, point: { x: 0.6, y: 0.6 } });
    const moveError = await moveErrorWait;
    assertEqual(moveError.code, 'STROKE_NOT_OWNED', '越权 draw_move 的 error.code');

    // 丢弃已命中的 move 错误，避免 end 等待器再次命中同一条缓存消息
    intruder.dropMessages((message) => message && message.type === 'error' && message.code === 'STROKE_NOT_OWNED');
    const endErrorWait = intruder.waitFor(
      (message) => message.type === 'error' && message.code === 'STROKE_NOT_OWNED',
      'draw_end 的 STROKE_NOT_OWNED',
    );
    intruder.send({ type: 'draw_end', strokeId, point: { x: 0.7, y: 0.7 } });
    const endError = await endErrorWait;
    assertEqual(endError.code, 'STROKE_NOT_OWNED', '越权 draw_end 的 error.code');

    const after = await fetchFreshSnapshot('边界校验客户端（越权后快照）');
    const afterStroke = after.strokes.find((stroke) => stroke.strokeId === strokeId);
    assert(afterStroke, '越权后目标笔画仍应存在');
    assertEqual(after.revision, before.revision, '越权请求不应改变 revision');
    assertEqual(afterStroke.finished, false, '越权 draw_end 不应结束他人笔画');
    assertEqual(afterStroke.points.length, 1, '越权请求不应追加点');
    assertPoint(afterStroke.points[0], 0.2, 0.2, '越权后笔画首点应保持不变');
    assertEqual(afterStroke.clientId, owner.clientId, '目标笔画归属应保持不变');
    assert(
      relayMessages(intruder, strokeId).every((message) => message.event === 'start'),
      '越权请求不应产生新的 draw_relay',
    );

    // 清理：所有者清空画布
    const clearWait = owner.waitFor(
      (message) => message.type === 'clear_ack' && message.by === owner.clientId,
      '边界清理 clear_ack',
    );
    owner.send({ type: 'clear_all' });
    await clearWait;
  });

  // E6. 二进制帧：已认证连接 INVALID_MESSAGE 且保持连接
  await test('二进制帧：已认证连接返回 INVALID_MESSAGE 且保持连接可用', async () => {
    const peer = await joinPeer('二进制帧客户端');
    const errorWait = peer.waitFor(
      (message) => message.type === 'error' && message.code === 'INVALID_MESSAGE',
      '二进制帧的 INVALID_MESSAGE',
    );
    peer.sendBinary(Buffer.from([0x00, 0x01, 0x02, 0x03]));
    const errorMessage = await errorWait;
    assertEqual(errorMessage.code, 'INVALID_MESSAGE', '二进制帧的 error.code');
    assert(!peer.closed, '二进制帧不应导致连接关闭');

    // 连接仍可处理后续文本消息
    peer.dropMessages((message) => message && message.type === 'clear_ack');
    const ackWait = peer.waitFor(
      (message) => message.type === 'clear_ack' && message.by === peer.clientId,
      '二进制帧之后连接的 clear_ack',
    );
    peer.send({ type: 'clear_all' });
    await ackWait;
    peer.close();
  });
}

function printDiagnostics() {
  if (trackedPeers.length === 0) return;
  console.log('');
  console.log(dim('最近消息诊断（每个客户端最多 5 条）：'));
  for (const peer of trackedPeers) {
    const closedInfo = peer.closed ? `closed=${peer.closed.code}` : 'open/unknown';
    console.log(dim(`  [${peer.label}] clientId=${peer.clientId || '-'} ${closedInfo} messages=${peer.messages.length}`));
    const tail = opts.verbose ? peer.messages.slice(-10) : peer.messages.slice(-5);
    for (const message of tail) {
      console.log(dim(`    ${shortJson(message, opts.verbose ? 500 : 260)}`));
    }
  }
}

async function main() {
  try {
    opts = parseArgs(process.argv.slice(2));
  } catch (err) {
    console.error(red(`参数错误：${err.message}`));
    console.error('');
    printUsage();
    process.exitCode = 2;
    return;
  }

  if (opts.help) {
    printUsage();
    return;
  }

  httpBase = `http://${opts.host}:${opts.port}`;
  wsUrl = `ws://${opts.host}:${opts.port}/ws`;
  runTag = randomBytes(2).toString('hex');

  printHeading('AirBoard 协议回归（protocol v1）');
  console.log(`  目标：${cyan(wsUrl)}  ${dim(`（HTTP ${httpBase}）`)}`);
  console.log(`  配对码：${'*'.repeat(opts.code.length)}  ·  超时：${opts.timeout}ms  ·  运行标识：${runTag}${opts.edges ? '  ·  边界用例：开启（--edges）' : ''}`);
  console.log(yellow('  注意：脚本会在开始与结束时清空画布，请仅在专用测试会话中运行，测试期间不要手动绘制。'));
  console.log('');

  let failure = null;
  try {
    await runAll();
  } catch (err) {
    failure = err;
  }

  console.log('');
  console.log(dim('─'.repeat(64)));
  if (failure) {
    const failureMessage = failure && failure.message ? failure.message : String(failure);
    console.log(red(bold(`✗ 回归失败：${failureMessage}`)));
    console.log(`  已通过 ${passedCount} 项；失败 1 项。`);
    if (opts.verbose && failure.stack) console.log(failure.stack);
    printDiagnostics();
    process.exitCode = 1;
  } else {
    console.log(green(bold(`✓ 全部通过：${passedCount} 项`)));
    if (skippedNegative) console.log(yellow('  （已跳过错误配对码用例）'));
    if (opts.edges) {
      console.log(dim('  --edges 已覆盖：HELLO_TIMEOUT、NOT_AUTHENTICATED、UNSUPPORTED_VERSION、MESSAGE_TOO_LARGE、'));
      console.log(dim('  STROKE_NOT_OWNED、二进制帧。'));
      console.log(dim('  仍需人工验证：permission_update 切换、认证限流、畸形 JSON、重复 strokeId、越权撤销等，'));
      console.log(dim('  见 docs/DEVICE_TEST_CHECKLIST.md 第 4.2 节。'));
    } else {
      console.log(dim('  未自动覆盖（可加 --edges 覆盖前 6 项）：HELLO_TIMEOUT、NOT_AUTHENTICATED、UNSUPPORTED_VERSION、'));
      console.log(dim('  MESSAGE_TOO_LARGE、STROKE_NOT_OWNED、二进制帧；permission_update 切换、认证限流、畸形 JSON、'));
      console.log(dim('  重复 strokeId、越权撤销等，见 docs/DEVICE_TEST_CHECKLIST.md 第 4.2 节。'));
    }
    process.exitCode = 0;
  }
}

main().catch((err) => {
  console.error(red(`脚本未捕获异常：${err && err.stack ? err.stack : err}`));
  process.exitCode = 1;
});
