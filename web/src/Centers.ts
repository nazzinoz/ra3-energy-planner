// Bản TS của src/experiments/kotlin/ra3/Centers.kt, cùng thứ tự hàm: giảm số process center của một bố cục mà không đổi
// năng lượng, giữ nguyên chỗ của refiner và amp, và các cận dưới cho số center. Lập luận ghi ở Centers.kt.
import { BUILDING_BY_ID, CENTER_LABELS, GRID_WIDTH, evaluateLayout, inputKey, isOpen, toPieces, type Board, type Input, type Layout, type Piece } from './Model.ts'

const NODE_LIMIT_PER_CLUSTER = 200_000
const NEIGHBORS = [
  [1, 0],
  [-1, 0],
  [0, 1],
  [0, -1],
]

// Cận dưới cho số center của mọi bố cục có tất cả refiner hoạt động: mỗi loại center cần ít nhất (số refiner cần
// loại đó) / 4 center, làm tròn lên.
export function centerLowerBound(pieces: Piece[]): number {
  let total = 0
  for (let type = 0; type < CENTER_LABELS.length; type++) {
    const needing = pieces.filter((p) => p.kind === 'refiner' && ((p.needMask >> type) & 1) === 1).length
    total += Math.floor((needing + 3) / 4)
  }
  return total
}

// Cận dưới số center đã chứng minh riêng bằng máy (src/experiments); chỉ đúng với bố cục có năng lượng không thấp hơn
// energy. Phải giống PROVEN_CENTER_BOUNDS trong Centers.kt.
const PROVEN_CENTER_BOUNDS = new Map<string, { energy: number; centers: number }>([
  ['wood-4x1_amp-1x1', { energy: 72, centers: 2 }],
  ['wood-8x2_stone-4x2_amp-1x1', { energy: 295.2, centers: 6 }],
  ['wood-8x2_stone-4x2_iron-4x2_amp-1x2', { energy: 468, centers: 6 }],
  ['wood-12x3_stone-8x3_iron-8x3_woodStone-4x3_stoneIron-4x3_amp-2x3_effAmp-1x1', { energy: 1746.4, centers: 16 }],
  ['wood-12x3_stone-8x3_iron-8x3_woodStone-4x3_stoneIron-4x3_efficient-4x3_amp-2x3_effAmp-1x1', { energy: 2280.4, centers: 27 }],
  ['wood-12x3_stone-8x3_iron-8x3_woodStone-4x3_stoneIron-4x3_amp-2x3', { energy: 1672, centers: 14 }],
  ['wood-12x3_stone-8x3_iron-8x3_woodStone-4x3_stoneIron-4x3_efficient-4x3_amp-2x3', { energy: 2182, centers: 20 }],
  ['wood-12x4_stone-12x4_iron-12x4_woodStone-6x4_stoneIron-6x4_efficient-6x4_amp-3x4_effAmp-1x4', { energy: 4212, centers: 27 }],
  ['wood-12x5_stone-12x5_iron-12x5_woodStone-8x5_stoneIron-8x5_efficient-8x5_amp-3x5_effAmp-2x5', { energy: 6690, centers: 24 }],
  ['wood-12x5_stone-12x5_iron-12x5_woodStone-8x5_stoneIron-8x5_efficient-8x5_amp-3x2_effAmp-2x5', { energy: 6510, centers: 31 }],
])

// Cận đã chứng minh riêng cho cấu hình nếu có và áp dụng được ở mức năng lượng energy, không thì cận đơn giản.
export function centerLowerBoundAt(input: Input, energy: number): number {
  const simple = centerLowerBound(toPieces(input))
  const proven = PROVEN_CENTER_BOUNDS.get(inputKey(input))
  if (proven === undefined || energy < proven.energy - 1e-9) return simple
  return Math.max(simple, proven.centers)
}

// Bố cục phải có mọi refiner hoạt động; nếu không thì trả lại nguyên bố cục. Center chỉ đặt trên ô đặt được của board.
export function minimizeCenters(layout: Layout, board: Board, nodeLimit = NODE_LIMIT_PER_CLUSTER): Layout {
  if (evaluateLayout(layout).inactive > 0) return layout
  const types = CENTER_LABELS.length
  const cellOf = (x: number, y: number) => y * GRID_WIDTH + x
  const occupied = new Set(layout.pieces.map((p) => cellOf(p.x, p.y)))

  const candidateOf = new Map<number, number>() // ô * types + loại -> chỉ số ứng viên
  const candidateCell: number[] = []
  const candidateType: number[] = []
  const candidateCovers: number[][] = []
  const requirementOptions: number[][] = []
  for (const p of layout.pieces) {
    const building = BUILDING_BY_ID.get(p.id)!
    if (building.kind !== 'refiner') continue
    for (const type of building.needs) {
      const requirement = requirementOptions.length
      const options: number[] = []
      for (const [dx, dy] of NEIGHBORS) {
        const x = p.x + dx
        const y = p.y + dy
        if (!isOpen(board, x, y)) continue
        const cell = cellOf(x, y)
        if (occupied.has(cell)) continue
        let candidate = candidateOf.get(cell * types + type)
        if (candidate === undefined) {
          candidate = candidateCell.length
          candidateCell.push(cell)
          candidateType.push(type)
          candidateCovers.push([])
          candidateOf.set(cell * types + type, candidate)
        }
        candidateCovers[candidate].push(requirement)
        options.push(candidate)
      }
      requirementOptions.push(options)
    }
  }

  // Gom yêu cầu thành cụm: hai yêu cầu cùng cụm khi có ứng viên nằm chung một ô.
  const parent = Int32Array.from(requirementOptions.keys())
  const root = (r: number): number => {
    let x = r
    while (parent[x] !== x) {
      parent[x] = parent[parent[x]]
      x = parent[x]
    }
    return x
  }
  const firstAtCell = new Map<number, number>()
  for (let c = 0; c < candidateCell.length; c++) {
    for (const r of candidateCovers[c]) {
      let first = firstAtCell.get(candidateCell[c])
      if (first === undefined) {
        first = r
        firstAtCell.set(candidateCell[c], r)
      }
      parent[root(r)] = root(first)
    }
  }
  const clusters = new Map<number, number[]>()
  for (let r = 0; r < requirementOptions.length; r++) {
    const key = root(r)
    const list = clusters.get(key)
    if (list === undefined) clusters.set(key, [r])
    else list.push(r)
  }

  const existing = new Set<number>()
  for (const c of layout.centers) {
    const candidate = candidateOf.get(cellOf(c.x, c.y) * types + c.type)
    if (candidate !== undefined) existing.add(candidate)
  }
  const chosen: number[] = []
  for (const requirements of clusters.values()) {
    const localRequirement = new Map<number, number>()
    requirements.forEach((r, i) => localRequirement.set(r, i))
    const candidates = [...new Set(requirements.flatMap((r) => requirementOptions[r]))]
    const localCandidate = new Map<number, number>()
    candidates.forEach((c, i) => localCandidate.set(c, i))
    const localCell = new Map<number, number>()
    const cellIndex = Int32Array.from(candidates, (c) => {
      const cell = candidateCell[c]
      let index = localCell.get(cell)
      if (index === undefined) {
        index = localCell.size
        localCell.set(cell, index)
      }
      return index
    })
    const search = new CoverSearch(
      candidates.map((c) => Int32Array.from(candidateCovers[c], (r) => localRequirement.get(r)!)),
      requirements.map((r) => Int32Array.from(requirementOptions[r], (c) => localCandidate.get(c)!)),
      cellIndex,
      localCell.size,
      Int32Array.from(candidates.keys()).filter((i) => existing.has(candidates[i])),
      nodeLimit,
    )
    for (const c of search.run()) chosen.push(candidates[c])
  }
  const centers = chosen
    .map((c) => ({ x: candidateCell[c] % GRID_WIDTH, y: Math.floor(candidateCell[c] / GRID_WIDTH), type: candidateType[c] }))
    .sort((a, b) => a.y - b.y || a.x - b.x)
  return { pieces: layout.pieces, centers }
}

// Nhánh cận cho một cụm. covers: ứng viên -> các yêu cầu nó đáp ứng; options: yêu cầu -> các ứng viên đáp ứng nó;
// cellIndex: ô của mỗi ứng viên. initial phải đáp ứng đủ mọi yêu cầu.
class CoverSearch {
  private best: Int32Array
  private readonly coverCount: Int32Array
  private uncovered: number
  private readonly cellUsed: Uint8Array
  private readonly chosen: Int32Array
  private readonly mark: Int32Array
  private stamp = 0
  private nodes = 0
  private readonly byFewestOptions: Int32Array
  private readonly covers: Int32Array[]
  private readonly options: Int32Array[]
  private readonly cellIndex: Int32Array
  private readonly nodeLimit: number

  constructor(covers: Int32Array[], options: Int32Array[], cellIndex: Int32Array, cells: number, initial: Int32Array, nodeLimit: number) {
    this.covers = covers
    this.options = options
    this.cellIndex = cellIndex
    this.nodeLimit = nodeLimit
    this.best = initial
    this.coverCount = new Int32Array(options.length)
    this.uncovered = options.length
    this.cellUsed = new Uint8Array(cells)
    this.chosen = new Int32Array(options.length)
    this.mark = new Int32Array(covers.length)
    this.byFewestOptions = Int32Array.from([...options.keys()].sort((a, b) => options[a].length - options[b].length))
  }

  run(): Int32Array {
    this.search(0)
    return this.best
  }

  private available(c: number): boolean {
    return this.cellUsed[this.cellIndex[c]] === 0
  }

  // Cận dưới cho số center còn phải đặt: đếm các yêu cầu chưa đáp ứng mà tập ứng viên còn dùng được của chúng đôi
  // một rời nhau.
  private lowerBound(): number {
    this.stamp++
    let bound = 0
    for (const r of this.byFewestOptions) {
      if (this.coverCount[r] > 0) continue
      if (this.options[r].some((c) => this.available(c) && this.mark[c] === this.stamp)) continue
      bound++
      for (const c of this.options[r]) this.mark[c] = this.stamp
    }
    return bound
  }

  private choose(c: number) {
    this.cellUsed[this.cellIndex[c]] = 1
    for (const r of this.covers[c]) if (this.coverCount[r]++ === 0) this.uncovered--
  }

  private unchoose(c: number) {
    this.cellUsed[this.cellIndex[c]] = 0
    for (const r of this.covers[c]) if (--this.coverCount[r] === 0) this.uncovered++
  }

  private search(depth: number) {
    this.nodes++
    if (this.uncovered === 0) {
      if (depth < this.best.length) this.best = this.chosen.slice(0, depth)
      return
    }
    if (depth + this.lowerBound() >= this.best.length) return
    // Rẽ nhánh theo yêu cầu chưa đáp ứng còn ít ứng viên dùng được nhất.
    let pick = -1
    let fewest = Infinity
    for (let r = 0; r < this.options.length; r++) {
      if (this.coverCount[r] > 0) continue
      let count = 0
      for (const c of this.options[r]) if (this.available(c)) count++
      if (count < fewest) {
        fewest = count
        pick = r
      }
    }
    if (fewest === 0) return
    const gainOf = (c: number) => {
      let gain = 0
      for (const r of this.covers[c]) if (this.coverCount[r] === 0) gain++
      return gain
    }
    const branches = [...this.options[pick]].filter((c) => this.available(c))
    const gains = new Map(branches.map((c) => [c, gainOf(c)]))
    branches.sort((a, b) => gains.get(b)! - gains.get(a)!)
    for (const c of branches) {
      if (this.nodes >= this.nodeLimit) return
      this.choose(c)
      this.chosen[depth] = c
      this.search(depth + 1)
      this.unchoose(c)
    }
  }
}
