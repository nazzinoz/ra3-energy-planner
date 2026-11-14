// Server HTTP: phục vụ giao diện, đẩy tiến độ tìm kiếm qua SSE (/events), nhận lệnh chạy, tạm dừng,
// tiếp tục, dừng, và lưu bố cục tốt nhất của mỗi cấu hình vào results/<khoá>.json.
import http from 'node:http';
import fs from 'node:fs/promises';
import path from 'node:path';
import { Worker } from 'node:worker_threads';
import { fileURLToPath } from 'node:url';
import {
  normalizeInput, inputKey, toPieces, ceilingOf, baseEnergyOf, evaluateLayout, layoutToText,
  ASSUMPTIONS, BUILDING_BY_ID,
} from './public/model.js';

const ROOT = path.dirname(fileURLToPath(import.meta.url));
const PUBLIC_DIR = path.join(ROOT, 'public');
const RESULTS_DIR = path.join(ROOT, 'results');
const PORT = Number(process.env.PORT) || 4317;
const DATA_SOURCE = 'Arknights CN gamedata (Kengxxiao/ArknightsGameData), topic sandbox_2; English names from ArknightsAssets/ArknightsGamedata';

const clients = new Set();
let run = null;   // lượt đang chạy hoặc vừa chạy xong

function broadcast(event, data) {
  const payload = `event: ${event}\ndata: ${JSON.stringify(data)}\n\n`;
  for (const res of clients) res.write(payload);
}

function snapshot() {
  if (!run) return null;
  const { worker, control, ...rest } = run;
  return rest;
}

async function readResult(key) {
  try {
    return JSON.parse(await fs.readFile(path.join(RESULTS_DIR, `${key}.json`), 'utf8'));
  } catch {
    return null;
  }
}

// Ghi kết quả của lượt hiện tại. Không ghi đè một kết quả đã lưu có năng lượng cao hơn; giữ cờ proven
// nếu file cũ đã chứng minh cùng mức năng lượng.
async function saveResult(current) {
  if (!current.best) return;
  const previous = await readResult(current.key);
  if (previous && previous.energy > current.best.energy + 1e-9) return;
  const proven = !!(current.proven || (previous?.proven && Math.abs(previous.energy - current.best.energy) < 1e-9));
  const progress = current.progress || {};
  const round = x => Math.round(x * 1e6) / 1e6;
  const result = {
    key: current.key,
    buildings: current.input.buildings.map(b => ({ ...b, name: BUILDING_BY_ID[b.id].name })),
    baseLevel: current.input.baseLevel,
    energy: round(current.best.energy),
    baseEnergy: round(current.baseEnergy),
    ceiling: round(current.ceiling),
    upperBound: round(current.upperBound),
    upperBoundSource: current.upperBoundSource,
    gap: round(current.upperBound - current.best.energy),
    proven,
    provenBy: proven ? (current.provenBy || previous?.provenBy) : null,
    layout: current.best.layout,
    layoutText: layoutToText(current.best.layout),
    search: {
      nodes: progress.nodes || 0,
      doneLog10: progress.doneLog ?? null,
      totalLog10: progress.totalLog ?? null,
    },
    assumptions: ASSUMPTIONS,
    dataSource: DATA_SOURCE,
    updatedAt: new Date().toISOString(),
  };
  await fs.mkdir(RESULTS_DIR, { recursive: true });
  const file = path.join(RESULTS_DIR, `${current.key}.json`);
  await fs.writeFile(`${file}.tmp`, JSON.stringify(result, null, 2));
  await fs.rename(`${file}.tmp`, file);
  broadcast('saved', { key: current.key });
}

async function stopRun(status) {
  if (!run || !run.worker) return;
  const current = run;
  current.worker.removeAllListeners();
  await current.worker.terminate();
  current.worker = null;
  if (current.status === 'running' || current.status === 'paused') current.status = status;
  await saveResult(current);
  broadcast('state', snapshot());
}

async function startRun(rawInput) {
  await stopRun('stopped');
  const input = normalizeInput(rawInput);
  const key = inputKey(input);
  const pieces = toPieces(input);
  const saved = await readResult(key);
  const control = new SharedArrayBuffer(4);
  const worker = new Worker(new URL('./solver/worker.js', import.meta.url), {
    workerData: { input, savedLayout: saved?.layout || null, control },
  });
  const current = run = {
    key, input, worker, control, status: 'running', phase: 'seed', progress: null, best: null,
    ceiling: ceilingOf(pieces), baseEnergy: baseEnergyOf(pieces), proven: !!saved?.proven, provenBy: saved?.provenBy || null,
    upperBound: saved?.proven ? saved.upperBound : ceilingOf(pieces),
    upperBoundSource: saved?.proven ? (saved.upperBoundSource || 'ceiling') : 'ceiling',
    startedAt: new Date().toISOString(),
  };
  worker.on('message', async message => {
    if (run !== current) return;
    if (message.type === 'progress') {
      current.phase = message.phase;
      current.progress = message;
      broadcast('progress', message);
    } else if (message.type === 'best') {
      current.best = { energy: message.energy, layout: message.layout, source: message.source, evaluation: evaluateLayout(message.layout) };
      broadcast('best', current.best);
      await saveResult(current);
    } else if (message.type === 'bound') {
      current.upperBound = message.upperBound;
      current.upperBoundSource = message.source;
      current.boundTimedOut = !!message.timedOut;
      broadcast('state', snapshot());
    } else if (message.type === 'done') {
      current.status = 'done';
      current.proven = message.proven;
      current.provenBy = message.provenBy;
      if (message.upperBound !== undefined) current.upperBound = message.upperBound;
      await saveResult(current);
      broadcast('state', snapshot());
      current.worker = null;
    } else if (message.type === 'error') {
      current.status = 'error';
      current.error = message.message;
      broadcast('state', snapshot());
    }
  });
  worker.on('error', error => {
    if (run !== current) return;
    current.status = 'error';
    current.error = String(error?.stack || error);
    broadcast('state', snapshot());
  });
  broadcast('state', snapshot());
}

async function listResults() {
  let files = [];
  try { files = await fs.readdir(RESULTS_DIR); } catch { return []; }
  const results = [];
  for (const file of files.filter(f => f.endsWith('.json'))) {
    const r = await readResult(file.slice(0, -5));
    if (r) results.push({ key: r.key, baseLevel: r.baseLevel, energy: r.energy, upperBound: r.upperBound, proven: r.proven, provenBy: r.provenBy, updatedAt: r.updatedAt });
  }
  return results.sort((a, b) => (a.baseLevel - b.baseLevel) || a.key.localeCompare(b.key));
}

function sendJson(res, status, data) {
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8' });
  res.end(JSON.stringify(data));
}

async function readBody(req) {
  const chunks = [];
  for await (const chunk of req) chunks.push(chunk);
  const text = Buffer.concat(chunks).toString('utf8');
  return text ? JSON.parse(text) : {};
}

const CONTENT_TYPES = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8' };

async function serveStatic(res, urlPath) {
  const relative = urlPath === '/' ? 'index.html' : urlPath.slice(1);
  const file = path.resolve(PUBLIC_DIR, relative);
  if (!file.startsWith(PUBLIC_DIR + path.sep)) return sendJson(res, 403, { error: 'forbidden' });
  try {
    const content = await fs.readFile(file);
    res.writeHead(200, { 'Content-Type': CONTENT_TYPES[path.extname(file)] || 'application/octet-stream' });
    res.end(content);
  } catch {
    sendJson(res, 404, { error: 'not found' });
  }
}

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, `http://${req.headers.host}`);
  try {
    if (req.method === 'GET' && url.pathname === '/events') {
      res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache', Connection: 'keep-alive' });
      res.write(`event: state\ndata: ${JSON.stringify(snapshot())}\n\n`);
      if (run?.best) res.write(`event: best\ndata: ${JSON.stringify(run.best)}\n\n`);
      if (run?.progress) res.write(`event: progress\ndata: ${JSON.stringify(run.progress)}\n\n`);
      clients.add(res);
      req.on('close', () => clients.delete(res));
      return;
    }
    if (req.method === 'POST' && url.pathname === '/api/start') {
      await startRun(await readBody(req));
      return sendJson(res, 200, snapshot());
    }
    if (req.method === 'POST' && url.pathname === '/api/pause') {
      if (run?.worker && run.status === 'running') {
        Atomics.store(new Int32Array(run.control), 0, 1);
        run.status = 'paused';
        await saveResult(run);
        broadcast('state', snapshot());
      }
      return sendJson(res, 200, snapshot());
    }
    if (req.method === 'POST' && url.pathname === '/api/resume') {
      if (run?.worker && run.status === 'paused') {
        const flags = new Int32Array(run.control);
        Atomics.store(flags, 0, 0);
        Atomics.notify(flags, 0);
        run.status = 'running';
        broadcast('state', snapshot());
      }
      return sendJson(res, 200, snapshot());
    }
    if (req.method === 'POST' && url.pathname === '/api/stop') {
      await stopRun('stopped');
      return sendJson(res, 200, snapshot());
    }
    if (req.method === 'GET' && url.pathname === '/api/results') return sendJson(res, 200, await listResults());
    if (req.method === 'GET' && url.pathname.startsWith('/api/results/')) {
      const key = decodeURIComponent(url.pathname.slice('/api/results/'.length));
      const result = /^[\w.-]+$/.test(key) ? await readResult(key) : null;
      return result ? sendJson(res, 200, result) : sendJson(res, 404, { error: 'not found' });
    }
    if (req.method === 'GET') return serveStatic(res, url.pathname);
    sendJson(res, 405, { error: 'method not allowed' });
  } catch (error) {
    sendJson(res, 500, { error: String(error?.message || error) });
  }
});

server.listen(PORT, '127.0.0.1', () => {
  console.log(`RA3 Energy Planner: http://localhost:${PORT}`);
});

// Lưu kết quả trước khi thoát bằng Ctrl+C.
process.on('SIGINT', async () => {
  await stopRun('stopped');
  process.exit(0);
});
