// Bản TS của src/experiments/kotlin/ra3/Model.kt, cùng thứ tự hàm: dữ liệu công trình năng lượng của New R.I (RA3), giá
// trị mặc định theo cấp căn cứ và cách tính năng lượng của một bố cục. Số liệu và bản đồ đọc từ data/ dùng chung với
// Kotlin; fixtures/model.json kiểm tra hai bản cho cùng kết quả.
//
// Mọi kiểu ở đây là object dữ liệu thuần, không có class hay method, để gửi qua postMessage tới Web Worker được.
import boardData from '../../data/boards.json' with { type: 'json' }
import buildingData from '../../data/buildings.json' with { type: 'json' }

export const GRID_WIDTH = 31
export const GRID_HEIGHT = 19

// Bản đồ căn cứ: open[y * GRID_WIDTH + x] = 1 khi ô (x, y) đặt được công trình. Nguồn và cách đọc ghi ở Model.kt.
// name: cấp căn cứ thấp nhất dùng bản đồ, ghi vào khoá kết quả.
export interface Board {
  name: string
  open: Uint8Array
}

export function makeBoard(name: string, rows: string[]): Board {
  if (rows.length !== GRID_HEIGHT || rows.some((r) => r.length !== GRID_WIDTH)) {
    throw new Error(`Bản đồ ${name} phải là ${GRID_WIDTH} x ${GRID_HEIGHT}`)
  }
  const open = new Uint8Array(GRID_WIDTH * GRID_HEIGHT)
  for (let y = 0; y < GRID_HEIGHT; y++) for (let x = 0; x < GRID_WIDTH; x++) open[y * GRID_WIDTH + x] = rows[y][x] === '.' ? 1 : 0
  return { name, open }
}

export function isOpen(board: Board, x: number, y: number): boolean {
  return x >= 0 && x < GRID_WIDTH && y >= 0 && y < GRID_HEIGHT && board.open[y * GRID_WIDTH + x] === 1
}

export const BOARDS: Board[] = boardData.map((b) => makeBoard(b.name, b.rows))

// Lưới chữ nhật đặt được mọi ô, relaxation cho phần chứng minh (xem Model.kt).
export const RECTANGLE = makeBoard('rect', Array.from({ length: GRID_HEIGHT }, () => '.'.repeat(GRID_WIDTH)))

export function boardFor(baseLevel: number): Board {
  if (baseLevel >= 8) return BOARDS[3]
  if (baseLevel >= 6) return BOARDS[2]
  if (baseLevel >= 4) return BOARDS[1]
  return BOARDS[0]
}

export const CENTER_LABELS = ['W', 'S', 'I']
export const CENTER_TOKENS = ['w ', 's ', 'i ']

export type Kind = 'refiner' | 'amp'

// Điều kiện mở bán: theo cấp căn cứ (level) hoặc màn RA đã qua (stage), chỉ một trong hai.
export interface Unlock {
  level?: number
  stage?: number
}

// Ý nghĩa từng trường ghi ở class Building trong Model.kt.
export interface Building {
  id: string
  kind: Kind
  name: string
  token: string
  needs: number[]
  values: number[]
  buy: Unlock
  upgradeAt: number[]
  limits: [number, number][]
  radius: number
  needMask: number
}

export const BUILDINGS: Building[] = buildingData.buildings.map((b) => ({
  ...b,
  kind: b.kind as Kind,
  limits: b.limits as [number, number][],
  radius: b.radius ?? 0,
  needMask: b.needs.reduce((mask, type) => mask | (1 << type), 0),
}))
export const BUILDING_BY_ID = new Map(BUILDINGS.map((b) => [b.id, b]))

function buildingOf(id: string): Building {
  const b = BUILDING_BY_ID.get(id)
  if (!b) throw new Error(`Không có công trình ${id}`)
  return b
}

// Các giả định của mô hình, ghi kèm mọi kết quả lưu lại.
export const ASSUMPTIONS = [
  'Mỗi công trình chiếm 1 ô, và chỉ đặt được trên ô tile_road của bản đồ căn cứ.',
  'Refiner hoạt động khi 4 ô kề cạnh có đủ các loại process center nó cần.',
  'Một process center kích hoạt được mọi refiner kề nó.',
  'Refiner trong vùng của nhiều amp chỉ lấy hệ số lớn nhất, không cộng dồn.',
  'Vùng amp là các ô cách amp không quá bán kính, tính theo số bước đi ngang dọc.',
]

// Màn RA bắt buộc phải qua để lên các cấp căn cứ này (basementUpdateDatas).
const STAGE_REQUIRED_FOR_LEVEL = buildingData.stageRequiredForLevel as [number, number][]

export function defaultStage(baseLevel: number): number {
  let stage = 3
  for (const [level, required] of STAGE_REQUIRED_FOR_LEVEL) if (baseLevel >= level) stage = required
  return stage
}

// Màn RA thấp nhất mà cấp căn cứ và mọi công trình mở bán theo màn trong danh sách id cần. Chỉ có ở bản TS: link chia sẻ
// và file kết quả không ghi màn RA nên trang phải suy ra.
export function requiredStage(baseLevel: number, ids: string[]): number {
  let stage = defaultStage(baseLevel)
  for (const id of ids) {
    const b = BUILDING_BY_ID.get(id)
    if (b !== undefined && b.buy.level === undefined) stage = Math.max(stage, b.buy.stage!)
  }
  return stage
}

export function isUnlocked(building: Building, baseLevel: number, stage: number): boolean {
  return building.buy.level !== undefined ? baseLevel >= building.buy.level : stage >= building.buy.stage!
}

export function deployLimit(building: Building, baseLevel: number): number {
  let count = 0
  for (const [level, max] of building.limits) if (baseLevel >= level) count = max
  return count
}

export function maxBuildingLevel(building: Building, baseLevel: number): number {
  return 1 + building.upgradeAt.filter((at) => baseLevel >= at).length
}

export interface BuildingInput {
  id: string
  count: number
  level: number
}
export interface Input {
  baseLevel: number
  stage: number
  buildings: BuildingInput[]
}

// Chuẩn hoá đầu vào: quy tắc ghi ở normalizeInput trong Model.kt.
export interface RawBuilding {
  id: string | null
  count: number | null
  level: number | null
}

const clamp = (x: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, x))

export function normalizeInput(baseLevel: number | null, stage: number | null, raw: RawBuilding[]): Input {
  const truncOr = (x: number | null, fallback: number) => (x === null || Number.isNaN(x) || Math.trunc(x) === 0 ? fallback : Math.trunc(x))
  const countByIdLevel = new Map<string, number>()
  for (const entry of raw) {
    if (entry.id === null) continue
    const key = `${entry.id}\n${clamp(truncOr(entry.level, 1), 1, 5)}`
    countByIdLevel.set(key, (countByIdLevel.get(key) ?? 0) + clamp(truncOr(entry.count, 0), 0, 99))
  }
  const buildings = BUILDINGS.flatMap((b) =>
    [1, 2, 3, 4, 5].flatMap((level) => {
      const count = Math.min(99, countByIdLevel.get(`${b.id}\n${level}`) ?? 0)
      return count > 0 ? [{ id: b.id, count, level }] : []
    }),
  )
  const base = clamp(truncOr(baseLevel, 1), 1, 12)
  return {
    baseLevel: base,
    stage: stage === null || Number.isNaN(stage) ? defaultStage(base) : clamp(Math.trunc(stage), 0, 19),
    buildings,
  }
}

// Lỗi khiến cấu hình không đặt được trong game; quy tắc và mã lỗi giống validateInput trong Model.kt. Công trình chưa
// mở bán thì có requiredBaseLevel hoặc requiredStage, tuỳ nó mở theo cấp căn cứ hay theo màn RA.
export type InputError =
  | { code: 'stage-required'; baseLevel: number; requiredStage: number }
  | { code: 'locked'; building: string; requiredBaseLevel?: number; requiredStage?: number }
  | { code: 'over-limit'; building: string; total: number; limit: number; baseLevel: number }
  | { code: 'over-max-level'; building: string; baseLevel: number; maxLevel: number }

export function validateInput(input: Input): InputError[] {
  const requiredStage = defaultStage(input.baseLevel)
  if (input.stage < requiredStage) return [{ code: 'stage-required', baseLevel: input.baseLevel, requiredStage }]
  return BUILDINGS.flatMap((b) => {
    const error = buildingError(input, b)
    return error === null ? [] : [error]
  })
}

function buildingError(input: Input, b: Building): InputError | null {
  const entries = input.buildings.filter((e) => e.id === b.id)
  if (entries.length === 0) return null
  const total = entries.reduce((sum, e) => sum + e.count, 0)
  const limit = deployLimit(b, input.baseLevel)
  const maxLevel = maxBuildingLevel(b, input.baseLevel)
  if (!isUnlocked(b, input.baseLevel, input.stage)) {
    return b.buy.level !== undefined
      ? { code: 'locked', building: b.id, requiredBaseLevel: b.buy.level }
      : { code: 'locked', building: b.id, requiredStage: b.buy.stage }
  }
  if (total > limit) return { code: 'over-limit', building: b.id, total, limit, baseLevel: input.baseLevel }
  if (entries.some((e) => e.level > maxLevel)) return { code: 'over-max-level', building: b.id, baseLevel: input.baseLevel, maxLevel }
  return null
}

// Khoá của bộ công trình và khoá kết quả, giống inputKey, resultKey trong Model.kt.
export function inputKey(input: Input): string {
  return input.buildings.map((b) => `${b.id}-${b.count}x${b.level}`).join('_') || 'empty'
}

export function resultKey(input: Input): string {
  return `${inputKey(input)}_${boardFor(input.baseLevel).name}`
}

// Mỗi refiner hoặc amp là một piece.
export interface Piece {
  id: string
  kind: Kind
  level: number
  value: number
  needMask: number
  radius: number
}

export function toPieces(input: Input): Piece[] {
  return input.buildings.flatMap((entry) => {
    const b = buildingOf(entry.id)
    const piece = { id: b.id, kind: b.kind, level: entry.level, value: b.values[entry.level - 1], needMask: b.needMask, radius: b.radius }
    return Array.from({ length: entry.count }, () => ({ ...piece }))
  })
}

// Mức trần: mọi refiner đều hoạt động và được nhân hệ số amp lớn nhất có trong đầu vào.
export function ceilingOf(pieces: Piece[]): number {
  const factor = Math.max(1, ...pieces.filter((p) => p.kind === 'amp').map((p) => p.value))
  return pieces.filter((p) => p.kind === 'refiner').reduce((sum, p) => sum + p.value * factor, 0)
}

export function baseEnergyOf(pieces: Piece[]): number {
  return pieces.filter((p) => p.kind === 'refiner').reduce((sum, p) => sum + p.value, 0)
}

// Bố cục trên lưới GRID_WIDTH x GRID_HEIGHT, toạ độ theo bản đồ căn cứ. Cùng hình dạng với JSON của Kotlin.
export interface PlacedPiece {
  x: number
  y: number
  id: string
  level: number
}
export interface PlacedCenter {
  x: number
  y: number
  type: number
}
export interface Layout {
  pieces: PlacedPiece[]
  centers: PlacedCenter[]
}

export function fits(layout: Layout, board: Board): boolean {
  return layout.pieces.every((p) => isOpen(board, p.x, p.y)) && layout.centers.every((c) => isOpen(board, c.x, c.y))
}

// Đặt một bố cục ở toạ độ bất kỳ lên bản đồ: giữ nguyên nếu đã nằm gọn, không thì thử 8 phép xoay, lật cùng mọi phép
// tịnh tiến theo đúng thứ tự của fitToBoard trong Model.kt. Trả về null nếu không cách nào nằm gọn.
export function fitToBoard(layout: Layout, board: Board): Layout | null {
  if (fits(layout, board)) return layout
  if (layout.pieces.length === 0 && layout.centers.length === 0) return layout
  const cells = [...layout.pieces, ...layout.centers]
  for (let t = 0; t < 8; t++) {
    const tx = (x: number, y: number) => {
      const a = t & 4 ? y : x
      return t & 1 ? -a : a
    }
    const ty = (x: number, y: number) => {
      const b = t & 4 ? x : y
      return t & 2 ? -b : b
    }
    const xs = cells.map((c) => tx(c.x, c.y))
    const ys = cells.map((c) => ty(c.x, c.y))
    const minX = Math.min(...xs)
    const minY = Math.min(...ys)
    const width = Math.max(...xs) - minX + 1
    const height = Math.max(...ys) - minY + 1
    for (let oy = 0; oy <= GRID_HEIGHT - height; oy++) {
      for (let ox = 0; ox <= GRID_WIDTH - width; ox++) {
        if (xs.every((x, i) => isOpen(board, x - minX + ox, ys[i] - minY + oy))) {
          const dx = ox - minX
          const dy = oy - minY
          return {
            pieces: layout.pieces.map((p) => ({ x: tx(p.x, p.y) + dx, y: ty(p.x, p.y) + dy, id: p.id, level: p.level })),
            centers: layout.centers.map((c) => ({ x: tx(c.x, c.y) + dx, y: ty(c.x, c.y) + dy, type: c.type })),
          }
        }
      }
    }
  }
  return null
}

export interface RefinerDetail {
  x: number
  y: number
  active: boolean
  factor: number
  energy: number
}
export interface Evaluation {
  energy: number
  inactive: number
  uncovered: number
  details: RefinerDetail[]
}

const SIDES = [
  [1, 0],
  [-1, 0],
  [0, 1],
  [0, -1],
]

export function evaluateLayout(layout: Layout): Evaluation {
  // Khoá theo chuỗi vì bố cục chưa dời lên bản đồ có thể có toạ độ ngoài lưới.
  const centerAt = new Map<string, number>()
  for (const c of layout.centers) centerAt.set(`${c.x},${c.y}`, c.type)
  const amps = layout.pieces.filter((p) => buildingOf(p.id).kind === 'amp')
  let energy = 0
  let inactive = 0
  let uncovered = 0
  const details: RefinerDetail[] = []
  for (const p of layout.pieces) {
    const b = buildingOf(p.id)
    if (b.kind !== 'refiner') continue
    let have = 0
    for (const [dx, dy] of SIDES) {
      const type = centerAt.get(`${p.x + dx},${p.y + dy}`)
      if (type !== undefined) have |= 1 << type
    }
    const need = b.needMask
    const active = (have & need) === need
    let factor = 1
    for (const a of amps) {
      const ab = buildingOf(a.id)
      if (Math.abs(a.x - p.x) + Math.abs(a.y - p.y) <= ab.radius) factor = Math.max(factor, ab.values[a.level - 1])
    }
    const value = b.values[p.level - 1]
    const gained = active ? value * factor : 0
    if (!active) inactive++
    else if (factor === 1) uncovered++
    energy += gained
    details.push({ x: p.x, y: p.y, active, factor, energy: gained })
  }
  return { energy, inactive, uncovered, details }
}

// Bản vẽ chữ của bố cục, cắt theo khung bao, để chia sẻ.
export function layoutToText(layout: Layout): string[] {
  const cells = [...layout.pieces, ...layout.centers]
  if (cells.length === 0) return []
  const minX = Math.min(...cells.map((c) => c.x))
  const minY = Math.min(...cells.map((c) => c.y))
  const width = Math.max(...cells.map((c) => c.x)) - minX + 1
  const rows = Array.from({ length: Math.max(...cells.map((c) => c.y)) - minY + 1 }, () => Array<string>(width).fill('. '))
  for (const p of layout.pieces) rows[p.y - minY][p.x - minX] = buildingOf(p.id).token
  for (const c of layout.centers) rows[c.y - minY][c.x - minX] = CENTER_TOKENS[c.type]
  return rows.map((r) => r.join(' ').trimEnd())
}
