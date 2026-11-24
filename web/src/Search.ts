// Bản TS của src/experiments/kotlin/ra3/Search.kt: bộ duyệt theo phương pháp sinh, có cắt nhánh, trên bản đồ căn cứ. Cách
// duyệt, cách cắt nhánh và cách tính k/N ghi ở đầu Search.kt. Bản này duyệt tuần tự trên luồng gọi run(); chia nhánh
// cho nhóm Web Worker là việc của giai đoạn sau.
import { popcount } from './Anneal.ts'
import { GRID_HEIGHT, GRID_WIDTH, isOpen, type Board, type Kind, type Layout, type Piece } from './Model.ts'

const EPS = 1e-9
const W = GRID_WIDTH
const H = GRID_HEIGHT

export function addLog10(a: number, b: number): number {
  if (a === -Infinity) return b
  if (b === -Infinity) return a
  const hi = Math.max(a, b)
  const lo = Math.min(a, b)
  return hi + Math.log10(1 + Math.pow(10, lo - hi))
}

export interface SearchProgress {
  nodes: number
  doneLog: number
  totalLog: number
  best: number
  ceiling: number
  completed: boolean
}

interface PieceType {
  id: string
  kind: Kind
  level: number
  value: number
  needMask: number
  radius: number
  count: number
}

// bestEnergy: mốc ban đầu. upperBound: cận trên toàn cục đã biết (ví dụ cận chia kho theo vùng); mặc định là mức
// trần. tickEvery: gọi onTick sau mỗi chừng ấy nút. Lỗi ném ra từ onBest hay onTick dừng bộ duyệt và tới nơi gọi run().
export interface SearchOptions {
  bestEnergy?: number
  upperBound?: number
  onBest?: (energy: number, layout: Layout) => void
  onTick?: (progress: SearchProgress) => void
  tickEvery?: number
}

export class Search {
  private readonly types: PieceType[]
  private readonly isRefiner: boolean[]
  private readonly isAmp: boolean[]
  private readonly needCount: number[]
  private readonly typeValue: number[]
  private readonly typeRadius: number[]
  private readonly maxFactor: number
  readonly ceiling: number
  private readonly openCells: number[]
  private readonly m: number
  private readonly neighbors: Int32Array // 4 ô kề đặt được của mỗi ô, -1 nếu ngoài lưới hoặc không đặt được
  private readonly fixList: number[][]
  private readonly logFact: Float64Array
  private readonly pieceCount: number
  readonly totalLog: number
  private readonly upperBound: number
  private readonly onBest: (energy: number, layout: Layout) => void
  private readonly onTick: (progress: SearchProgress) => void
  private readonly tickEvery: number

  // Trạng thái duyệt.
  private best: number
  private nodes = 0
  private doneLog = -Infinity
  private readonly role = new Int8Array(W * H).fill(-1) // -1: không có piece; k >= 0: piece loại k
  private readonly counts: number[]
  private remaining: number
  private sumLogFactCounts: number
  private readonly amps: Int32Array // ô của các amp đã đặt
  private ampCount = 0
  private lossFixed = 0

  constructor(pieces: Piece[], board: Board, options: SearchOptions = {}) {
    // Gom piece giống nhau (cùng công trình, cùng cấp) thành một loại để không sinh hoán vị trùng.
    const byKey = new Map<string, PieceType>()
    for (const p of pieces) {
      const key = `${p.id}@${p.level}`
      const type = byKey.get(key) ?? { id: p.id, kind: p.kind, level: p.level, value: p.value, needMask: p.needMask, radius: p.radius, count: 0 }
      type.count++
      byKey.set(key, type)
    }
    this.types = [...byKey.values()].sort(
      (a, b) => (a.kind === 'refiner' ? 0 : 1) - (b.kind === 'refiner' ? 0 : 1) || b.value - a.value || b.radius - a.radius,
    )
    const types = this.types
    this.isRefiner = types.map((t) => t.kind === 'refiner')
    this.isAmp = types.map((t) => t.kind === 'amp')
    this.needCount = types.map((t) => popcount(t.needMask))
    this.typeValue = types.map((t) => t.value)
    this.typeRadius = types.map((t) => t.radius)
    const ampTypes = types.filter((t) => t.kind === 'amp')
    this.maxFactor = Math.max(1, ...ampTypes.map((t) => t.value))
    const maxRadius = Math.max(0, ...ampTypes.map((t) => t.radius))
    this.ceiling = types.filter((t) => t.kind === 'refiner').reduce((s, t) => s + t.value * t.count * this.maxFactor, 0)

    this.openCells = []
    for (let cell = 0; cell < W * H; cell++) if (board.open[cell]) this.openCells.push(cell)
    const m = (this.m = this.openCells.length)
    this.neighbors = new Int32Array(W * H * 4)
    for (let cell = 0; cell < W * H; cell++) {
      const x = cell % W
      const y = Math.floor(cell / W)
      this.neighbors[cell * 4] = isOpen(board, x - 1, y) ? cell - 1 : -1
      this.neighbors[cell * 4 + 1] = isOpen(board, x + 1, y) ? cell + 1 : -1
      this.neighbors[cell * 4 + 2] = isOpen(board, x, y - 1) ? cell - W : -1
      this.neighbors[cell * 4 + 3] = isOpen(board, x, y + 1) ? cell + W : -1
    }

    // Refiner ở ô f có cả vùng bán kính maxRadius đã quyết xong khi bộ duyệt tới ô f + maxRadius * W + 1.
    this.fixList = Array.from({ length: m }, () => [])
    if (maxRadius > 0) {
      let prev = -1
      for (let pos = 0; pos < m; pos++) {
        const cell = this.openCells[pos]
        for (let i = prev + 1; i <= cell; i++) {
          const f = i - maxRadius * W - 1
          if (f >= 0) this.fixList[pos].push(f)
        }
        prev = cell
      }
    }

    this.logFact = new Float64Array(m + 1)
    for (let i = 2; i <= m; i++) this.logFact[i] = this.logFact[i - 1] + Math.log10(i)

    this.pieceCount = pieces.length
    const initialSumLogFactCounts = types.reduce((s, t) => s + this.logFact[t.count], 0)
    this.totalLog = this.pieceCount <= m ? this.logFact[m] - initialSumLogFactCounts - this.logFact[m - this.pieceCount] : -Infinity

    this.best = options.bestEnergy ?? -1
    this.upperBound = options.upperBound ?? Infinity
    this.onBest = options.onBest ?? (() => {})
    this.onTick = options.onTick ?? (() => {})
    this.tickEvery = options.tickEvery ?? 4096
    this.counts = types.map((t) => t.count)
    this.remaining = this.pieceCount
    this.sumLogFactCounts = initialSumLogFactCounts
    this.amps = new Int32Array(this.pieceCount)
  }

  progress(completed = false): SearchProgress {
    return { nodes: this.nodes, doneLog: this.doneLog, totalLog: this.totalLog, best: this.best, ceiling: this.ceiling, completed }
  }

  run(): SearchProgress {
    if (this.pieceCount <= this.m) this.search(0)
    return this.progress(true)
  }

  private addDone(log: number) {
    this.doneLog = addLog10(this.doneLog, log)
  }

  private subtreeLog(slots: number): number {
    return this.logFact[slots] - this.sumLogFactCounts - this.logFact[slots - this.remaining]
  }

  private factorAt(cell: number): number {
    const x = cell % W
    const y = Math.floor(cell / W)
    let factor = 1
    for (let i = 0; i < this.ampCount; i++) {
      const a = this.amps[i]
      const k = this.role[a]
      if (this.typeValue[k] > factor && Math.abs((a % W) - x) + Math.abs(Math.floor(a / W) - y) <= this.typeRadius[k]) factor = this.typeValue[k]
    }
    return factor
  }

  private roomOk(cell: number): boolean {
    if (cell < 0) return true
    const k = this.role[cell]
    if (k < 0 || !this.isRefiner[k]) return true
    let room = 0
    for (let i = cell * 4; i < cell * 4 + 4; i++) {
      const nb = this.neighbors[i]
      if (nb >= 0 && this.role[nb] < 0) room++
    }
    return this.needCount[k] <= room
  }

  // Đặt piece ở cell làm giảm chỗ trống của chính nó và của các ô kề.
  private roomOkAround(cell: number): boolean {
    if (!this.roomOk(cell)) return false
    for (let i = cell * 4; i < cell * 4 + 4; i++) if (!this.roomOk(this.neighbors[i])) return false
    return true
  }

  // Gán loại cho các ô center sao cho mọi refiner đủ loại cần. Trả về map ô -> loại, hoặc null.
  private assignCenters(refinerCells: number[]): Map<number, number> | null {
    const { role, neighbors, needCount, types } = this
    const centerType = new Map<number, number>()
    const order = [...refinerCells].sort((a, b) => needCount[role[b]] - needCount[role[a]])
    const satisfy = (i: number): boolean => {
      if (i === order.length) return true
      const c = order[i]
      const need = types[role[c]].needMask
      let have = 0
      const free: number[] = []
      for (let j = c * 4; j < c * 4 + 4; j++) {
        const nb = neighbors[j]
        if (nb < 0 || role[nb] >= 0) continue
        const type = centerType.get(nb)
        if (type !== undefined) have |= 1 << type
        else free.push(nb)
      }
      const missing = need & ~have
      if (missing === 0) return satisfy(i + 1)
      if (popcount(missing) > free.length) return false
      const t = [0, 1, 2].find((b) => (missing & (1 << b)) !== 0)!
      for (const cell of free) {
        centerType.set(cell, t)
        if (satisfy(i)) return true
        centerType.delete(cell)
      }
      return false
    }
    return satisfy(0) ? centerType : null
  }

  private evaluateLeaf() {
    const placed = this.openCells.filter((c) => this.role[c] >= 0)
    const refinerCells = placed.filter((c) => this.isRefiner[this.role[c]])
    let energy = 0
    for (const c of refinerCells) energy += this.typeValue[this.role[c]] * this.factorAt(c)
    if (energy <= this.best + EPS) return
    const centers = this.assignCenters(refinerCells)
    if (centers === null) return
    this.best = energy
    this.onBest(energy, {
      pieces: placed.map((c) => ({ x: c % W, y: Math.floor(c / W), id: this.types[this.role[c]].id, level: this.types[this.role[c]].level })),
      centers: [...centers].map(([c, type]) => ({ x: c % W, y: Math.floor(c / W), type })),
    })
  }

  private tick() {
    if (++this.nodes % this.tickEvery === 0) this.onTick(this.progress())
  }

  private search(pos: number) {
    this.tick()
    const { m, role, counts, types, logFact } = this
    // Refiner nào có vùng xung quanh đã quyết xong thì chốt hệ số và cộng phần năng lượng mất.
    const lossBefore = this.lossFixed
    if (pos < m) {
      for (const f of this.fixList[pos]) {
        const k = role[f]
        if (k < 0 || !this.isRefiner[k]) continue
        const loss = this.typeValue[k] * (this.maxFactor - this.factorAt(f))
        if (loss > 0) this.lossFixed += loss
      }
    }
    try {
      if (Math.min(this.ceiling - this.lossFixed, this.upperBound) <= this.best + EPS) {
        this.addDone(this.subtreeLog(m - pos))
        return
      }
      if (this.remaining === 0) {
        this.evaluateLeaf()
        this.addDone(0)
        return
      }

      const cell = this.openCells[pos]
      for (let k = 0; k < types.length; k++) {
        if (counts[k] === 0) continue
        this.sumLogFactCounts += logFact[counts[k] - 1] - logFact[counts[k]]
        counts[k]--
        this.remaining--
        role[cell] = k
        if (this.isAmp[k]) this.amps[this.ampCount++] = cell
        if (this.roomOkAround(cell)) this.search(pos + 1)
        else this.addDone(this.subtreeLog(m - pos - 1))
        if (this.isAmp[k]) this.ampCount--
        role[cell] = -1
        counts[k]++
        this.remaining++
        this.sumLogFactCounts += logFact[counts[k]] - logFact[counts[k] - 1]
      }
      if (m - pos - 1 >= this.remaining) this.search(pos + 1)
    } finally {
      // Phần mất đã chốt ở nút này được trả lại khi rời nút, kể cả khi onBest hay onTick ném lỗi.
      this.lossFixed = lossBefore
    }
  }
}
