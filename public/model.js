// Mô hình dùng chung cho server, worker và trình duyệt: dữ liệu công trình năng lượng của New R.I (RA3),
// giá trị mặc định theo cấp căn cứ và cách tính năng lượng của một bố cục.
//
// Số liệu lấy từ data bản CN của Arknights, chủ đề sandbox_2 (Relaunch Anchor): sandbox_perm_table.json
// (giá, giới hạn đặt, điều kiện nâng cấp), skill_table.json (năng lượng, hệ số amp), range_table.json
// (phạm vi). Tên công trình theo bản Global.

export const GRID_WIDTH = 31;
export const GRID_HEIGHT = 19;

export const CENTER_LABELS = ['W', 'S', 'I'];
export const CENTER_NAMES = ['Wood Process Center', 'Stone Process Center', 'Iron Ore Process Center'];

// needs: các loại process center phải nằm ở 4 ô kề cạnh refiner (0 = gỗ, 1 = đá, 2 = quặng sắt).
// values: năng lượng (refiner) hoặc hệ số nhân (amp) từ cấp 1 tới cấp 5.
// buy: điều kiện mở bán, theo cấp căn cứ (level) hoặc màn RA đã qua (stage).
// upgradeAt: cấp căn cứ cần để nâng lên cấp 2, 3, 4, 5.
// limits: [cấp căn cứ, số lượng tối đa] kể từ cấp đó.
// token: ký hiệu 2 ký tự dùng trong bản vẽ chữ của bố cục.
export const BUILDINGS = [
  { id: 'wood', kind: 'refiner', name: 'Wood Refiner', label: 'R-W', token: 'W ', color: '#b7793f', needs: [0],
    values: [15, 18, 21, 24, 30], buy: { stage: 3 }, upgradeAt: [4, 6, 8, 10], limits: [[2, 4], [4, 8], [6, 12]] },
  { id: 'stone', kind: 'refiner', name: 'Stone Refiner', label: 'R-S', token: 'S ', color: '#84878d', needs: [1],
    values: [22, 27, 30, 38, 45], buy: { level: 4 }, upgradeAt: [4, 6, 8, 10], limits: [[4, 4], [6, 8], [8, 12]] },
  { id: 'iron', kind: 'refiner', name: 'Iron Ore Refiner', label: 'R-I', token: 'I ', color: '#4f7fa8', needs: [2],
    values: [30, 36, 42, 48, 60], buy: { level: 5 }, upgradeAt: [5, 6, 8, 10], limits: [[5, 4], [6, 8], [8, 12]] },
  { id: 'woodStone', kind: 'refiner', name: 'Wood-Stone Refiner', label: 'R-WS', token: 'WS', color: '#9a7f45', needs: [0, 1],
    values: [38, 45, 54, 68, 85], buy: { level: 6 }, upgradeAt: [6, 6, 8, 10], limits: [[6, 4], [8, 6], [10, 8]] },
  { id: 'stoneIron', kind: 'refiner', name: 'Stone-Iron Refiner', label: 'R-SI', token: 'SI', color: '#4f8a83', needs: [1, 2],
    values: [60, 68, 82, 98, 120], buy: { level: 6 }, upgradeAt: [6, 6, 8, 10], limits: [[6, 4], [8, 6], [10, 8]] },
  { id: 'efficient', kind: 'refiner', name: 'Efficient Refiner', label: 'R-E', token: 'E ', color: '#c9950c', needs: [0, 1, 2],
    values: [75, 90, 105, 120, 150], buy: { level: 7 }, upgradeAt: [7, 7, 8, 10], limits: [[7, 4], [8, 6], [10, 8]] },
  { id: 'amp', kind: 'amp', name: 'Energy Amp', label: 'Amp', token: 'A ', color: '#8a5cc7', radius: 2,
    values: [1.2, 1.25, 1.3, 1.4, 1.5], buy: { stage: 8 }, upgradeAt: [5, 6, 8, 10], limits: [[2, 1], [6, 2], [8, 3]] },
  { id: 'effAmp', kind: 'amp', name: 'Efficient Energy Amp', label: 'Amp+', token: 'A+', color: '#c2410c', radius: 3,
    values: [1.2, 1.25, 1.3, 1.4, 1.5], buy: { stage: 15 }, upgradeAt: [8, 8, 8, 10], limits: [[2, 1], [10, 2]] },
];
export const BUILDING_BY_ID = Object.fromEntries(BUILDINGS.map(b => [b.id, b]));
export const CENTER_TOKENS = ['w ', 's ', 'i '];

// Các giả định của mô hình, ghi kèm mọi kết quả lưu ra file.
export const ASSUMPTIONS = [
  'Mỗi công trình chiếm 1 ô.',
  'Refiner hoạt động khi 4 ô kề cạnh có đủ các loại process center nó cần.',
  'Một process center kích hoạt được mọi refiner kề nó.',
  'Refiner trong vùng của nhiều amp chỉ lấy hệ số lớn nhất, không cộng dồn.',
  'Vùng amp là các ô cách amp không quá bán kính, tính theo số bước đi ngang dọc.',
];

// Màn RA bắt buộc phải qua để lên các cấp căn cứ này (basementUpdateDatas).
const STAGE_REQUIRED_FOR_LEVEL = [[4, 5], [6, 10], [8, 15], [10, 19]];

export function defaultStage(baseLevel) {
  let stage = 3;
  for (const [level, required] of STAGE_REQUIRED_FOR_LEVEL) if (baseLevel >= level) stage = required;
  return stage;
}
export function isUnlocked(building, baseLevel, stage) {
  return building.buy.level ? baseLevel >= building.buy.level : stage >= building.buy.stage;
}
export function deployLimit(building, baseLevel) {
  let count = 0;
  for (const [level, max] of building.limits) if (baseLevel >= level) count = max;
  return count;
}
export function maxBuildingLevel(building, baseLevel) {
  return 1 + building.upgradeAt.filter(level => baseLevel >= level).length;
}

// Đầu vào mặc định: mọi công trình đã mở bán, đặt đủ số lượng tối đa, ở cấp cao nhất căn cứ cho phép.
export function defaultInput(baseLevel, stage = defaultStage(baseLevel)) {
  return {
    baseLevel, stage,
    buildings: BUILDINGS.map(b => ({
      id: b.id,
      count: isUnlocked(b, baseLevel, stage) ? deployLimit(b, baseLevel) : 0,
      level: maxBuildingLevel(b, baseLevel),
    })),
  };
}

// Chuẩn hoá đầu vào từ client: bỏ công trình số lượng 0, giới hạn cấp 1..5 và số lượng 0..99.
export function normalizeInput(raw) {
  const baseLevel = Math.min(12, Math.max(1, Math.trunc(+raw.baseLevel) || 1));
  const stage = Math.min(19, Math.max(0, Math.trunc(+raw.stage) || 0));
  const byId = new Map((raw.buildings || []).map(b => [b.id, b]));
  const buildings = [];
  for (const b of BUILDINGS) {
    const entry = byId.get(b.id);
    const count = Math.min(99, Math.max(0, Math.trunc(+entry?.count) || 0));
    const level = Math.min(5, Math.max(1, Math.trunc(+entry?.level) || 1));
    if (count > 0) buildings.push({ id: b.id, count, level });
  }
  return { baseLevel, stage, buildings };
}

// Khoá của một cấu hình: chỉ phụ thuộc số lượng và cấp công trình, vì cấp căn cứ không ảnh hưởng bài toán.
export function inputKey(input) {
  return input.buildings.map(b => `${b.id}-${b.count}x${b.level}`).join('_') || 'empty';
}

// Danh sách piece: mỗi refiner hoặc amp là một piece.
export function toPieces(input) {
  const pieces = [];
  for (const entry of input.buildings) {
    const b = BUILDING_BY_ID[entry.id];
    for (let i = 0; i < entry.count; i++) {
      pieces.push({
        id: b.id, kind: b.kind, level: entry.level, value: b.values[entry.level - 1],
        needMask: b.kind === 'refiner' ? b.needs.reduce((m, t) => m | (1 << t), 0) : 0,
        radius: b.radius || 0,
      });
    }
  }
  return pieces;
}

// Mức trần: mọi refiner đều hoạt động và được nhân hệ số amp lớn nhất có trong đầu vào.
export function ceilingOf(pieces) {
  const factor = Math.max(1, ...pieces.filter(p => p.kind === 'amp').map(p => p.value));
  return pieces.filter(p => p.kind === 'refiner').reduce((sum, p) => sum + p.value * factor, 0);
}
export function baseEnergyOf(pieces) {
  return pieces.filter(p => p.kind === 'refiner').reduce((sum, p) => sum + p.value, 0);
}

// Bố cục: { pieces: [{ x, y, id, level }], centers: [{ x, y, type }] }, toạ độ trên lưới GRID_WIDTH x GRID_HEIGHT.
export function evaluateLayout(layout) {
  const centerAt = new Map(layout.centers.map(c => [`${c.x},${c.y}`, c.type]));
  const amps = layout.pieces.filter(p => BUILDING_BY_ID[p.id].kind === 'amp');
  let energy = 0, inactive = 0, uncovered = 0;
  const details = [];
  for (const p of layout.pieces) {
    const b = BUILDING_BY_ID[p.id];
    if (b.kind !== 'refiner') continue;
    let have = 0;
    for (const [dx, dy] of [[1, 0], [-1, 0], [0, 1], [0, -1]]) {
      const type = centerAt.get(`${p.x + dx},${p.y + dy}`);
      if (type !== undefined) have |= 1 << type;
    }
    const need = b.needs.reduce((m, t) => m | (1 << t), 0);
    const active = (have & need) === need;
    let factor = 1;
    for (const a of amps) {
      const ab = BUILDING_BY_ID[a.id];
      if (Math.abs(a.x - p.x) + Math.abs(a.y - p.y) <= ab.radius) factor = Math.max(factor, ab.values[a.level - 1]);
    }
    const value = b.values[p.level - 1];
    const gained = active ? value * factor : 0;
    if (!active) inactive++;
    else if (factor === 1) uncovered++;
    energy += gained;
    details.push({ x: p.x, y: p.y, active, factor, energy: gained });
  }
  return { energy, inactive, uncovered, details };
}

// Bản vẽ chữ của bố cục, cắt theo khung bao, để chia sẻ.
export function layoutToText(layout) {
  const cells = [...layout.pieces, ...layout.centers];
  if (!cells.length) return [];
  const minX = Math.min(...cells.map(c => c.x)), maxX = Math.max(...cells.map(c => c.x));
  const minY = Math.min(...cells.map(c => c.y)), maxY = Math.max(...cells.map(c => c.y));
  const rows = Array.from({ length: maxY - minY + 1 }, () => Array(maxX - minX + 1).fill('. '));
  for (const p of layout.pieces) rows[p.y - minY][p.x - minX] = BUILDING_BY_ID[p.id].token;
  for (const c of layout.centers) rows[c.y - minY][c.x - minX] = CENTER_TOKENS[c.type];
  return rows.map(r => r.join(' ').trimEnd());
}
