// Bộ duyệt theo phương pháp sinh, có cắt nhánh, trên lưới GRID_WIDTH x GRID_HEIGHT.
//
// Duyệt lần lượt từng ô của vùng trong (bỏ hàng, cột ngoài cùng để chừa chỗ cho center) theo thứ tự
// hàng rồi cột. Ở mỗi ô chọn: đặt một piece (refiner hoặc amp, loại nào còn thì thử) hoặc để ô đó không
// có piece. Ô không có piece là chỗ có thể đặt process center; loại center được giải ở lá bằng một bài
// CSP nhỏ. Mỗi lá là một cách đặt toàn bộ piece.
//
// Bỏ qua:
// - bố cục dời (tịnh tiến) được thành nhau: chỉ giữ bố cục có piece ở hàng trong đầu tiên và cột trong
//   đầu tiên;
// - bố cục biến được thành nhau qua 8 phép xoay, lật: chỉ đánh giá bố cục có mã nhỏ nhất (kiểm ở lá);
// - nhánh chắc chắn không vượt bố cục tốt nhất: mức trần trừ phần năng lượng đã chắc chắn mất (refiner
//   mà vùng xung quanh đã quyết xong nhưng không được amp mạnh nhất phủ) không lớn hơn bố cục tốt nhất;
// - nhánh có refiner không còn đủ ô kề trống để đặt các loại center nó cần.
//
// Hạng k của lá hiện tại và tổng số lá N tính trên không gian sinh chưa cắt: N là số cách đặt các
// piece vào vùng trong. Nhánh bị cắt hay lá bị bỏ qua đều được cộng vào k, nên k/N là phần cây đã xong.
// k và N quá lớn nên giữ dưới dạng log10.
import { GRID_WIDTH as W, GRID_HEIGHT as H } from '../public/model.js';

const EPS = 1e-9;
const popcount = m => (m & 1) + ((m >> 1) & 1) + ((m >> 2) & 1);

function addLog10(a, b) {
  if (a === -Infinity) return b;
  if (b === -Infinity) return a;
  const hi = Math.max(a, b), lo = Math.min(a, b);
  return hi + Math.log10(1 + Math.pow(10, lo - hi));
}

const TRANSFORMS = [
  (x, y) => [x, y], (x, y) => [-x, y], (x, y) => [x, -y], (x, y) => [-x, -y],
  (x, y) => [y, x], (x, y) => [-y, x], (x, y) => [y, -x], (x, y) => [-y, -x],
];

// upperBound: cận trên toàn cục đã biết (ví dụ cận chia kho theo vùng); mặc định là mức trần.
export function createSearch(pieces, { bestEnergy = -1, upperBound = Infinity, onBest, onTick, tickEvery = 4096 } = {}) {
  // Gom piece giống nhau (cùng công trình, cùng cấp) thành một loại để không sinh hoán vị trùng.
  const typeMap = new Map();
  for (const p of pieces) {
    const key = `${p.id}@${p.level}`;
    if (!typeMap.has(key)) typeMap.set(key, { ...p, count: 0 });
    typeMap.get(key).count++;
  }
  const types = [...typeMap.values()].sort((a, b) =>
    (a.kind === b.kind ? 0 : a.kind === 'refiner' ? -1 : 1) || b.value - a.value || b.radius - a.radius);
  const ampTypes = types.filter(t => t.kind === 'amp');
  const maxFactor = Math.max(1, ...ampTypes.map(t => t.value));
  const maxRadius = Math.max(0, ...ampTypes.map(t => t.radius));
  const ceiling = types.filter(t => t.kind === 'refiner').reduce((s, t) => s + t.value * t.count * maxFactor, 0);

  const innerW = W - 2, innerH = H - 2, M = innerW * innerH;
  const innerCells = [];
  for (let y = 1; y <= innerH; y++) for (let x = 1; x <= innerW; x++) innerCells.push(y * W + x);

  // Refiner ở ô f có cả vùng bán kính maxRadius đã quyết xong khi bộ duyệt tới ô f + maxRadius * W + 1.
  const fixList = innerCells.map(() => []);
  if (maxRadius > 0) {
    let prev = -1;
    innerCells.forEach((cell, pos) => {
      for (let i = prev + 1; i <= cell; i++) {
        const f = i - maxRadius * W - 1;
        if (f >= 0) fixList[pos].push(f);
      }
      prev = cell;
    });
  }

  const logFact = new Float64Array(M + 1);
  for (let i = 2; i <= M; i++) logFact[i] = logFact[i - 1] + Math.log10(i);

  const role = new Int8Array(W * H).fill(-1);   // -1: không có piece; k >= 0: piece loại k
  const counts = types.map(t => t.count);
  let remaining = pieces.length;
  let sumLogFactCounts = counts.reduce((s, c) => s + logFact[c], 0);
  const subtreeLog = m => logFact[m] - sumLogFactCounts - logFact[m - remaining];
  const totalLog = remaining <= M ? subtreeLog(M) : -Infinity;

  const amps = [];             // ô của các amp đã đặt
  let lossFixed = 0, firstRowPieces = 0, firstColPieces = 0;
  let nodes = 0, doneLog = -Infinity, best = bestEnergy, completed = false;

  function factorAt(cell) {
    const x = cell % W, y = (cell / W) | 0;
    let factor = 1;
    for (const a of amps) {
      const t = types[role[a]];
      if (t.value > factor && Math.abs(a % W - x) + Math.abs(((a / W) | 0) - y) <= t.radius) factor = t.value;
    }
    return factor;
  }
  function roomOk(cell) {
    const k = role[cell];
    if (k < 0 || types[k].kind !== 'refiner') return true;
    const room = (role[cell - 1] === -1) + (role[cell + 1] === -1) + (role[cell - W] === -1) + (role[cell + W] === -1);
    return popcount(types[k].needMask) <= room;
  }

  // Gán loại cho các ô center sao cho mọi refiner đủ loại cần. Trả về Map ô -> loại, hoặc null.
  function assignCenters(refinerCells) {
    const centerType = new Map();
    const order = [...refinerCells].sort((a, b) => popcount(types[role[b]].needMask) - popcount(types[role[a]].needMask));
    function satisfy(i) {
      if (i === order.length) return true;
      const c = order[i], need = types[role[c]].needMask;
      let have = 0;
      const free = [];
      for (const nb of [c - 1, c + 1, c - W, c + W]) {
        if (role[nb] !== -1) continue;
        if (centerType.has(nb)) have |= 1 << centerType.get(nb); else free.push(nb);
      }
      const missing = need & ~have;
      if (!missing) return satisfy(i + 1);
      if (popcount(missing) > free.length) return false;
      const t = [0, 1, 2].find(x => missing & (1 << x));
      for (const cell of free) {
        centerType.set(cell, t);
        if (satisfy(i)) return true;
        centerType.delete(cell);
      }
      return false;
    }
    return satisfy(0) ? centerType : null;
  }

  // Mã của bố cục piece sau khi dời về (1, 1); null nếu không vừa vùng trong.
  function encode(cells) {
    const minX = Math.min(...cells.map(c => c[0])), minY = Math.min(...cells.map(c => c[1]));
    const codes = [];
    for (const [x, y, k] of cells) {
      const nx = x - minX + 1, ny = y - minY + 1;
      if (nx > innerW || ny > innerH) return null;
      codes.push((ny * W + nx) * 32 + k);
    }
    return codes.sort((a, b) => a - b);
  }
  function isCanonical(placed) {
    const cells = placed.map(c => [c % W, (c / W) | 0, role[c]]);
    const current = encode(cells);
    for (let t = 1; t < TRANSFORMS.length; t++) {
      const other = encode(cells.map(([x, y, k]) => [...TRANSFORMS[t](x, y), k]));
      if (!other) continue;
      for (let i = 0; i < current.length; i++) {
        if (other[i] !== current[i]) { if (other[i] < current[i]) return false; break; }
      }
    }
    return true;
  }

  function evaluateLeaf() {
    if (!firstColPieces) return;
    const placed = innerCells.filter(c => role[c] >= 0);
    const refinerCells = placed.filter(c => types[role[c]].kind === 'refiner');
    let energy = 0;
    for (const c of refinerCells) energy += types[role[c]].value * factorAt(c);
    if (energy <= best + EPS) return;
    const centers = assignCenters(refinerCells);
    if (!centers) return;
    if (!isCanonical(placed)) return;
    best = energy;
    onBest?.({
      energy,
      layout: {
        pieces: placed.map(c => ({ x: c % W, y: (c / W) | 0, id: types[role[c]].id, level: types[role[c]].level })),
        centers: [...centers].map(([c, type]) => ({ x: c % W, y: (c / W) | 0, type })),
      },
    });
  }

  function tick() {
    nodes++;
    if (nodes % tickEvery === 0) onTick?.(progress());
  }
  function progress() {
    return { nodes, doneLog, totalLog, best, ceiling };
  }

  function search(pos) {
    tick();
    // Refiner nào có vùng xung quanh đã quyết xong thì chốt hệ số và cộng phần năng lượng mất.
    const fixedLosses = [];
    for (const f of fixList[pos] || []) {
      const k = role[f];
      if (k < 0 || types[k].kind !== 'refiner') continue;
      const loss = types[k].value * (maxFactor - factorAt(f));
      if (loss > 0) { lossFixed += loss; fixedLosses.push(loss); }
    }
    const undoFixes = () => { for (const loss of fixedLosses) lossFixed -= loss; };

    const prunedHere = Math.min(ceiling - lossFixed, upperBound) <= best + EPS
      || (pos === innerW && !firstRowPieces)
      || (!firstColPieces && pos > (innerH - 1) * innerW);
    if (prunedHere) { doneLog = addLog10(doneLog, subtreeLog(M - pos)); undoFixes(); return; }
    if (remaining === 0) { evaluateLeaf(); doneLog = addLog10(doneLog, 0); undoFixes(); return; }

    const cell = innerCells[pos];
    const inFirstRow = pos < innerW, inFirstCol = pos % innerW === 0;
    for (let k = 0; k < types.length; k++) {
      if (!counts[k]) continue;
      sumLogFactCounts += logFact[counts[k] - 1] - logFact[counts[k]];
      counts[k]--; remaining--;
      role[cell] = k;
      if (inFirstRow) firstRowPieces++;
      if (inFirstCol) firstColPieces++;
      if (types[k].kind === 'amp') amps.push(cell);
      if (roomOk(cell) && roomOk(cell - 1) && roomOk(cell - W)) search(pos + 1);
      else doneLog = addLog10(doneLog, subtreeLog(M - pos - 1));
      if (types[k].kind === 'amp') amps.pop();
      if (inFirstRow) firstRowPieces--;
      if (inFirstCol) firstColPieces--;
      role[cell] = -1;
      counts[k]++; remaining++;
      sumLogFactCounts += logFact[counts[k]] - logFact[counts[k] - 1];
    }
    if (M - pos - 1 >= remaining) search(pos + 1);
    undoFixes();
  }

  return {
    ceiling,
    totalLog,
    run() {
      if (remaining <= M) search(0);
      completed = true;
      return { ...progress(), completed };
    },
    progress,
  };
}
