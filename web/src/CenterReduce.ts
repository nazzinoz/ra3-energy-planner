// Bản TS của src/experiments/kotlin/ra3/CenterReduce.kt, cùng thứ tự hàm: giảm số process center bằng simulated annealing
// trên tập center và vị trí amp, miễn năng lượng không thấp hơn bố cục ban đầu. Sau mỗi bước, refiner được xếp lại
// tối ưu vào các ô trống kề center bằng luồng chi phí nhỏ nhất. Lập luận ghi ở CenterReduce.kt.
//
// Mỗi lượt là một lời gọi reduceCentersRun hoặc reduceAtAmpsOnce độc lập (một việc của Jobs.ts); reduceCenters và
// reduceCentersAtAmps giao các lượt của một vòng cho runner cùng lúc rồi xét kết quả theo số thứ tự lượt. Math.pow và
// Math.exp của V8 có thể lệch JVM ở bit cuối, nên cùng hạt mà hai bản vẫn có thể ra số center khác nhau.
import { Mulberry32 } from './Anneal.ts'
import { minimizeCenters } from './Centers.ts'
import { Expired, type Runner } from './Jobs.ts'
import { BUILDING_BY_ID, GRID_HEIGHT, GRID_WIDTH, evaluateLayout, isOpen, type Board, type Layout, type Piece, type PlacedCenter, type PlacedPiece } from './Model.ts'

const CELLS = GRID_WIDTH * GRID_HEIGHT
const NO_CENTER = -1
const START_TEMP = 1.5
const END_TEMP = 0.05
const CYCLES = 4 // số lần hạ nhiệt từ START_TEMP xuống END_TEMP trong một lượt
const AMP_SHIFT_RATE = 0.12
const DEFICIT_WEIGHT = 1.0 // phạt cho mỗi đơn vị năng lượng hụt dưới bố cục ban đầu
const MISSING_WEIGHT = 50.0 // phạt cho mỗi refiner không còn chỗ
const PLACE_BONUS = 10_000.0 // cộng vào giá trị mỗi refiner được xếp, để luồng ưu tiên xếp đủ
const ENERGY_EPS = 1e-6
const AMP_STEPS = [
  [1, 0],
  [-1, 0],
  [0, 1],
  [0, -1],
  [1, 1],
  [1, -1],
  [-1, 1],
  [-1, -1],
]

// 4 ô kề của mỗi ô theo thứ tự trái, phải, trên, dưới; -1 nếu ngoài lưới.
const GRID_NEIGHBORS = new Int32Array(CELLS * 4)
for (let cell = 0; cell < CELLS; cell++) {
  const x = cell % GRID_WIDTH
  const y = Math.floor(cell / GRID_WIDTH)
  GRID_NEIGHBORS[cell * 4] = x > 0 ? cell - 1 : -1
  GRID_NEIGHBORS[cell * 4 + 1] = x < GRID_WIDTH - 1 ? cell + 1 : -1
  GRID_NEIGHBORS[cell * 4 + 2] = y > 0 ? cell - GRID_WIDTH : -1
  GRID_NEIGHBORS[cell * 4 + 3] = y < GRID_HEIGHT - 1 ? cell + GRID_WIDTH : -1
}

interface RefinerType {
  id: string
  level: number
  value: number
  need: number
  count: number
}
interface AmpPiece {
  id: string
  level: number
  value: number
  radius: number
}

// Luồng chi phí nhỏ nhất trên đồ thị nhỏ, đường tăng tìm bằng SPFA. Chi phí là số thực.
class MinCostFlow {
  private readonly to: Int32Array
  private readonly cap: Int32Array
  private readonly cost: Float64Array
  private readonly next: Int32Array
  private readonly head: Int32Array
  private size = 0
  private readonly dist: Float64Array
  private readonly prevEdge: Int32Array
  private readonly inQueue: Uint8Array
  private readonly queue: Int32Array
  totalCost = 0
  private readonly n: number

  constructor(n: number, maxEdges: number) {
    this.n = n
    this.to =new Int32Array(2 * maxEdges)
    this.cap = new Int32Array(2 * maxEdges)
    this.cost = new Float64Array(2 * maxEdges)
    this.next = new Int32Array(2 * maxEdges)
    this.head = new Int32Array(n).fill(-1)
    this.dist = new Float64Array(n)
    this.prevEdge = new Int32Array(n)
    this.inQueue = new Uint8Array(n)
    this.queue = new Int32Array(n + 1)
  }

  clear() {
    this.size = 0
    this.head.fill(-1)
  }

  // Thêm cạnh u -> v, trả về chỉ số cạnh để đọc luồng qua nó sau khi chạy.
  edge(u: number, v: number, capacity: number, c: number): number {
    const s = this.size
    this.to[s] = v
    this.cap[s] = capacity
    this.cost[s] = c
    this.next[s] = this.head[u]
    this.head[u] = s
    this.to[s + 1] = u
    this.cap[s + 1] = 0
    this.cost[s + 1] = -c
    this.next[s + 1] = this.head[v]
    this.head[v] = s + 1
    this.size = s + 2
    return s
  }

  flowOn(e: number): number {
    return this.cap[e ^ 1]
  }

  // Đẩy luồng lớn nhất từ s tới t với chi phí nhỏ nhất; trả về lượng luồng, chi phí ghi vào totalCost.
  run(s: number, t: number): number {
    const { n, to, cap, cost, next, head, dist, prevEdge, inQueue, queue } = this
    let flow = 0
    this.totalCost = 0
    while (true) {
      dist.fill(Infinity)
      dist[s] = 0
      let qHead = 0
      let qTail = 0
      queue[qTail++] = s
      inQueue[s] = 1
      while (qHead !== qTail) {
        const u = queue[qHead]
        qHead = qHead === n ? 0 : qHead + 1
        inQueue[u] = 0
        for (let e = head[u]; e >= 0; e = next[e]) {
          const v = to[e]
          if (cap[e] > 0 && dist[u] + cost[e] < dist[v] - 1e-9) {
            dist[v] = dist[u] + cost[e]
            prevEdge[v] = e
            if (!inQueue[v]) {
              inQueue[v] = 1
              queue[qTail] = v
              qTail = qTail === n ? 0 : qTail + 1
            }
          }
        }
      }
      if (dist[t] === Infinity) return flow
      let push = Number.MAX_SAFE_INTEGER
      for (let v = t; v !== s; v = to[prevEdge[v] ^ 1]) push = Math.min(push, cap[prevEdge[v]])
      for (let v = t; v !== s; v = to[prevEdge[v] ^ 1]) {
        const e = prevEdge[v]
        cap[e] -= push
        cap[e ^ 1] += push
      }
      flow += push
      this.totalCost += push * dist[t]
    }
  }
}

class ReduceState {
  readonly centerAt = new Int32Array(CELLS).fill(NO_CENTER)
  readonly ampPos: Int32Array
  readonly ampAt = new Int32Array(CELLS).fill(-1)
  centers = 0
  private readonly factorLevels: Float64Array
  readonly totalRefiners: number

  // Kết quả của lần evaluate gần nhất.
  placed = 0
  energy = 0

  // Nhóm của mỗi ô: tập loại center kề x số mức hệ số + mức hệ số ở ô đó; -1 nếu ô không trống hoặc không kề center
  // nào. classCount đếm số ô của mỗi nhóm, cập nhật mỗi khi center hay amp đổi chỗ.
  private readonly classCount: Int32Array
  private readonly cellClass = new Int32Array(CELLS).fill(-1)
  private readonly factorAt = new Int32Array(CELLS)
  private readonly flow: MinCostFlow
  private readonly typeClassEdge: Int32Array[]
  readonly types: RefinerType[]
  readonly amps: AmpPiece[]
  readonly board: Board

  constructor(types: RefinerType[], amps: AmpPiece[], board: Board) {
    this.types = types
    this.amps = amps
    this.board = board
    this.ampPos =new Int32Array(amps.length)
    this.factorLevels = Float64Array.from(new Set([...amps.map((a) => a.value), 1.0])).sort()
    this.totalRefiners = types.reduce((sum, t) => sum + t.count, 0)
    this.classCount = new Int32Array(8 * this.factorLevels.length)
    const classes = this.classCount.length
    this.flow = new MinCostFlow(2 + types.length + classes, types.length * (classes + 1) + classes)
    this.typeClassEdge = types.map(() => new Int32Array(classes).fill(-1))
  }

  setCenter(cell: number, type: number) {
    if (this.centerAt[cell] !== NO_CENTER) this.centers--
    if (type !== NO_CENTER) this.centers++
    this.centerAt[cell] = type
    this.refresh(cell)
    for (let i = cell * 4; i < cell * 4 + 4; i++) if (GRID_NEIGHBORS[i] >= 0) this.refresh(GRID_NEIGHBORS[i])
  }

  setAmp(a: number, cell: number) {
    const old = this.ampPos[a]
    if (this.ampAt[old] === a) this.ampAt[old] = -1
    this.ampPos[a] = cell
    this.ampAt[cell] = a
    this.recomputeFactors()
  }

  // Tính lại mức hệ số rồi nhóm của mọi ô; gọi sau khi amp đổi chỗ.
  recomputeFactors() {
    for (let cell = 0; cell < CELLS; cell++) {
      const x = cell % GRID_WIDTH
      const y = Math.floor(cell / GRID_WIDTH)
      let factor = 1.0
      for (let a = 0; a < this.amps.length; a++) {
        const ac = this.ampPos[a]
        if (Math.abs((ac % GRID_WIDTH) - x) + Math.abs(Math.floor(ac / GRID_WIDTH) - y) <= this.amps[a].radius && this.amps[a].value > factor) {
          factor = this.amps[a].value
        }
      }
      this.factorAt[cell] = this.factorLevels.findIndex((level) => Math.abs(level - factor) < 1e-12)
    }
    for (let cell = 0; cell < CELLS; cell++) this.refresh(cell)
  }

  private refresh(cell: number) {
    let have = 0
    for (let i = cell * 4; i < cell * 4 + 4; i++) {
      const nb = GRID_NEIGHBORS[i]
      if (nb >= 0 && this.centerAt[nb] !== NO_CENTER) have |= 1 << this.centerAt[nb]
    }
    const next = have !== 0 && this.isFree(cell) ? have * this.factorLevels.length + this.factorAt[cell] : -1
    const old = this.cellClass[cell]
    if (old === next) return
    if (old >= 0) this.classCount[old]--
    if (next >= 0) this.classCount[next]++
    this.cellClass[cell] = next
  }

  isFree(cell: number): boolean {
    return this.board.open[cell] === 1 && this.centerAt[cell] === NO_CENTER && this.ampAt[cell] < 0
  }

  // Xếp refiner tối ưu vào các ô trống kề center; cập nhật placed và energy.
  evaluate() {
    const { flow, classCount, factorLevels, types, typeClassEdge } = this
    flow.clear()
    const source = 0
    const sink = 1
    const classNode = 2 + types.length
    for (let k = 0; k < types.length; k++) {
      const type = types[k]
      flow.edge(source, 2 + k, type.count, 0)
      for (let j = 0; j < classCount.length; j++) {
        typeClassEdge[k][j] = -1
        if (classCount[j] === 0 || (type.need & ~Math.floor(j / factorLevels.length)) !== 0) continue
        const gain = type.value * factorLevels[j % factorLevels.length]
        typeClassEdge[k][j] = flow.edge(2 + k, classNode + j, type.count, -(gain + PLACE_BONUS))
      }
    }
    for (let j = 0; j < classCount.length; j++) if (classCount[j] > 0) flow.edge(classNode + j, sink, classCount[j], 0)
    this.placed = flow.run(source, sink)
    this.energy = -flow.totalCost - PLACE_BONUS * this.placed
  }

  // Dựng bố cục từ cách xếp của lần evaluate gần nhất.
  toLayout(): Layout {
    const perClass: number[][] = Array.from({ length: this.classCount.length }, () => [])
    for (let k = 0; k < this.types.length; k++) {
      for (let j = 0; j < this.classCount.length; j++) {
        const e = this.typeClassEdge[k][j]
        if (e >= 0) for (let f = this.flow.flowOn(e); f > 0; f--) perClass[j].push(k)
      }
    }
    const pieces: PlacedPiece[] = []
    for (let cell = 0; cell < CELLS; cell++) {
      if (this.cellClass[cell] < 0) continue
      const list = perClass[this.cellClass[cell]]
      if (list.length === 0) continue
      const type = this.types[list.pop()!]
      pieces.push({ x: cell % GRID_WIDTH, y: Math.floor(cell / GRID_WIDTH), id: type.id, level: type.level })
    }
    this.amps.forEach((amp, a) => pieces.push({ x: this.ampPos[a] % GRID_WIDTH, y: Math.floor(this.ampPos[a] / GRID_WIDTH), id: amp.id, level: amp.level }))
    const centers: PlacedCenter[] = []
    for (let cell = 0; cell < CELLS; cell++) {
      if (this.centerAt[cell] !== NO_CENTER) centers.push({ x: cell % GRID_WIDTH, y: Math.floor(cell / GRID_WIDTH), type: this.centerAt[cell] })
    }
    return { pieces, centers }
  }
}

const pick = (n: number, rng: Mulberry32) => Math.floor(rng.next() * n)

function nearCell(cell: number, radius: number, rng: Mulberry32): number {
  const x = Math.min(GRID_WIDTH - 1, Math.max(0, (cell % GRID_WIDTH) + pick(2 * radius + 1, rng) - radius))
  const y = Math.min(GRID_HEIGHT - 1, Math.max(0, Math.floor(cell / GRID_WIDTH) + pick(2 * radius + 1, rng) - radius))
  return y * GRID_WIDTH + x
}

// Một lượt anneal từ bố cục start, tối đa iterations vòng hoặc timeLimitMs mili giây (không tính thời gian tạm dừng:
// checkpoint trả về số mili giây đã đứng chờ, hoặc ném lỗi để huỷ). Trả về bố cục ít center nhất có năng lượng không
// thấp hơn target, hoặc null nếu không có. moveAmps = false thì amp đứng yên, chỉ center đổi; refiner trong start chỉ
// dùng để đếm loại, không dùng vị trí.
function reduceRun(
  start: Layout,
  board: Board,
  target: number,
  iterations: number,
  timeLimitMs: number,
  rng: Mulberry32,
  checkpoint: () => number,
  moveAmps = true,
): Layout | null {
  const typeByKey = new Map<string, RefinerType>()
  for (const p of start.pieces) {
    const b = BUILDING_BY_ID.get(p.id)!
    if (b.kind !== 'refiner') continue
    const key = `${p.id}@${p.level}`
    const type = typeByKey.get(key)
    if (type === undefined) typeByKey.set(key, { id: p.id, level: p.level, value: b.values[p.level - 1], need: b.needMask, count: 1 })
    else type.count++
  }
  const types = [...typeByKey.values()]
  const ampPieces = start.pieces.filter((p) => BUILDING_BY_ID.get(p.id)!.kind === 'amp')
  const amps = ampPieces.map((p) => {
    const b = BUILDING_BY_ID.get(p.id)!
    return { id: p.id, level: p.level, value: b.values[p.level - 1], radius: b.radius }
  })
  const state = new ReduceState(types, amps, board)
  ampPieces.forEach((p, a) => {
    const cell = p.y * GRID_WIDTH + p.x
    state.ampPos[a] = cell
    state.ampAt[cell] = a
  })
  state.recomputeFactors()
  for (const c of start.centers) state.setCenter(c.y * GRID_WIDTH + c.x, c.type)

  const score = () => state.centers + MISSING_WEIGHT * (state.totalRefiners - state.placed) + DEFICIT_WEIGHT * Math.max(0, target - state.energy)
  const feasible = () => state.placed === state.totalRefiners && state.energy >= target - ENERGY_EPS

  state.evaluate()
  let current = score()
  let best: Layout | null = null
  let bestCenters = Infinity
  if (feasible()) {
    best = state.toLayout()
    bestCenters = state.centers
  }

  // Nhật ký để hoàn tác: (ô, loại center cũ) hoặc (-1 - amp, ô cũ của amp).
  const undoCell: number[] = []
  const undoValue: number[] = []
  const setCenter = (cell: number, type: number) => {
    undoCell.push(cell)
    undoValue.push(state.centerAt[cell])
    state.setCenter(cell, type)
  }
  const moveAmp = (a: number, cell: number) => {
    undoCell.push(-1 - a)
    undoValue.push(state.ampPos[a])
    state.setAmp(a, cell)
  }
  const undo = () => {
    for (let i = undoCell.length - 1; i >= 0; i--) {
      const c = undoCell[i]
      if (c >= 0) state.setCenter(c, undoValue[i])
      else state.setAmp(-1 - c, undoValue[i])
    }
    undoCell.length = 0
    undoValue.length = 0
  }
  const inGrid = (x: number, y: number) => x >= 0 && x < GRID_WIDTH && y >= 0 && y < GRID_HEIGHT

  // Dời amp a một bước cùng các center trong khối quanh nó (vùng cùng vành ngoài), để các vùng xích lại và dùng chung
  // center ở vành ngoài.
  const shiftAmp = (a: number, vx: number, vy: number): boolean => {
    const ax = state.ampPos[a] % GRID_WIDTH
    const ay = Math.floor(state.ampPos[a] / GRID_WIDTH)
    if (!inGrid(ax + vx, ay + vy)) return false
    const goal = (ay + vy) * GRID_WIDTH + ax + vx
    if (state.ampAt[goal] >= 0 || !isOpen(board, ax + vx, ay + vy)) return false
    const reach = amps[a].radius + 1
    const moved: [number, number][] = []
    for (let y = ay - reach; y <= ay + reach; y++) {
      for (let x = ax - reach; x <= ax + reach; x++) {
        if (!inGrid(x, y) || Math.abs(x - ax) + Math.abs(y - ay) > reach) continue
        const cell = y * GRID_WIDTH + x
        if (state.centerAt[cell] === NO_CENTER) continue
        if (!inGrid(x + vx, y + vy)) return false
        moved.push([cell, state.centerAt[cell]])
      }
    }
    for (const [cell] of moved) setCenter(cell, NO_CENTER)
    if (state.centerAt[goal] !== NO_CENTER) setCenter(goal, NO_CENTER)
    moveAmp(a, goal)
    for (const [cell, type] of moved) {
      const shifted = cell + vy * GRID_WIDTH + vx
      if (state.ampAt[shifted] < 0 && board.open[shifted] === 1) setCenter(shifted, type)
    }
    return true
  }

  // Nhiệt độ chỉ tính theo số vòng, để kết quả không phụ thuộc tốc độ máy; giới hạn thời gian chỉ để chặn trường hợp
  // máy quá chậm.
  const centerCells = new Int32Array(CELLS)
  let deadline = Date.now() + timeLimitMs
  for (let i = 0; i < iterations; i++) {
    if ((i & 255) === 0) {
      deadline += checkpoint()
      if (Date.now() >= deadline) break
    }
    const temp = START_TEMP * Math.pow(END_TEMP / START_TEMP, ((i / iterations) * CYCLES) % 1)
    let count = 0
    for (let cell = 0; cell < CELLS; cell++) if (state.centerAt[cell] !== NO_CENTER) centerCells[count++] = cell
    if (count === 0) break
    const move = rng.next()
    if (move < AMP_SHIFT_RATE) {
      if (amps.length === 0 || !moveAmps) continue
      const [vx, vy] = AMP_STEPS[pick(AMP_STEPS.length, rng)]
      if (!shiftAmp(pick(amps.length, rng), vx, vy)) continue
    } else if (move < 0.3) {
      setCenter(centerCells[pick(count, rng)], NO_CENTER)
    } else if (move < 0.5) {
      const cell = nearCell(centerCells[pick(count, rng)], 2, rng)
      if (!state.isFree(cell)) continue
      setCenter(cell, pick(3, rng))
    } else if (move < 0.82) {
      const from = centerCells[pick(count, rng)]
      const to = nearCell(from, 2, rng)
      if (!state.isFree(to)) continue
      const type = state.centerAt[from]
      setCenter(from, NO_CENTER)
      setCenter(to, type)
    } else {
      const cell = centerCells[pick(count, rng)]
      setCenter(cell, (state.centerAt[cell] + 1 + pick(2, rng)) % 3)
    }
    state.evaluate()
    const next = score()
    const delta = next - current
    if (delta <= 0 || rng.next() < Math.exp(-delta / temp)) {
      current = next
      undoCell.length = 0
      undoValue.length = 0
      if (feasible() && state.centers < bestCenters) {
        bestCenters = state.centers
        best = state.toLayout()
      }
    } else {
      undo()
    }
  }
  return best
}

// Kết quả của một lượt chỉ được nhận khi mọi refiner hoạt động, năng lượng không thấp hơn target và ít center hơn
// best. Các lượt của một vòng phải được xét theo số thứ tự, để lượt bằng nhau thì lấy lượt có số thứ tự nhỏ hơn.
function better(result: Layout | null, best: Layout | null, target: number): boolean {
  if (result === null || (best !== null && result.centers.length >= best.centers.length)) return false
  const check = evaluateLayout(result)
  return check.inactive === 0 && check.energy >= target - ENERGY_EPS
}

// Lượt run của vòng round trong reduceCenters, xuất phát từ start (bố cục tốt nhất của vòng trước); target là năng
// lượng của bố cục ban đầu.
export function reduceCentersRun(
  start: Layout,
  board: Board,
  target: number,
  round: number,
  run: number,
  iterations: number,
  timeLimitMs: number,
  checkpoint: () => number = () => 0,
): Layout | null {
  const rng = new Mulberry32((round * 1_000_003 + run * 6271 + 101) | 0)
  const result = reduceRun(start, board, target, iterations, timeLimitMs, rng, checkpoint)
  return result === null ? null : minimizeCenters(result, board)
}

// Chạy rounds vòng nối tiếp; mỗi vòng giao restarts lượt cho runner cùng lúc, bắt đầu từ bố cục tốt nhất của vòng
// trước, mỗi lượt tối đa iterations vòng hoặc timeLimitMs mili giây. Bố cục phải có mọi refiner hoạt động; nếu không
// thì trả lại nguyên bố cục.
export async function reduceCenters(
  runner: Runner,
  layout: Layout,
  board: Board,
  restarts = 16,
  rounds = 3,
  iterations = 300_000,
  timeLimitMs = 15_000,
): Promise<Layout> {
  const evaluation = evaluateLayout(layout)
  if (evaluation.inactive > 0) return layout
  let best = await runner.run('minimizeCenters', [layout, board])
  if (!best.pieces.some((p) => BUILDING_BY_ID.get(p.id)!.kind === 'refiner')) return best
  for (let round = 0; round < rounds; round++) {
    const start = best
    const results = await Promise.all(
      Array.from({ length: restarts }, (_, run) => runner.run('reduceCentersRun', [start, board, evaluation.energy, round, run, iterations, timeLimitMs])),
    )
    for (const result of results) if (better(result, best, evaluation.energy)) best = result!
  }
  return best
}

// Center dày đặc quanh các amp, làm điểm xuất phát khi chưa có bố cục nào với các amp đó: mọi ô cách một amp không quá
// bán kính + 1, đặt được, có x + y chẵn, loại x mod 3.
export function denseCenters(amps: PlacedPiece[], board: Board): PlacedCenter[] {
  const ampCells = new Set(amps.map((a) => a.y * GRID_WIDTH + a.x))
  const result: PlacedCenter[] = []
  for (let y = 0; y < GRID_HEIGHT; y++) {
    for (let x = 0; x < GRID_WIDTH; x++) {
      if ((x + y) % 2 !== 0 || !isOpen(board, x, y) || ampCells.has(y * GRID_WIDTH + x)) continue
      if (!amps.some((a) => Math.abs(a.x - x) + Math.abs(a.y - y) <= BUILDING_BY_ID.get(a.id)!.radius + 1)) continue
      result.push({ x, y, type: x % 3 })
    }
  }
  return result
}

// Hạt của lượt run ở vòng round trong reduceCentersAtAmps.
export function reduceAtAmpsSeed(seed: number, round: number, run: number): number {
  return (seed * 7_919 + round * 1_000_003 + run * 6271 + 101) | 0
}

// Tiến độ của reduceCentersAtAmps để chạy tiếp: vòng round xuất phát từ from, best là bố cục tốt nhất của các vòng trước,
// done là kết quả các lượt đã xong của vòng round.
export interface AtAmpsProgress {
  round: number
  from: PlacedCenter[]
  best: Layout | null
  done: { run: number; layout: Layout | null }[]
}

// Bố cục ít center nhất tìm được với amp đứng yên ở amps, xuất phát từ startCenters. Mỗi vòng giao restarts lượt cho
// runner cùng lúc, từ bố cục tốt nhất của vòng trước. Trả về null nếu không lượt nào xếp được mọi refiner của pieces
// với năng lượng không thấp hơn target. stop() trả về true thì không chạy các vòng còn lại; một vòng bị runner ném Expired
// mà stop() trả về true thì bỏ vòng đó, trả về bố cục tốt nhất của các vòng trước. Mỗi lượt xong thì onProgress nhận tiến
// độ mới; truyền tiến độ đó vào resume thì chạy tiếp từ đó, không giao lại lượt đã xong, và ra cùng kết quả như chạy một
// mạch. Bản Kotlin không có stop, resume và onProgress; sweepCenters dùng chúng để không chạy lố thời gian tối đa và để
// lần chạy tiếp không làm lại phần đã chạy.
export async function reduceCentersAtAmps(
  runner: Runner,
  pieces: Piece[],
  board: Board,
  amps: PlacedPiece[],
  startCenters: PlacedCenter[],
  target: number,
  restarts = 16,
  rounds = 3,
  iterations = 300_000,
  timeLimitMs = 15_000,
  seed = 0,
  stop: () => boolean = () => false,
  resume: AtAmpsProgress | null = null,
  onProgress: (progress: AtAmpsProgress) => void = () => {},
): Promise<Layout | null> {
  let best = resume?.best ?? null
  let startFrom = resume?.from ?? startCenters
  let done = resume?.done ?? []
  for (let round = resume?.round ?? 0; round < rounds; round++) {
    if (round > 0 && stop()) break
    const from = startFrom
    const results = [...done]
    const missing = Array.from({ length: restarts }, (_, run) => run).filter((run) => !results.some((r) => r.run === run))
    // Chờ mọi lượt xong hoặc bị huỷ, để không lượt nào báo tiến độ sau khi hàm đã trả về. Một lượt lỗi thật thì huỷ các
    // lượt còn lại để lỗi tới chỗ gọi ngay.
    const failed = new AbortController()
    const settled = await Promise.allSettled(
      missing.map((run) =>
        runner
          .run('reduceAtAmpsOnce', [pieces, board, amps, from, target, iterations, timeLimitMs, reduceAtAmpsSeed(seed, round, run)], undefined, failed.signal)
          .then((layout) => {
            results.push({ run, layout })
            onProgress({ round, from, best, done: [...results] })
          })
          .catch((error) => {
            if (!(error instanceof Expired)) failed.abort()
            throw error
          }),
      ),
    )
    const failure = settled.find((s): s is PromiseRejectedResult => s.status === 'rejected' && !(s.reason instanceof Expired))
    if (failure !== undefined) throw failure.reason
    if (settled.some((s) => s.status === 'rejected')) {
      if (stop()) break
      throw new Expired()
    }
    for (const result of results.sort((a, b) => a.run - b.run)) if (better(result.layout, best, target)) best = result.layout
    if (best !== null) startFrom = best.centers
    done = []
    onProgress({ round: round + 1, from: startFrom, best, done })
  }
  return best
}

// Một lượt anneal với amp đứng yên, như một lượt của reduceCentersAtAmps.
export function reduceAtAmpsOnce(
  pieces: Piece[],
  board: Board,
  amps: PlacedPiece[],
  startCenters: PlacedCenter[],
  target: number,
  iterations: number,
  timeLimitMs: number,
  seed: number,
  checkpoint: () => number = () => 0,
): Layout | null {
  const refiners = pieces.filter((p) => p.kind === 'refiner').map((p) => ({ x: -1, y: -1, id: p.id, level: p.level }))
  const start = { pieces: [...refiners, ...amps], centers: startCenters }
  const result = reduceRun(start, board, target, iterations, timeLimitMs, new Mulberry32(seed), checkpoint, false)
  return result === null ? null : minimizeCenters(result, board)
}
