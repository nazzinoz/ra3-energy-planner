// Cận trên "chia kho cho các vùng", dùng khi mọi amp giống hệt nhau (cùng loại, cùng cấp).
//
// Lập luận: mỗi refiner được phủ gán cho một amp phủ nó. Phần gán cho một amp không vượt được tối ưu của
// bài "một vùng amp riêng lẻ": vùng hình thoi quanh amp, vành ngoài toàn center, ô trong vùng là refiner
// hoặc center. Bài đó dễ hơn thực tế, vì ô nào trong thực tế là refiner của vùng khác hay amp khác thì
// ở đây được coi là center. Các vùng dùng chung kho refiner, nên tổng giá trị được phủ không vượt tối ưu
// của bài chia kho cho m vùng.
//
// Kiểm "có cách chia nào vượt T không": nếu có thì một vùng phải vượt T/m. Liệt kê mọi tập refiner mà
// một vùng chứa được với giá trị > T/m, rồi với mỗi tập, kiểm đệ quy m - 1 vùng còn lại với phần kho còn
// lại và mốc T - giá trị tập đó.

const popcount = m => (m & 1) + ((m >> 1) & 1) + ((m >> 2) & 1);

export class BoundTimeout extends Error {}

function buildZone(radius) {
  const cells = [];
  for (let y = -radius - 1; y <= radius + 1; y++) {
    for (let x = -radius - 1; x <= radius + 1; x++) {
      const d = Math.abs(x) + Math.abs(y);
      if (d === 0 || d > radius + 1) continue;
      cells.push({ x, y, inZone: d <= radius });
    }
  }
  const index = new Map(cells.map((c, i) => [`${c.x},${c.y}`, i]));
  for (const c of cells) {
    c.neighbors = [[1, 0], [-1, 0], [0, 1], [0, -1]]
      .map(([dx, dy]) => index.get(`${c.x + dx},${c.y + dy}`)).filter(i => i !== undefined);
  }
  let ringLinks = 0;
  for (const c of cells) if (!c.inZone) ringLinks += c.neighbors.filter(nb => cells[nb].inZone).length;
  return { cells, ringLinks, zoneCells: [...cells.keys()].filter(i => cells[i].inZone) };
}

// Quay lui một vùng. types: [{ value, need }] sắp giá trị giảm dần; counts: số lượng mỗi loại.
// Không có collect: trả về giá trị lớn nhất > above, hoặc null nếu không có.
// Có collect (Map): ghi mọi tập khả thi có giá trị > above (khoá = counts còn lại) rồi trả về null.
function solveZone(zone, types, counts, above, ctx, collect = null) {
  const { cells, ringLinks, zoneCells } = zone;
  const n = cells.length;
  const left = counts.slice();
  const role = new Int8Array(n).fill(-1);   // -1 chưa quyết, -2 center, k >= 0 refiner loại k
  cells.forEach((c, i) => { if (!c.inZone) role[i] = -2; });
  const byRatio = [...types.keys()].sort((a, b) =>
    types[b].value / (popcount(types[b].need) + 4) - types[a].value / (popcount(types[a].need) + 4));
  let best = above, found = null, placedNeed = 0, zoneCenters = 0;

  function upperBound(slots) {
    let byCount = 0, rest = slots;
    for (let k = 0; k < types.length && rest > 0; k++) { const take = Math.min(rest, left[k]); byCount += take * types[k].value; rest -= take; }
    let capacity = ringLinks + 4 * (zoneCenters + slots) - placedNeed, byLinks = 0;
    for (const k of byRatio) {
      if (capacity <= 0) break;
      const weight = popcount(types[k].need) + 4, take = Math.min(left[k], capacity / weight);
      byLinks += take * types[k].value; capacity -= take * weight;
    }
    return Math.min(byCount, byLinks);
  }
  function roomOk(c) {
    if (role[c] < 0) return true;
    let room = 0;
    for (const nb of cells[c].neighbors) if (role[nb] < 0) room++;
    return popcount(types[role[c]].need) <= room;
  }
  function checkAround(c) {
    if (!roomOk(c)) return false;
    for (const nb of cells[c].neighbors) if (!roomOk(nb)) return false;
    return true;
  }
  function assignCenters() {
    const refiners = [], centerType = new Int8Array(n).fill(-1);
    for (let i = 0; i < n; i++) if (role[i] >= 0) refiners.push(i);
    refiners.sort((a, b) => popcount(types[role[b]].need) - popcount(types[role[a]].need));
    function satisfy(ri) {
      if (ri === refiners.length) return true;
      const c = refiners[ri], need = types[role[c]].need;
      let have = 0; const free = [];
      for (const nb of cells[c].neighbors) {
        if (role[nb] >= 0) continue;
        if (centerType[nb] >= 0) have |= 1 << centerType[nb]; else free.push(nb);
      }
      const missing = need & ~have;
      if (!missing) return satisfy(ri + 1);
      if (popcount(missing) > free.length) return false;
      const t = [0, 1, 2].find(x => missing & (1 << x));
      for (const cell of free) { centerType[cell] = t; if (satisfy(ri)) return true; centerType[cell] = -1; }
      return false;
    }
    return satisfy(0);
  }

  function search(pos, value) {
    ctx.tick();
    if (value + upperBound(zoneCells.length - pos) <= best + 1e-9) return;
    if (pos === zoneCells.length) {
      if (collect) {
        const key = left.join(',');
        if (!collect.has(key) && assignCenters()) collect.set(key, value);
      } else if (assignCenters()) { best = value; found = value; }
      return;
    }
    const c = zoneCells[pos];
    for (let k = 0; k < types.length; k++) {
      if (!left[k]) continue;
      role[c] = k; left[k]--; placedNeed += popcount(types[k].need);
      if (checkAround(c)) search(pos + 1, value + types[k].value);
      left[k]++; placedNeed -= popcount(types[k].need);
    }
    role[c] = -2; zoneCenters++;
    if (checkAround(c)) search(pos + 1, value);
    role[c] = -1; zoneCenters--;
  }
  search(0, 0);
  return found;
}

// Có cách chia kho cho m vùng với tổng giá trị > target không? Trả về một tổng như vậy, hoặc null.
function exceed(zone, types, counts, m, target, ctx) {
  if (m === 0) return target < 0 ? 0 : null;
  if (m === 1) return solveZone(zone, types, counts, target, ctx);
  const sets = new Map();
  solveZone(zone, types, counts, target / m, ctx, sets);
  for (const [key, value] of [...sets].sort((a, b) => b[1] - a[1])) {
    const rest = exceed(zone, types, key.split(',').map(Number), m - 1, target - value, ctx);
    if (rest !== null) return value + rest;
  }
  return null;
}

// Cận trên của năng lượng, hoặc null nếu không áp dụng được (không có amp, hay amp không giống nhau).
// coveredStart: tổng giá trị refiner được phủ của bố cục tốt nhất hiện có, dùng làm mốc đầu.
// Ném BoundTimeout khi isExpired() trả về true. onTick được gọi định kỳ (để tạm dừng).
export function zoneSplitBound(pieces, coveredStart, { isExpired = () => false, onTick } = {}) {
  const amps = pieces.filter(p => p.kind === 'amp');
  if (!amps.length || amps.some(a => a.id !== amps[0].id || a.level !== amps[0].level)) return null;
  const { radius, value: factor } = amps[0];
  const groups = new Map();
  for (const p of pieces.filter(p => p.kind === 'refiner')) {
    const key = `${p.value}:${p.needMask}`;
    if (!groups.has(key)) groups.set(key, { value: p.value, need: p.needMask, count: 0 });
    groups.get(key).count++;
  }
  const types = [...groups.values()].sort((a, b) => b.value - a.value);
  const counts = types.map(t => t.count);
  const base = types.reduce((s, t) => s + t.value * t.count, 0);
  const zone = buildZone(radius);
  let ticks = 0;
  const ctx = {
    tick() {
      if (++ticks % 4096 !== 0) return;
      onTick?.();
      if (isExpired()) throw new BoundTimeout();
    },
  };
  // Nâng mốc cho tới khi không còn cách chia nào vượt: mốc cuối cùng là tối ưu của bài chia kho.
  let covered = Math.max(0, coveredStart);
  for (;;) {
    const higher = exceed(zone, types, counts, amps.length, covered, ctx);
    if (higher === null) break;
    covered = higher;
  }
  return { upperBound: base + covered * (factor - 1), covered };
}
