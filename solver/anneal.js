// Simulated annealing để có nhanh một bố cục tốt làm mốc ban đầu cho bộ duyệt (search.js). Mốc càng
// cao thì bộ duyệt cắt được càng nhiều nhánh. Kết quả ở đây không được coi là tối ưu.
import { GRID_WIDTH, GRID_HEIGHT } from '../public/model.js';

function mulberry32(seed) {
  return function () {
    seed |= 0; seed = seed + 0x6D2B79F5 | 0;
    let t = Math.imul(seed ^ seed >>> 15, 1 | seed);
    t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t;
    return ((t ^ t >>> 14) >>> 0) / 4294967296;
  };
}
const popcount = m => (m & 1) + ((m >> 1) & 1) + ((m >> 2) & 1);

const CENTER_COST = 0.05;   // phạt nhẹ mỗi center, để bỏ center thừa
const SPREAD_COST = 0.01;   // phạt nhẹ theo chu vi khung bao, để cụm gọn

function buildProblem(pieces) {
  const refiners = [], amps = [];
  pieces.forEach((p, i) => (p.kind === 'refiner' ? refiners : amps).push(i));
  const estimatedCells = pieces.length + Math.ceil(refiners.length * 0.7) + 3;
  const side = Math.max(7, Math.ceil(Math.sqrt(estimatedCells * 1.8)) + 2);
  const neighbors = [];
  for (let cell = 0; cell < side * side; cell++) {
    const x = cell % side, y = (cell / side) | 0;
    neighbors.push([x > 0 ? cell - 1 : -1, x < side - 1 ? cell + 1 : -1, y > 0 ? cell - side : -1, y < side - 1 ? cell + side : -1]);
  }
  return { pieces, refiners, amps, side, neighbors };
}

// kind: 0 = trống, 1 = piece (val = chỉ số piece), 2 = center (val = loại center).
function newState(problem) {
  const n = problem.side * problem.side;
  return { kind: new Int8Array(n), val: new Int16Array(n), pos: new Int32Array(problem.pieces.length), centers: 0 };
}
function cloneState(s) {
  return { kind: s.kind.slice(), val: s.val.slice(), pos: s.pos.slice(), centers: s.centers };
}
function refinerFactor(problem, state, p) {
  const { side, pieces } = problem;
  const cell = state.pos[p], x = cell % side, y = (cell / side) | 0;
  let factor = 1;
  for (const a of problem.amps) {
    const ac = state.pos[a];
    if (Math.abs(ac % side - x) + Math.abs(((ac / side) | 0) - y) <= pieces[a].radius && pieces[a].value > factor) factor = pieces[a].value;
  }
  return factor;
}
function isActive(problem, state, p) {
  let mask = 0;
  for (const nb of problem.neighbors[state.pos[p]]) if (nb >= 0 && state.kind[nb] === 2) mask |= 1 << state.val[nb];
  const need = problem.pieces[p].needMask;
  return (mask & need) === need;
}
function energyOf(problem, state) {
  let energy = 0;
  for (const r of problem.refiners) if (isActive(problem, state, r)) energy += problem.pieces[r].value * refinerFactor(problem, state, r);
  return energy;
}
function scoreOf(problem, state) {
  const { side } = problem;
  let minX = side, maxX = 0, minY = side, maxY = 0;
  for (const cell of state.pos) {
    const x = cell % side, y = (cell / side) | 0;
    if (x < minX) minX = x; if (x > maxX) maxX = x;
    if (y < minY) minY = y; if (y > maxY) maxY = y;
  }
  return energyOf(problem, state) - CENTER_COST * state.centers - SPREAD_COST * (maxX - minX + maxY - minY);
}
function setCell(state, log, cell, kind, val) {
  log.push(cell, state.kind[cell], state.val[cell]);
  if (state.kind[cell] === 2) state.centers--;
  if (kind === 2) state.centers++;
  state.kind[cell] = kind; state.val[cell] = val;
}
function undo(state, log, posLog) {
  for (let i = log.length - 3; i >= 0; i -= 3) {
    const cell = log[i];
    if (state.kind[cell] === 2) state.centers--;
    if (log[i + 1] === 2) state.centers++;
    state.kind[cell] = log[i + 1]; state.val[cell] = log[i + 2];
  }
  for (let i = posLog.length - 2; i >= 0; i -= 2) state.pos[posLog[i]] = posLog[i + 1];
}
function nearCell(problem, cell, radius, rng) {
  const { side } = problem;
  const x = Math.min(side - 1, Math.max(0, cell % side + Math.floor(rng() * (2 * radius + 1)) - radius));
  const y = Math.min(side - 1, Math.max(0, ((cell / side) | 0) + Math.floor(rng() * (2 * radius + 1)) - radius));
  return y * side + x;
}
function movePiece(state, log, posLog, p, target) {
  const from = state.pos[p];
  if (target === from) return;
  const targetKind = state.kind[target], targetVal = state.val[target];
  setCell(state, log, from, targetKind, targetVal);
  if (targetKind === 1) { posLog.push(targetVal, state.pos[targetVal]); state.pos[targetVal] = from; }
  setCell(state, log, target, 1, p);
  posLog.push(p, from);
  state.pos[p] = target;
}
function repairRefiner(problem, state, log, r, rng) {
  let have = 0;
  const free = [];
  for (const nb of problem.neighbors[state.pos[r]]) {
    if (nb < 0) continue;
    if (state.kind[nb] === 2) have |= 1 << state.val[nb];
    if (state.kind[nb] !== 1) free.push(nb);
  }
  const need = problem.pieces[r].needMask;
  for (let type = 0; type < 3; type++) {
    if (!(need & (1 << type)) || (have & (1 << type))) continue;
    const candidates = free.filter(c => !(state.kind[c] === 2 && (need & (1 << state.val[c]))));
    if (!candidates.length) return;
    setCell(state, log, candidates[Math.floor(rng() * candidates.length)], 2, type);
    have |= 1 << type;
  }
}

function anneal(problem, iterations, rng) {
  const { pieces, side } = problem;
  const state = newState(problem);
  const scratch = [];
  const cells = [...Array(side * side).keys()].sort(() => rng() - 0.5);
  pieces.forEach((_, p) => { state.pos[p] = cells[p]; state.kind[cells[p]] = 1; state.val[cells[p]] = p; });
  for (const r of problem.refiners) repairRefiner(problem, state, scratch, r, rng);

  let current = scoreOf(problem, state);
  let best = cloneState(state), bestScore = current;
  const maxValue = Math.max(1, ...problem.refiners.map(r => pieces[r].value));
  const startTemp = maxValue * 0.5, endTemp = 0.005;
  const log = [], posLog = [];
  for (let i = 0; i < iterations; i++) {
    const temp = startTemp * Math.pow(endTemp / startTemp, i / iterations);
    log.length = 0; posLog.length = 0;
    const move = rng();
    if (move < 0.4) {
      const p = Math.floor(rng() * pieces.length);
      movePiece(state, log, posLog, p, nearCell(problem, state.pos[p], 3, rng));
    } else if (move < 0.55) {
      const p = Math.floor(rng() * pieces.length), q = Math.floor(rng() * pieces.length);
      if (p !== q) movePiece(state, log, posLog, p, state.pos[q]);
    } else if (move < 0.85) {
      const p = Math.floor(rng() * pieces.length);
      const cell = nearCell(problem, state.pos[p], 2, rng);
      if (state.kind[cell] === 0) setCell(state, log, cell, 2, Math.floor(rng() * 3));
      else if (state.kind[cell] === 2) {
        if (rng() < 0.5) setCell(state, log, cell, 0, 0);
        else setCell(state, log, cell, 2, (state.val[cell] + 1 + Math.floor(rng() * 2)) % 3);
      }
    } else if (problem.refiners.length) {
      const r = problem.refiners[Math.floor(rng() * problem.refiners.length)];
      if (!isActive(problem, state, r)) repairRefiner(problem, state, log, r, rng);
    }
    if (!log.length) continue;
    const next = scoreOf(problem, state);
    const delta = next - current;
    if (delta >= 0 || rng() < Math.exp(delta / temp)) {
      current = next;
      if (current > bestScore + 1e-9) { bestScore = current; best = cloneState(state); }
    } else {
      undo(state, log, posLog);
    }
  }
  // Bỏ những center mà bỏ đi cũng không mất năng lượng.
  const energy = energyOf(problem, best);
  for (let cell = 0; cell < best.kind.length; cell++) {
    if (best.kind[cell] !== 2) continue;
    const type = best.val[cell];
    best.kind[cell] = 0; best.centers--;
    if (energyOf(problem, best) < energy - 1e-9) { best.kind[cell] = 2; best.val[cell] = type; best.centers++; }
  }
  return best;
}

// Chuyển trạng thái SA thành bố cục trên lưới 31 x 19: dời để piece bắt đầu từ ô (1, 1), chừa hàng
// và cột 0 cho center; nếu không vừa thì thử chuyển vị (đổi x với y).
function toLayout(problem, state) {
  const { side, pieces } = problem;
  const cells = [];
  for (let cell = 0; cell < state.kind.length; cell++) {
    if (state.kind[cell] === 0) continue;
    cells.push({ x: cell % side, y: (cell / side) | 0, kind: state.kind[cell], val: state.val[cell] });
  }
  const pieceCells = cells.filter(c => c.kind === 1);
  let width = Math.max(...pieceCells.map(c => c.x)) - Math.min(...pieceCells.map(c => c.x)) + 1;
  let height = Math.max(...pieceCells.map(c => c.y)) - Math.min(...pieceCells.map(c => c.y)) + 1;
  if (width > GRID_WIDTH - 2 || height > GRID_HEIGHT - 2) {
    for (const c of cells) [c.x, c.y] = [c.y, c.x];
    [width, height] = [height, width];
  }
  const minX = Math.min(...pieceCells.map(c => c.x)), minY = Math.min(...pieceCells.map(c => c.y));
  const layout = { pieces: [], centers: [] };
  for (const c of cells) {
    const x = c.x - minX + 1, y = c.y - minY + 1;
    if (c.kind === 1) layout.pieces.push({ x, y, id: pieces[c.val].id, level: pieces[c.val].level });
    else layout.centers.push({ x, y, type: c.val });
  }
  return layout;
}

// Chạy nhiều lượt, trả về bố cục có năng lượng cao nhất. onRun(lượt đã xong, tổng) được gọi sau mỗi lượt.
export function annealLayout(pieces, { restarts = 4, iterations = 400000, onRun } = {}) {
  if (!pieces.length) return { pieces: [], centers: [] };
  const problem = buildProblem(pieces);
  let best = null, bestEnergy = -1;
  for (let run = 0; run < restarts; run++) {
    const state = anneal(problem, iterations, mulberry32(run * 7919 + 17));
    const energy = energyOf(problem, state) - CENTER_COST * state.centers;
    if (energy > bestEnergy) { bestEnergy = energy; best = state; }
    onRun?.(run + 1, restarts);
  }
  return toLayout(problem, best);
}

export { popcount };
