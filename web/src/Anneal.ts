// Bản TS của src/experiments/kotlin/ra3/Anneal.kt: simulated annealing để có nhanh một bố cục tốt làm mốc. Kết quả không
// được coi là tối ưu. Mỗi lượt là một lời gọi annealRun độc lập, để nhóm Web Worker chia lượt cho nhau.
//
// Trạng thái dùng typed array và vòng lặp không cấp phát bộ nhớ. Math.pow và Math.exp của V8 có thể lệch JVM ở bit
// cuối, nên cùng hạt mà hai bản vẫn có thể đi khác nhau; chỉ năng lượng cuối cùng được so.
import { GRID_HEIGHT, GRID_WIDTH, isOpen, type Board, type Layout, type Piece, type PlacedCenter, type PlacedPiece } from './Model.ts'
import type { Runner } from './Jobs.ts'

// Bộ sinh số ngẫu nhiên Mulberry32, gieo hạt cố định để mỗi lượt chạy lại cho ra cùng kết quả.
export class Mulberry32 {
  private seed: number

  constructor(seed: number) {
    this.seed = seed
  }

  next(): number {
    this.seed = (this.seed + 0x6d2b79f5) | 0
    let t = Math.imul(this.seed ^ (this.seed >>> 15), 1 | this.seed)
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
}

export function popcount(mask: number): number {
  return (mask & 1) + ((mask >> 1) & 1) + ((mask >> 2) & 1)
}

const CENTER_COST = 0.05 // phạt nhẹ mỗi center, để bỏ center thừa
const SPREAD_COST = 0.01 // phạt nhẹ theo chu vi khung bao, để cụm gọn

const EMPTY = 0
const PIECE = 1
const CENTER = 2

// Anneal chạy trong một cửa sổ chữ nhật của bản đồ, cỡ vừa đủ cho số công trình để cụm gọn (xem Anneal.kt).
interface AnnealProblem {
  pieces: Piece[]
  refiners: Int32Array
  amps: Int32Array
  side: number // chiều rộng cửa sổ
  rows: number // chiều cao cửa sổ
  x0: number
  y0: number
  open: Uint8Array
  openCells: Int32Array
  neighbors: Int32Array // 4 ô kề của mỗi ô, -1 nếu ngoài cửa sổ hoặc không đặt được
}

function makeProblem(pieces: Piece[], board: Board): AnnealProblem {
  const refiners = Int32Array.from(pieces.flatMap((p, i) => (p.kind === 'refiner' ? [i] : [])))
  const amps = Int32Array.from(pieces.flatMap((p, i) => (p.kind === 'amp' ? [i] : [])))
  const estimatedCells = pieces.length + Math.ceil(refiners.length * 0.7) + 3
  const target = Math.max(7, Math.ceil(Math.sqrt(estimatedCells * 1.8)) + 2)
  // Chọn cửa sổ nhiều ô đặt được nhất; nới cạnh tới khi số ô đặt được không ít hơn diện tích mong muốn hoặc cửa sổ
  // đã bằng cả bản đồ.
  let size = target
  let best: number[]
  while (true) {
    const w = Math.min(size, GRID_WIDTH)
    const h = Math.min(size, GRID_HEIGHT)
    best = [-1, 0, 0, w, h]
    for (let wy = 0; wy <= GRID_HEIGHT - h; wy++) {
      for (let wx = 0; wx <= GRID_WIDTH - w; wx++) {
        let count = 0
        for (let y = wy; y < wy + h; y++) for (let x = wx; x < wx + w; x++) if (isOpen(board, x, y)) count++
        if (count > best[0]) best = [count, wx, wy, w, h]
      }
    }
    if (best[0] >= target * target || (w === GRID_WIDTH && h === GRID_HEIGHT)) break
    size++
  }
  const [, x0, y0, side, rows] = best
  const open = new Uint8Array(side * rows)
  for (let c = 0; c < open.length; c++) open[c] = isOpen(board, x0 + (c % side), y0 + Math.floor(c / side)) ? 1 : 0
  const openCells = Int32Array.from(open.keys()).filter((c) => open[c] === 1)
  const neighbors = new Int32Array(side * rows * 4)
  for (let cell = 0; cell < side * rows; cell++) {
    const x = cell % side
    const y = Math.floor(cell / side)
    neighbors[cell * 4] = x > 0 && open[cell - 1] ? cell - 1 : -1
    neighbors[cell * 4 + 1] = x < side - 1 && open[cell + 1] ? cell + 1 : -1
    neighbors[cell * 4 + 2] = y > 0 && open[cell - side] ? cell - side : -1
    neighbors[cell * 4 + 3] = y < rows - 1 && open[cell + side] ? cell + side : -1
  }
  return { pieces, refiners, amps, side, rows, x0, y0, open, openCells, neighbors }
}

// kind: EMPTY, PIECE (value = chỉ số piece) hoặc CENTER (value = loại center).
interface AnnealState {
  kind: Uint8Array
  value: Int32Array
  pos: Int32Array
  centers: number
}

const copyState = (s: AnnealState): AnnealState => ({ kind: s.kind.slice(), value: s.value.slice(), pos: s.pos.slice(), centers: s.centers })

// Ngăn xếp số nguyên dùng lại giữa các vòng lặp để ghi lại thay đổi cần hoàn tác.
class IntLog {
  data = new Int32Array(64)
  size = 0

  private grow(extra: number) {
    if (this.size + extra <= this.data.length) return
    const data = new Int32Array(Math.max(this.data.length * 2, this.size + extra))
    data.set(this.data)
    this.data = data
  }

  push2(a: number, b: number) {
    this.grow(2)
    this.data[this.size++] = a
    this.data[this.size++] = b
  }

  push3(a: number, b: number, c: number) {
    this.grow(3)
    this.data[this.size++] = a
    this.data[this.size++] = b
    this.data[this.size++] = c
  }
}

function refinerFactor(problem: AnnealProblem, state: AnnealState, p: number): number {
  const side = problem.side
  const cell = state.pos[p]
  const x = cell % side
  const y = Math.floor(cell / side)
  let factor = 1
  for (const a of problem.amps) {
    const ac = state.pos[a]
    const amp = problem.pieces[a]
    if (Math.abs((ac % side) - x) + Math.abs(Math.floor(ac / side) - y) <= amp.radius && amp.value > factor) factor = amp.value
  }
  return factor
}

function isActive(problem: AnnealProblem, state: AnnealState, p: number): boolean {
  let mask = 0
  const base = state.pos[p] * 4
  for (let i = base; i < base + 4; i++) {
    const nb = problem.neighbors[i]
    if (nb >= 0 && state.kind[nb] === CENTER) mask |= 1 << state.value[nb]
  }
  const need = problem.pieces[p].needMask
  return (mask & need) === need
}

function energyOf(problem: AnnealProblem, state: AnnealState): number {
  let energy = 0
  for (const r of problem.refiners) if (isActive(problem, state, r)) energy += problem.pieces[r].value * refinerFactor(problem, state, r)
  return energy
}

function scoreOf(problem: AnnealProblem, state: AnnealState): number {
  const side = problem.side
  let minX = Infinity
  let maxX = 0
  let minY = Infinity
  let maxY = 0
  for (const cell of state.pos) {
    const x = cell % side
    const y = Math.floor(cell / side)
    if (x < minX) minX = x
    if (x > maxX) maxX = x
    if (y < minY) minY = y
    if (y > maxY) maxY = y
  }
  return energyOf(problem, state) - CENTER_COST * state.centers - SPREAD_COST * (maxX - minX + maxY - minY)
}

function setCell(state: AnnealState, log: IntLog, cell: number, kind: number, value: number) {
  log.push3(cell, state.kind[cell], state.value[cell])
  if (state.kind[cell] === CENTER) state.centers--
  if (kind === CENTER) state.centers++
  state.kind[cell] = kind
  state.value[cell] = value
}

function undo(state: AnnealState, log: IntLog, posLog: IntLog) {
  for (let i = log.size - 3; i >= 0; i -= 3) {
    const cell = log.data[i]
    if (state.kind[cell] === CENTER) state.centers--
    if (log.data[i + 1] === CENTER) state.centers++
    state.kind[cell] = log.data[i + 1]
    state.value[cell] = log.data[i + 2]
  }
  for (let i = posLog.size - 2; i >= 0; i -= 2) state.pos[posLog.data[i]] = posLog.data[i + 1]
}

// Ô ngẫu nhiên gần cell trong cửa sổ; có thể là ô không đặt được, nơi gọi phải kiểm tra.
function nearCell(problem: AnnealProblem, cell: number, radius: number, rng: Mulberry32): number {
  const side = problem.side
  const x = Math.min(side - 1, Math.max(0, (cell % side) + Math.floor(rng.next() * (2 * radius + 1)) - radius))
  const y = Math.min(problem.rows - 1, Math.max(0, Math.floor(cell / side) + Math.floor(rng.next() * (2 * radius + 1)) - radius))
  return y * side + x
}

function movePiece(problem: AnnealProblem, state: AnnealState, log: IntLog, posLog: IntLog, p: number, target: number) {
  const from = state.pos[p]
  if (target === from || !problem.open[target]) return
  const targetKind = state.kind[target]
  const targetValue = state.value[target]
  setCell(state, log, from, targetKind, targetValue)
  if (targetKind === PIECE) {
    posLog.push2(targetValue, state.pos[targetValue])
    state.pos[targetValue] = from
  }
  setCell(state, log, target, PIECE, p)
  posLog.push2(p, from)
  state.pos[p] = target
}

// Bộ đệm dùng lại cho repairRefiner, để vòng lặp không cấp phát.
const freeCells = new Int32Array(4)
const candidates = new Int32Array(4)

function repairRefiner(problem: AnnealProblem, state: AnnealState, log: IntLog, r: number, rng: Mulberry32) {
  let have = 0
  let freeCount = 0
  const base = state.pos[r] * 4
  for (let i = base; i < base + 4; i++) {
    const nb = problem.neighbors[i]
    if (nb < 0) continue
    if (state.kind[nb] === CENTER) have |= 1 << state.value[nb]
    if (state.kind[nb] !== PIECE) freeCells[freeCount++] = nb
  }
  const need = problem.pieces[r].needMask
  for (let type = 0; type < 3; type++) {
    if ((need & (1 << type)) === 0 || (have & (1 << type)) !== 0) continue
    let count = 0
    for (let i = 0; i < freeCount; i++) {
      const c = freeCells[i]
      if (!(state.kind[c] === CENTER && (need & (1 << state.value[c])) !== 0)) candidates[count++] = c
    }
    if (count === 0) return
    setCell(state, log, candidates[Math.floor(rng.next() * count)], CENTER, type)
    have |= 1 << type
  }
}

function anneal(problem: AnnealProblem, iterations: number, rng: Mulberry32, checkpoint: () => void): AnnealState {
  const pieces = problem.pieces
  const cellCount = problem.side * problem.rows
  const state: AnnealState = { kind: new Uint8Array(cellCount), value: new Int32Array(cellCount), pos: new Int32Array(pieces.length), centers: 0 }
  const scratch = new IntLog()
  // Xáo ngẫu nhiên các ô đặt được (Fisher-Yates) rồi đặt piece p vào ô thứ p.
  const cells = problem.openCells.slice()
  for (let i = cells.length - 1; i >= 1; i--) {
    const j = Math.floor(rng.next() * (i + 1))
    const t = cells[i]
    cells[i] = cells[j]
    cells[j] = t
  }
  for (let p = 0; p < pieces.length; p++) {
    state.pos[p] = cells[p]
    state.kind[cells[p]] = PIECE
    state.value[cells[p]] = p
  }
  for (const r of problem.refiners) repairRefiner(problem, state, scratch, r, rng)

  let current = scoreOf(problem, state)
  let best = copyState(state)
  let bestScore = current
  let maxValue = 1
  for (const r of problem.refiners) maxValue = Math.max(maxValue, pieces[r].value)
  const startTemp = maxValue * 0.5
  const endTemp = 0.005
  const log = new IntLog()
  const posLog = new IntLog()
  for (let i = 0; i < iterations; i++) {
    if ((i & 4095) === 0) checkpoint()
    const temp = startTemp * Math.pow(endTemp / startTemp, i / iterations)
    log.size = 0
    posLog.size = 0
    const move = rng.next()
    if (move < 0.4) {
      const p = Math.floor(rng.next() * pieces.length)
      movePiece(problem, state, log, posLog, p, nearCell(problem, state.pos[p], 3, rng))
    } else if (move < 0.55) {
      const p = Math.floor(rng.next() * pieces.length)
      const q = Math.floor(rng.next() * pieces.length)
      if (p !== q) movePiece(problem, state, log, posLog, p, state.pos[q])
    } else if (move < 0.85) {
      const p = Math.floor(rng.next() * pieces.length)
      const cell = nearCell(problem, state.pos[p], 2, rng)
      if (!problem.open[cell]) {
        // Ô không đặt được: bỏ lượt này.
      } else if (state.kind[cell] === EMPTY) {
        setCell(state, log, cell, CENTER, Math.floor(rng.next() * 3))
      } else if (state.kind[cell] === CENTER) {
        if (rng.next() < 0.5) setCell(state, log, cell, EMPTY, 0)
        else setCell(state, log, cell, CENTER, (state.value[cell] + 1 + Math.floor(rng.next() * 2)) % 3)
      }
    } else if (problem.refiners.length > 0) {
      const r = problem.refiners[Math.floor(rng.next() * problem.refiners.length)]
      if (!isActive(problem, state, r)) repairRefiner(problem, state, log, r, rng)
    }
    if (log.size === 0) continue
    const next = scoreOf(problem, state)
    const delta = next - current
    if (delta >= 0 || rng.next() < Math.exp(delta / temp)) {
      current = next
      if (current > bestScore + 1e-9) {
        bestScore = current
        best = copyState(state)
      }
    } else {
      undo(state, log, posLog)
    }
  }
  // Bỏ những center mà bỏ đi cũng không mất năng lượng.
  const energy = energyOf(problem, best)
  for (let cell = 0; cell < best.kind.length; cell++) {
    if (best.kind[cell] !== CENTER) continue
    const type = best.value[cell]
    best.kind[cell] = EMPTY
    best.centers--
    if (energyOf(problem, best) < energy - 1e-9) {
      best.kind[cell] = CENTER
      best.value[cell] = type
      best.centers++
    }
  }
  return best
}

// Chuyển trạng thái SA thành bố cục trên bản đồ: ô trong cửa sổ dời theo góc cửa sổ.
function toLayout(problem: AnnealProblem, state: AnnealState): Layout {
  const side = problem.side
  const pieces: PlacedPiece[] = []
  const centers: PlacedCenter[] = []
  for (let cell = 0; cell < state.kind.length; cell++) {
    const x = problem.x0 + (cell % side)
    const y = problem.y0 + Math.floor(cell / side)
    const value = state.value[cell]
    if (state.kind[cell] === PIECE) pieces.push({ x, y, id: problem.pieces[value].id, level: problem.pieces[value].level })
    else if (state.kind[cell] === CENTER) centers.push({ x, y, type: value })
  }
  return { pieces, centers }
}

export interface AnnealRun {
  layout: Layout
  score: number // năng lượng trừ phạt center, dùng để chọn lượt tốt nhất
}

// Một lượt anneal với hạt của lượt thứ run. checkpoint được gọi định kỳ để tạm dừng hoặc huỷ (ném lỗi).
export function annealRun(pieces: Piece[], board: Board, run: number, iterations: number, checkpoint: () => void = () => {}): AnnealRun {
  const problem = makeProblem(pieces, board)
  if (problem.openCells.length < pieces.length) throw new Error(`Bản đồ ${board.name} không đủ ô cho ${pieces.length} công trình`)
  const state = anneal(problem, iterations, new Mulberry32((run * 7919 + 17) | 0), checkpoint)
  return { layout: toLayout(problem, state), score: energyOf(problem, state) - CENTER_COST * state.centers }
}

// Lượt có điểm cao nhất; bằng điểm nhau thì lấy lượt có số thứ tự nhỏ hơn, nên kết quả không phụ thuộc lượt nào xong
// trước khi chạy song song.
export function bestRun(runs: AnnealRun[]): AnnealRun {
  return runs.reduce((best, r) => (r.score > best.score ? r : best))
}

// Giao restarts lượt cho runner cùng lúc, trả về bố cục của bestRun. onRun(số lượt đã xong, tổng) được gọi sau mỗi lượt.
export async function annealLayout(
  runner: Runner,
  pieces: Piece[],
  board: Board,
  restarts = 4,
  iterations = 400000,
  onRun: (run: number, runs: number) => void = () => {},
): Promise<Layout> {
  if (pieces.length === 0) return { pieces: [], centers: [] }
  let finished = 0
  const runs = await Promise.all(
    Array.from({ length: restarts }, (_, run) =>
      runner.run('annealRun', [pieces, board, run, iterations]).then((result) => {
        onRun(++finished, restarts)
        return result
      }),
    ),
  )
  return bestRun(runs).layout
}
