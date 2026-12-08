// Bản TS của src/experiments/kotlin/ra3/ZonePack.kt: cận trên "sức chứa vùng" và bước dựng bố cục bằng cách xếp các vùng amp
// rời nhau. Lập luận ghi ở đầu ZonePack.kt và trong docs/bounds.md, docs/search.md; comment ở đây chỉ tóm tắt.
import { popcount } from './Anneal.ts'
import { BUILDING_BY_ID, GRID_HEIGHT, GRID_WIDTH, baseEnergyOf, isOpen, type Board, type Layout, type Piece, type PlacedCenter, type PlacedPiece } from './Model.ts'

const STEPS = [
  [1, 0],
  [-1, 0],
  [0, 1],
  [0, -1],
]

// Số bit 1 của một số nguyên 32 bit.
function bitCount(x: number): number {
  x = x - ((x >>> 1) & 0x55555555)
  x = (x & 0x33333333) + ((x >>> 2) & 0x33333333)
  return (Math.imul((x + (x >>> 4)) & 0x0f0f0f0f, 0x01010101) >>> 24)
}

function cached<T>(cache: Map<number, T>, key: number, compute: (key: number) => T): T {
  let value = cache.get(key)
  if (value === undefined) {
    value = compute(key)
    cache.set(key, value)
  }
  return value
}

const capacityCache = new Map<number, number>()

// Số refiner tối đa trong vùng bán kính radius, khi vành ngoài toàn center và mỗi refiner chỉ cần một center kề.
// Ô của amp ở giữa không phải center.
export function zoneCapacity(radius: number): number {
  return cached(capacityCache, radius, computeCapacity)
}

function computeCapacity(radius: number): number {
  const xs: number[] = []
  const ys: number[] = []
  for (let y = -radius; y <= radius; y++) {
    for (let x = -radius; x <= radius; x++) {
      const d = Math.abs(x) + Math.abs(y)
      if (d >= 1 && d <= radius) {
        xs.push(x)
        ys.push(y)
      }
    }
  }
  const n = xs.length
  const index = new Map(xs.map((x, i) => [`${x},${ys[i]}`, i]))
  const touchesRing = new Array<boolean>(n).fill(false)
  const neighbors = xs.map((_, i) =>
    STEPS.flatMap(([dx, dy]) => {
      const x = xs[i] + dx
      const y = ys[i] + dy
      if (Math.abs(x) + Math.abs(y) === radius + 1) touchesRing[i] = true
      const j = index.get(`${x},${y}`)
      return j === undefined ? [] : [j]
    }),
  )
  const role = new Array<number>(n).fill(0) // 0 chưa quyết, 1 refiner, 2 center
  let best = 0

  const ok = (c: number): boolean => {
    if (role[c] !== 1 || touchesRing[c]) return true
    for (const nb of neighbors[c]) if (role[nb] !== 1) return true
    return false
  }

  const search = (pos: number, count: number) => {
    if (count + n - pos <= best) return
    if (pos === n) {
      best = count
      return
    }
    for (let r = 1; r <= 2; r++) {
      role[pos] = r
      if (ok(pos) && neighbors[pos].every(ok)) search(pos + 1, r === 1 ? count + 1 : count)
    }
    role[pos] = 0
  }
  search(0, 0)
  return best
}

const degreeCache = new Map<number, number[][]>()

// most[b2][b3]: số ô refiner tối đa trong vùng bán kính radius, xét các tập center có ít nhất b2 ô kề từ 2 center trở
// lên và ít nhất b3 ô kề từ 3 center trở lên; -1 nếu không có. Vành ngoài tính là center, ô của amp thì không.
function degreeTable(radius: number): number[][] {
  return cached(degreeCache, radius, computeDegreeTable)
}

const DEGREE_TABLE_MAX_CELLS = 24

function computeDegreeTable(radius: number): number[][] {
  const shape = zoneShape(radius)
  const n = shape.n
  const nearMask = shape.zoneNeighbors.map((list) => list.reduce((m, j) => m | (1 << j), 0))
  const ringDegree = shape.ringNeighbors.map((list) => list.length)
  const most = Array.from({ length: n + 2 }, () => new Array<number>(n + 2).fill(-1))
  for (let centers = 0; centers < 1 << n; centers++) {
    let a1 = 0
    let a2 = 0
    let a3 = 0
    for (let j = 0; j < n; j++) {
      if ((centers >> j) & 1) continue
      const d = ringDegree[j] + bitCount(centers & nearMask[j])
      if (d >= 1) a1++
      if (d >= 2) a2++
      if (d >= 3) a3++
    }
    if (a1 > most[a2][a3]) most[a2][a3] = a1
  }
  for (let b2 = n; b2 >= 0; b2--) for (let b3 = n; b3 >= 0; b3--) most[b2][b3] = Math.max(most[b2][b3], most[b2 + 1][b3], most[b2][b3 + 1])
  return most
}

const BOUND_DP_LIMIT = 200_000_000

const prefixSums = (values: number[]): number[] => {
  const prefix = [0]
  for (const v of values) prefix.push(prefix[prefix.length - 1] + v)
  return prefix
}

const sum = (values: number[]): number => values.reduce((s, v) => s + v, 0)

// Cận trên của năng lượng, hoặc null nếu không áp dụng được (không có amp, hay có refiner không cần center). Duyệt amp
// theo hệ số giảm dần, mỗi amp lấy tiếp một đoạn đầu của phần còn lại trong mỗi nhóm số loại center, và quy hoạch động
// trên số refiner đã dùng của từng nhóm.
export function zoneCapacityBound(pieces: Piece[]): number | null {
  const amps = pieces.filter((p) => p.kind === 'amp' && p.value > 1).sort((a, b) => b.value - a.value)
  const refiners = pieces.filter((p) => p.kind === 'refiner')
  if (amps.length === 0 || refiners.some((r) => r.needMask === 0)) return null
  if (amps.some((a) => zoneShape(a.radius).n > DEGREE_TABLE_MAX_CELLS)) return countOnlyBound(amps, refiners)

  const groups = [1, 2, 3].map((c) => refiners.filter((r) => popcount(r.needMask) === c).map((r) => r.value).sort((a, b) => b - a))
  const prefix = groups.map(prefixSums)
  const totalCap = sum(amps.map((a) => zoneCapacity(a.radius)))
  const l1 = Math.min(groups[0].length, totalCap)
  const l2 = Math.min(groups[1].length, totalCap)
  const l3 = Math.min(groups[2].length, totalCap)
  const states = (l1 + 1) * (l2 + 1) * (l3 + 1)
  const work = states * sum(amps.map((a) => (zoneCapacity(a.radius) + 1) ** 2))
  if (work > BOUND_DP_LIMIT) return countOnlyBound(amps, refiners)

  const index = (u1: number, u2: number, u3: number) => (u1 * (l2 + 1) + u2) * (l3 + 1) + u3
  let dp = new Float64Array(states).fill(-Infinity)
  dp[0] = 0
  for (const amp of amps) {
    const most = degreeTable(amp.radius)
    const gain = amp.value - 1
    const next = new Float64Array(dp.length).fill(-Infinity)
    for (let u1 = 0; u1 <= l1; u1++) {
      for (let u2 = 0; u2 <= l2; u2++) {
        for (let u3 = 0; u3 <= l3; u3++) {
          const from = dp[index(u1, u2, u3)]
          if (from === -Infinity) continue
          for (let n3 = 0; n3 <= l3 - u3; n3++) {
            for (let n2 = 0; n2 <= l2 - u2; n2++) {
              if (n2 + n3 >= most.length) break
              const total = most[n2 + n3][n3]
              if (total < n2 + n3) break
              const n1 = Math.min(total - n2 - n3, l1 - u1)
              const value =
                from +
                gain *
                  (prefix[0][u1 + n1] - prefix[0][u1] + prefix[1][u2 + n2] - prefix[1][u2] + prefix[2][u3 + n3] - prefix[2][u3])
              const to = index(u1 + n1, u2 + n2, u3 + n3)
              if (value > next[to]) next[to] = value
            }
          }
        }
      }
    }
    dp = next
  }
  let best = -Infinity
  for (const v of dp) if (v > best) best = v
  return sum(refiners.map((r) => r.value)) + best
}

// Cận chỉ theo sức chứa vùng: refiner giá trị cao nhất vào amp hệ số cao nhất, mỗi amp nhận tối đa bằng sức chứa vùng.
function countOnlyBound(amps: Piece[], refiners: Piece[]): number {
  const values = refiners.map((r) => r.value).sort((a, b) => b - a)
  let bound = sum(values)
  let next = 0
  for (const amp of amps) {
    const take = Math.min(zoneCapacity(amp.radius), values.length - next)
    for (let i = next; i < next + take; i++) bound += values[i] * (amp.value - 1)
    next += take
  }
  return bound
}

// Phần bài toán mà mọi bố cục đạt cận sức chứa vùng phải chứa; ý nghĩa từng trường ghi ở CoveredAtBound trong
// ZonePack.kt.
export interface CoveredAtBound {
  energy: number
  refiners: Piece[]
  amps: Piece[]
  fullZones: boolean
  fullAmps: Piece[]
  fullTwo: number
  fullThree: number
}

function makeCovered(energy: number, refiners: Piece[], amps: Piece[], fullZones: boolean): CoveredAtBound {
  return {
    energy,
    refiners,
    amps,
    fullZones,
    fullAmps: fullZones ? amps : [],
    fullTwo: fullZones ? refiners.filter((r) => popcount(r.needMask) >= 2).length : 0,
    fullThree: fullZones ? refiners.filter((r) => popcount(r.needMask) === 3).length : 0,
  }
}

const groupBy = <T>(items: T[], key: (item: T) => string): T[][] => {
  const map = new Map<string, T[]>()
  for (const item of items) {
    const k = key(item)
    const list = map.get(k)
    if (list) list.push(item)
    else map.set(k, [item])
  }
  return [...map.values()]
}

// Null nếu không áp dụng được. Lập luận ghi ở coveredAtBound trong ZonePack.kt.
export function coveredAtBound(pieces: Piece[]): CoveredAtBound | null {
  const boosting = pieces.filter((p) => p.kind === 'amp' && p.value > 1)
  const refiners = pieces.filter((p) => p.kind === 'refiner')
  if (boosting.length === 0 || refiners.length === 0 || refiners.some((r) => r.needMask === 0)) return null
  const factor = Math.max(...boosting.map((a) => a.value))
  const amps = boosting.filter((a) => a.value === factor)

  const groups = [1, 2, 3].map((c) => refiners.filter((r) => popcount(r.needMask) === c).sort((a, b) => b.value - a.value))
  const prefix = groups.map((list) => prefixSums(list.map((r) => r.value)))
  const totalCap = sum(amps.map((a) => zoneCapacity(a.radius)))
  const l1 = Math.min(groups[0].length, totalCap)
  const l2 = Math.min(groups[1].length, totalCap)
  const l3 = Math.min(groups[2].length, totalCap)

  // reach[u2][u3]: số refiner cần một loại center được phủ nhiều nhất khi có u2, u3 refiner cần hai, ba loại được phủ;
  // -1 nếu không chia được.
  const grid = () => Array.from({ length: l2 + 1 }, () => new Array<number>(l3 + 1).fill(-1))
  let reach = grid()
  reach[0][0] = 0
  for (const amp of amps) {
    const cap = zoneCapacity(amp.radius)
    const table = zoneShape(amp.radius).n <= DEGREE_TABLE_MAX_CELLS ? degreeTable(amp.radius) : null
    // Như degreeTable; vùng quá lớn để duyệt tập center thì chỉ giới hạn theo sức chứa.
    const most = (b2: number, b3: number): number => {
      if (table === null) return b2 <= cap ? cap : -1
      return b2 < table.length ? table[b2][b3] : -1
    }
    const next = grid()
    for (let u2 = 0; u2 <= l2; u2++) {
      for (let u3 = 0; u3 <= l3; u3++) {
        const from = reach[u2][u3]
        if (from < 0) continue
        for (let n3 = 0; n3 <= l3 - u3; n3++) {
          for (let n2 = 0; n2 <= l2 - u2; n2++) {
            const total = most(n2 + n3, n3)
            if (total < n2 + n3) break
            const u1 = Math.min(l1, from + total - n2 - n3)
            if (u1 > next[u2 + n2][u3 + n3]) next[u2 + n2][u3 + n3] = u1
          }
        }
      }
    }
    reach = next
  }

  let best = -Infinity
  for (let u2 = 0; u2 <= l2; u2++) {
    for (let u3 = 0; u3 <= l3; u3++) {
      const m = reach[u2][u3]
      if (m >= 0) best = Math.max(best, prefix[0][m] + prefix[1][u2] + prefix[2][u3])
    }
  }
  const least = groups.map((g) => g.length)
  for (let u2 = 0; u2 <= l2; u2++) {
    for (let u3 = 0; u3 <= l3; u3++) {
      for (let u1 = 0; u1 <= reach[u2][u3]; u1++) {
        if (prefix[0][u1] + prefix[1][u2] + prefix[2][u3] < best - COVERED_EPS) continue
        least[0] = Math.min(least[0], u1)
        least[1] = Math.min(least[1], u2)
        least[2] = Math.min(least[2], u3)
      }
    }
  }
  if (amps.length < boosting.length && [0, 1, 2].some((g) => least[g] < groups[g].length)) return coveredByRemoval(pieces, boosting)

  const covered: Piece[] = []
  for (let g = 0; g < 3; g++) {
    const k = least[g]
    if (k === 0) continue
    const cut = groups[g][k - 1].value
    const above = groups[g].filter((r) => r.value > cut)
    covered.push(...above)
    const tied = groups[g].filter((r) => r.value === cut)
    for (const same of groupBy(tied, (r) => `${r.id}@${r.level}`)) {
      const sure = k - above.length - (tied.length - same.length)
      if (sure > 0) covered.push(...same.slice(0, sure))
    }
  }
  return makeCovered(baseEnergyOf(pieces) + (factor - 1) * best, covered, amps, covered.length === totalCap)
}

// Amp khác hệ số, energy dưới mức trần. Lập luận ghi ở coveredByRemoval trong ZonePack.kt.
function coveredByRemoval(pieces: Piece[], boosting: Piece[]): CoveredAtBound | null {
  const bound = zoneCapacityBound(pieces)
  if (bound === null) return null
  const refiners = pieces.filter((p) => p.kind === 'refiner')
  const covered: Piece[] = []
  for (const same of groupBy(refiners, (r) => `${r.id}@${r.level}`)) {
    const without = zoneCapacityBound(pieces.filter((p) => p !== same[0]))
    if (without === null) continue
    if (without + same[0].value < bound - COVERED_EPS) covered.push(...same)
  }

  const f1 = Math.max(...boosting.map((a) => a.value))
  const f2 = Math.max(...boosting.filter((a) => a.value < f1).map((a) => a.value))
  const top = boosting.filter((a) => a.value === f1)
  const capacity = sum(top.map((a) => zoneCapacity(a.radius)))
  const values = refiners.map((r) => r.value).sort((a, b) => b - a)
  const total = sum(values)
  const need = bound - total
  // Bài toán của sweep bỏ refiner ngoài covered, nên vùng chỉ còn đầy trong bài toán đó khi covered là mọi refiner.
  if (covered.length < refiners.length || capacity > values.length) return makeCovered(bound, covered, boosting, false)
  const shortTop = sum(values.slice(0, capacity - 1))
  if ((f1 - 1) * shortTop + (f2 - 1) * (total - shortTop) >= need - COVERED_EPS) return makeCovered(bound, covered, boosting, false)

  const least = (need - (f2 - 1) * total) / (f1 - f2)
  const fewest = (inGroup: (p: Piece) => boolean): number => {
    const group = refiners.filter(inGroup).map((r) => r.value).sort((a, b) => b - a)
    const rest = refiners.filter((r) => !inGroup(r)).map((r) => r.value).sort((a, b) => b - a)
    for (let t = 0; t <= Math.min(capacity, group.length); t++) {
      if (capacity - t > rest.length) continue
      if (sum(group.slice(0, t)) + sum(rest.slice(0, capacity - t)) >= least - COVERED_EPS) return t
    }
    return 0
  }
  return {
    ...makeCovered(bound, covered, boosting, false),
    fullAmps: top,
    fullTwo: fewest((p) => popcount(p.needMask) >= 2),
    fullThree: fewest((p) => popcount(p.needMask) === 3),
  }
}

const COVERED_EPS = 1e-6

interface PackType {
  id: string
  level: number
  value: number
  need: number
  needCount: number
}

// Vùng của một amp đặt ở (ax, ay) cùng vành ngoài: hình thoi bán kính radius + 1.
interface ZoneBox {
  amp: Piece
  ax: number
  ay: number
}

// Đặt hình thoi vùng cùng vành ngoài của từng amp (bán kính lớn trước) vào chỗ đầu tiên theo thứ tự hàng rồi cột mà
// mọi ô của hình thoi đều đặt được và chưa thuộc hình thoi nào khác. Đánh dấu ô đã dùng vào taken; null nếu không
// đặt đủ.
function placeBoxes(amps: Piece[], board: Board, taken: Uint8Array): ZoneBox[] | null {
  const boxes: ZoneBox[] = []
  for (const amp of [...amps].sort((a, b) => b.radius - a.radius)) {
    const reach = amp.radius + 1
    const fits = (ax: number, ay: number): boolean => {
      for (let dy = -reach; dy <= reach; dy++) {
        for (let dx = -reach; dx <= reach; dx++) {
          if (Math.abs(dx) + Math.abs(dy) > reach) continue
          const x = ax + dx
          const y = ay + dy
          if (!isOpen(board, x, y) || taken[y * GRID_WIDTH + x]) return false
        }
      }
      return true
    }
    let box: ZoneBox | null = null
    for (let ay = 0; ay < GRID_HEIGHT && box === null; ay++) {
      for (let ax = 0; ax < GRID_WIDTH; ax++) {
        if (fits(ax, ay)) {
          box = { amp, ax, ay }
          break
        }
      }
    }
    if (box === null) return null
    for (let dy = -reach; dy <= reach; dy++) {
      for (let dx = -reach; dx <= reach; dx++) if (Math.abs(dx) + Math.abs(dy) <= reach) taken[(box.ay + dy) * GRID_WIDTH + box.ax + dx] = 1
    }
    boxes.push(box)
  }
  return boxes
}

// Ném ra để thoát quay lui khi hết giới hạn số nút hay khi đã tìm thấy cách xếp; không phải Error để khỏi tốn công
// ghi stack.
class PackStop {}

const UNDECIDED = -2
const CENTER = -1
const COLORING_LIMIT = 100_000

// Xếp refiner vào các vùng cùng hệ số bằng quay lui. Mỗi ô trong vùng nhận một loại refiner hoặc làm center; ô ở vành
// ngoài luôn là center. Loại của từng center không chọn lúc quay lui: mỗi bước chỉ thu hẹp tập loại còn dùng được của
// các center (dom) theo những gì refiner kề cần, tới lá mới chọn hẳn.
class GroupSearch {
  readonly gx: number[] = []
  readonly gy: number[] = []
  private readonly inZone: boolean[] = []
  private readonly zoneOf: number[] = []
  private readonly neighbors: number[][]
  private readonly order: number[] // các ô trong vùng, theo thứ tự quay lui
  private readonly caps: number[]
  private readonly capAfter: number[]
  private readonly restInZone: number[] // số ô trong vùng từ vị trí pos tới hết vùng đó
  readonly n: number
  private readonly role: Int32Array // UNDECIDED, CENTER hoặc chỉ số loại refiner
  private readonly dom: Int32Array
  private readonly placed: Int32Array
  private nodes = 0
  private best = 0
  private stopAtFirst = false
  solution: [Int32Array, Int32Array] | null = null // (role, loại center hoặc -1)
  private readonly types: PackType[]
  private readonly left: number[]
  private readonly nodeLimit: number
  private readonly checkpoint: () => void

  constructor(boxes: ZoneBox[], types: PackType[], left: number[], nodeLimit: number, checkpoint: () => void) {
    this.types = types
    this.left = left
    this.nodeLimit = nodeLimit
    this.checkpoint = checkpoint
    boxes.forEach((box, z) => {
      const r = box.amp.radius
      for (let dy = -r - 1; dy <= r + 1; dy++) {
        for (let dx = -r - 1; dx <= r + 1; dx++) {
          const d = Math.abs(dx) + Math.abs(dy)
          if (d === 0 || d > r + 1) continue
          this.gx.push(box.ax + dx)
          this.gy.push(box.ay + dy)
          this.inZone.push(d <= r)
          this.zoneOf.push(z)
        }
      }
    })
    this.n = this.gx.length
    const index = new Map(this.gx.map((x, i) => [`${x},${this.gy[i]}`, i]))
    this.neighbors = this.gx.map((x, i) =>
      STEPS.flatMap(([dx, dy]) => {
        const j = index.get(`${x + dx},${this.gy[i] + dy}`)
        return j === undefined ? [] : [j]
      }),
    )
    this.order = this.inZone.flatMap((inside, i) => (inside ? [i] : []))
    this.caps = boxes.map((b) => zoneCapacity(b.amp.radius))
    this.capAfter = new Array<number>(boxes.length).fill(0)
    for (let z = boxes.length - 2; z >= 0; z--) this.capAfter[z] = this.capAfter[z + 1] + this.caps[z + 1]
    this.restInZone = new Array<number>(this.order.length + 1).fill(0)
    for (let i = this.order.length - 1; i >= 0; i--) {
      const sameZoneNext = i + 1 < this.order.length && this.zoneOf[this.order[i + 1]] === this.zoneOf[this.order[i]]
      this.restInZone[i] = (sameZoneNext ? this.restInZone[i + 1] : 0) + 1
    }
    this.role = Int32Array.from(this.inZone, (inside) => (inside ? UNDECIDED : CENTER))
    this.dom = new Int32Array(this.n)
    this.placed = new Int32Array(boxes.length)
  }

  // Năng lượng gốc lớn nhất còn có thể thêm từ vị trí pos trở đi.
  private optimistic(pos: number): number {
    if (pos === this.order.length) return 0
    const z = this.zoneOf[this.order[pos]]
    let slots = Math.min(this.caps[z] - this.placed[z], this.restInZone[pos]) + this.capAfter[z]
    let total = 0
    for (let k = 0; k < this.types.length && slots > 0; k++) {
      const take = Math.min(slots, this.left[k])
      total += take * this.types[k].value
      slots -= take
    }
    return total
  }

  // Tính lại dom của mọi center; trả về false khi có mâu thuẫn (xem propagate trong ZonePack.kt).
  private propagate(): boolean {
    const { role, dom, neighbors, types } = this
    for (let c = 0; c < this.n; c++) dom[c] = role[c] === CENTER ? 7 : 0
    let changed = true
    while (changed) {
      changed = false
      for (let c = 0; c < this.n; c++) {
        const k = role[c]
        if (k < 0) continue
        const need = types[k].need
        let open = 0
        let centers = 0
        for (const nb of neighbors[c]) {
          if (role[nb] === UNDECIDED) open++
          else if (role[nb] === CENTER) centers++
        }
        if (types[k].needCount > open + centers) return false
        for (let t = 0; t < 3; t++) {
          const bit = 1 << t
          if ((need & bit) === 0) continue
          let providers = open
          let only = -1
          for (const nb of neighbors[c]) {
            if (role[nb] === CENTER && (dom[nb] & bit) !== 0) {
              providers++
              only = nb
            }
          }
          if (providers === 0) return false
          if (providers === 1 && only >= 0 && dom[only] !== bit) {
            dom[only] = bit
            changed = true
          }
        }
      }
    }
    return true
  }

  // Chọn hẳn loại cho các center kề refiner; null nếu không chọn được.
  private colorAll(): Int32Array | null {
    const { role, dom, neighbors, types } = this
    const color = new Int32Array(this.n).fill(-1)
    const list: number[] = []
    for (let c = 0; c < this.n; c++) if (role[c] === CENTER && neighbors[c].some((nb) => role[nb] >= 0)) list.push(c)
    let steps = 0

    const satisfied = (r: number): boolean => {
      let have = 0
      for (const nb of neighbors[r]) {
        if (role[nb] !== CENTER) continue
        if (color[nb] < 0) return true
        have |= 1 << color[nb]
      }
      return (types[role[r]].need & ~have) === 0
    }

    const assign = (i: number): boolean => {
      if (i === list.length) return true
      if (++steps > COLORING_LIMIT) return false
      this.tick()
      const c = list[i]
      for (let t = 0; t < 3; t++) {
        if ((dom[c] & (1 << t)) === 0) continue
        color[c] = t
        if (neighbors[c].every((nb) => role[nb] < 0 || satisfied(nb)) && assign(i + 1)) return true
      }
      color[c] = -1
      return false
    }
    return assign(0) ? color : null
  }

  // Đếm một nút; bước chọn loại center ở lá cũng tính vào giới hạn số nút.
  private tick() {
    if ((++this.nodes & 4095) === 0) {
      this.checkpoint()
      if (this.nodes > this.nodeLimit) throw new PackStop()
    }
  }

  private search(pos: number, value: number) {
    this.tick()
    if (value + this.optimistic(pos) <= this.best + 1e-9) return
    if (pos === this.order.length) {
      const color = this.colorAll()
      if (color === null) return
      this.best = value
      this.solution = [this.role.slice(), color]
      if (this.stopAtFirst) throw new PackStop()
      return
    }
    const { role, left, placed, types } = this
    const c = this.order[pos]
    const z = this.zoneOf[c]
    if (placed[z] < this.caps[z]) {
      for (let k = 0; k < types.length; k++) {
        if (left[k] === 0 || types[k].needCount > this.neighbors[c].length) continue
        role[c] = k
        left[k]--
        placed[z]++
        if (this.propagate()) this.search(pos + 1, value + types[k].value)
        role[c] = UNDECIDED
        left[k]++
        placed[z]--
      }
    }
    role[c] = CENTER
    if (this.propagate()) this.search(pos + 1, value)
    role[c] = UNDECIDED
  }

  // Trước hết tìm cách xếp chạm cận; không thấy thì lấy cách xếp tốt nhất tìm được trong giới hạn số nút. PackStop
  // thoát khỏi quay lui mà không hoàn tác, nên mỗi lần thử bắt đầu lại từ trạng thái sạch.
  run() {
    const target = this.optimistic(0)
    const leftAtStart = this.left.slice()
    for (const reach of [true, false]) {
      this.stopAtFirst = reach
      this.best = reach ? target - 1e-6 : -1
      this.nodes = 0
      try {
        this.search(0, 0)
      } catch (e) {
        if (!(e instanceof PackStop)) throw e
      }
      leftAtStart.forEach((v, k) => (this.left[k] = v))
      for (let c = 0; c < this.n; c++) this.role[c] = this.inZone[c] ? UNDECIDED : CENTER
      this.placed.fill(0)
      if (this.solution !== null) return
    }
  }
}

// Hình dạng vùng bán kính radius quanh amp ở (0, 0): các ô trong vùng, các ô vành ngoài, ô kề của từng ô trong vùng,
// và 7 phép đối xứng khác phép đồng nhất của lưới viết thành ánh xạ chỉ số ô.
interface ZoneShape {
  dx: number[]
  dy: number[]
  ringDx: number[]
  ringDy: number[]
  n: number
  zoneNeighbors: number[][]
  ringNeighbors: number[][]
  symmetries: Int32Array[]
}

function makeZoneShape(radius: number): ZoneShape {
  const cells: [number, number][] = []
  const ring: [number, number][] = []
  for (let y = -radius - 1; y <= radius + 1; y++) {
    for (let x = -radius - 1; x <= radius + 1; x++) {
      const d = Math.abs(x) + Math.abs(y)
      if (d >= 1 && d <= radius) cells.push([x, y])
      else if (d === radius + 1) ring.push([x, y])
    }
  }
  const n = cells.length
  const dx = cells.map((c) => c[0])
  const dy = cells.map((c) => c[1])
  const cellIndex = new Map(cells.map(([x, y], i) => [`${x},${y}`, i]))
  const ringIndex = new Map(ring.map(([x, y], i) => [`${x},${y}`, i]))
  const neighborsIn = (index: Map<string, number>) =>
    cells.map(([x, y]) =>
      STEPS.flatMap(([sx, sy]) => {
        const j = index.get(`${x + sx},${y + sy}`)
        return j === undefined ? [] : [j]
      }),
    )
  const symmetries = [1, 2, 3, 4, 5, 6, 7].map((t) =>
    Int32Array.from(cells, ([cx, cy]) => {
      let x = t & 1 ? -cx : cx
      let y = t & 2 ? -cy : cy
      if (t & 4) [x, y] = [y, x]
      return cellIndex.get(`${x},${y}`)!
    }),
  )
  return {
    dx,
    dy,
    ringDx: ring.map((c) => c[0]),
    ringDy: ring.map((c) => c[1]),
    n,
    zoneNeighbors: neighborsIn(cellIndex),
    ringNeighbors: neighborsIn(ringIndex),
    symmetries,
  }
}

const shapeCache = new Map<number, ZoneShape>()

function zoneShape(radius: number): ZoneShape {
  return cached(shapeCache, radius, makeZoneShape)
}

// Đếm nút cho bước xếp theo cách chia kho; quá giới hạn thì ném PackStop.
class NodeBudget {
  nodes = 0
  private readonly limit: number
  private readonly checkpoint: () => void

  constructor(limit: number, checkpoint: () => void) {
    this.limit = limit
    this.checkpoint = checkpoint
  }

  tick() {
    if ((++this.nodes & 4095) === 0) {
      this.checkpoint()
      if (this.nodes > this.limit) throw new PackStop()
    }
  }
}

// Cách xếp một vùng: mask nhu cầu center của refiner ở từng ô (0 nếu ô đó là center), loại center ở từng ô trong vùng
// và ở từng ô vành (-1 nếu center đó không kề refiner nào).
interface ZoneFill {
  cellNeed: Int32Array
  cellColor: Int32Array
  ringColor: Int32Array
}

// Xếp đúng want[m] refiner có mask nhu cầu m (m từ 1 tới 7) vào một vùng; mọi ô khác trong vùng và mọi ô vành là
// center. Duyệt các tập ô center đã gộp theo đối xứng; null nếu không xếp được.
function fillZone(shape: ZoneShape, want: number[], budget: NodeBudget): ZoneFill | null {
  const count = sum(want)
  const k = shape.n - count
  if (k < 0) return null
  const masks = [1, 2, 3, 4, 5, 6, 7].filter((m) => want[m] > 0)
  const subset = Int32Array.from({ length: k }, (_, i) => i)
  while (true) {
    budget.tick()
    if (isCanonical(shape, subset)) {
      const fill = tryCenters(shape, subset, want, masks, budget)
      if (fill !== null) return fill
    }
    let i = k - 1
    while (i >= 0 && subset[i] === shape.n - k + i) i--
    if (i < 0) return null
    subset[i]++
    for (let j = i + 1; j < k; j++) subset[j] = subset[j - 1] + 1
  }
}

// Tập ô (đã sắp tăng dần) có nhỏ nhất theo thứ tự từ điển trong các ảnh của nó qua phép đối xứng không.
function isCanonical(shape: ZoneShape, subset: Int32Array): boolean {
  const image = new Int32Array(subset.length)
  for (const map of shape.symmetries) {
    for (let j = 0; j < subset.length; j++) image[j] = map[subset[j]]
    image.sort()
    for (let j = 0; j < subset.length; j++) {
      if (image[j] !== subset[j]) {
        if (image[j] < subset[j]) return false
        break
      }
    }
  }
  return true
}

function tryCenters(shape: ZoneShape, subset: Int32Array, want: number[], masks: number[], budget: NodeBudget): ZoneFill | null {
  const ringSize = shape.ringDx.length
  // Center đánh số: ô vành 0 until ringSize, ô center trong vùng ringSize + vị trí trong subset.
  const centerOf = new Int32Array(shape.n).fill(-1)
  subset.forEach((c, j) => (centerOf[c] = ringSize + j))
  const cells: number[] = []
  for (let c = 0; c < shape.n; c++) if (centerOf[c] < 0) cells.push(c)
  const adjacent = cells.map((c) => [...shape.ringNeighbors[c], ...shape.zoneNeighbors[c].filter((nb) => centerOf[nb] >= 0).map((nb) => centerOf[nb])])
  if (adjacent.some((list) => list.length === 0)) return null
  const centerCount = ringSize + subset.length
  const degree = new Int32Array(centerCount)
  for (const list of adjacent) for (const g of list) degree[g]++
  const order = Array.from({ length: centerCount }, (_, g) => g)
    .filter((g) => degree[g] > 0)
    .sort((a, b) => degree[b] - degree[a])
  const color = new Int32Array(centerCount).fill(-1)
  const compatible = new Int32Array(cells.length)

  // Ô j nhận được mask m khi số loại m còn thiếu không vượt quá số center kề chưa chọn loại. Điều kiện Hall: với mọi
  // tập mask S, số ô nhận được ít nhất một mask trong S không nhỏ hơn số refiner của S.
  const hall = (): boolean => {
    for (let j = 0; j < cells.length; j++) {
      let known = 0
      let free = 0
      for (const g of adjacent[j]) {
        if (color[g] < 0) free++
        else known |= 1 << color[g]
      }
      let bits = 0
      for (let p = 0; p < masks.length; p++) if (bitCount(masks[p] & ~known) <= free) bits |= 1 << p
      compatible[j] = bits
    }
    for (let s = 1; s < 1 << masks.length; s++) {
      let need = 0
      for (let p = 0; p < masks.length; p++) if (s & (1 << p)) need += want[masks[p]]
      let ok = 0
      for (const bits of compatible) if (bits & s) ok++
      if (ok < need) return false
    }
    return true
  }

  const assign = (i: number): boolean => {
    budget.tick()
    if (i === order.length) return true
    const g = order[i]
    for (let c = 0; c < 3; c++) {
      color[g] = c
      if (hall() && assign(i + 1)) return true
    }
    color[g] = -1
    return false
  }

  if (!hall() || !assign(0)) return null

  // Ghép refiner vào ô bằng đường tăng; điều kiện Hall đã thoả nên luôn ghép đủ.
  const slots = masks.flatMap((m) => new Array<number>(want[m]).fill(m))
  const slotOfCell = new Int32Array(cells.length).fill(-1)
  const avail = adjacent.map((list) => list.reduce((a, g) => a | (1 << color[g]), 0))
  const augment = (s: number, seen: Uint8Array): boolean => {
    for (let j = 0; j < cells.length; j++) {
      if (seen[j] || (slots[s] & ~avail[j]) !== 0) continue
      seen[j] = 1
      if (slotOfCell[j] < 0 || augment(slotOfCell[j], seen)) {
        slotOfCell[j] = s
        return true
      }
    }
    return false
  }
  for (let s = 0; s < slots.length; s++) if (!augment(s, new Uint8Array(cells.length))) throw new Error('Hall thoả mà không ghép được')

  const cellNeed = new Int32Array(shape.n)
  const cellColor = new Int32Array(shape.n).fill(-1)
  cells.forEach((c, j) => {
    if (slotOfCell[j] >= 0) cellNeed[c] = slots[slotOfCell[j]]
  })
  subset.forEach((c) => (cellColor[c] = color[centerOf[c]]))
  return { cellNeed, cellColor, ringColor: color.slice(0, ringSize) }
}

// Xếp cho một nhóm amp cùng hệ số theo cách chia kho (xem splitPack trong ZonePack.kt). Trả về danh sách [x, y, k]:
// k >= 0 là refiner loại types[k], k < 0 là center loại -1 - k; null nếu không tìm ra. Hết giới hạn số nút thì ném
// PackStop.
function splitPack(zones: ZoneBox[], types: PackType[], left: number[], nodeLimit: number, checkpoint: () => void): number[][] | null {
  if (types.some((t) => t.need === 0)) return null
  const caps = zones.map((z) => zoneCapacity(z.amp.radius))
  const capsAfter = caps.map((_, i) => sum(caps.slice(i + 1)))
  const take = new Array<number>(types.length).fill(0)
  let slots = Math.min(sum(caps), sum(left))
  for (let k = 0; k < types.length; k++) {
    take[k] = Math.min(slots, left[k])
    slots -= take[k]
  }
  const want = new Array<number>(8).fill(0)
  for (let k = 0; k < types.length; k++) want[types[k].need] += take[k]

  const budget = new NodeBudget(nodeLimit, checkpoint)
  const memo = new Map<string, ZoneFill | null>()
  const chosen: ZoneFill[] = []

  // Các cách chia s refiner từ kho rem, cách gần với tỷ lệ của kho thử trước.
  const splits = (rem: number[], s: number): number[][] => {
    const masks = [1, 2, 3, 4, 5, 6, 7].filter((m) => rem[m] > 0)
    const total = sum(rem)
    const out: number[][] = []
    const v = new Array<number>(8).fill(0)
    const build = (p: number, rest: number) => {
      budget.tick()
      if (p === masks.length) {
        if (rest === 0) out.push(v.slice())
        return
      }
      const m = masks[p]
      for (let c = Math.min(rem[m], rest); c >= 0; c--) {
        v[m] = c
        build(p + 1, rest - c)
      }
      v[m] = 0
    }
    build(0, s)
    const distance = (u: number[]) => {
      let d = 0
      for (let m = 1; m <= 7; m++) d += Math.abs(u[m] - (rem[m] * s) / total)
      return d
    }
    return out.map((u) => ({ u, d: distance(u) })).sort((a, b) => a.d - b.d).map((e) => e.u)
  }

  const place = (i: number, rem: number[], remTotal: number, prevCount: number, prev: number[] | null): boolean => {
    if (i === zones.length) return remTotal === 0
    const radius = zones[i].amp.radius
    const sameAsPrev = i > 0 && zones[i - 1].amp.radius === radius
    for (let s = Math.min(caps[i], remTotal); s >= Math.max(0, remTotal - capsAfter[i]); s--) {
      // Hai vùng cùng bán kính đổi chỗ cho nhau được, nên chỉ xét (s, v) không lớn hơn của vùng trước.
      if (sameAsPrev && s > prevCount) continue
      for (const v of splits(rem, s)) {
        if (sameAsPrev && s === prevCount && compareVectors(v, prev!) > 0) continue
        const key = `${radius}:${v.join(',')}`
        let fill = memo.get(key)
        if (fill === undefined) {
          fill = fillZone(zoneShape(radius), v, budget)
          memo.set(key, fill)
        }
        if (fill === null) continue
        chosen[i] = fill
        if (place(i + 1, rem.map((r, m) => r - v[m]), remTotal - s, s, v)) return true
      }
    }
    return false
  }

  if (!place(0, want, sum(want), 0, null)) return null

  // Gán loại refiner cụ thể cho từng ô theo mask nhu cầu, lấy trong số đã chọn ở take.
  const out: number[][] = []
  zones.forEach((box, i) => {
    const shape = zoneShape(box.amp.radius)
    const fill = chosen[i]
    for (let c = 0; c < shape.n; c++) {
      const x = box.ax + shape.dx[c]
      const y = box.ay + shape.dy[c]
      if (fill.cellNeed[c] !== 0) {
        const k = types.findIndex((t, j) => t.need === fill.cellNeed[c] && take[j] > 0)
        take[k]--
        out.push([x, y, k])
      } else if (fill.cellColor[c] >= 0) {
        out.push([x, y, -1 - fill.cellColor[c]])
      }
    }
    for (let g = 0; g < shape.ringDx.length; g++) {
      if (fill.ringColor[g] >= 0) out.push([box.ax + shape.ringDx[g], box.ay + shape.ringDy[g], -1 - fill.ringColor[g]])
    }
  })
  return out
}

function compareVectors(a: number[], b: number[]): number {
  for (let i = 0; i < a.length; i++) if (a[i] !== b[i]) return a[i] - b[i]
  return 0
}

// Dựng một bố cục: các vùng amp đặt rời nhau, refiner còn lại đặt ra ngoài. Trả về null nếu không xếp vừa bản đồ. Mỗi
// nhóm amp cùng hệ số thử xếp theo cách chia kho trước; không chạm cận thì quay lui theo từng ô. nodeLimit giới hạn số
// nút cho mỗi nhóm, ở mỗi cách thử.
export function packZones(pieces: Piece[], board: Board, nodeLimit = 2_000_000, checkpoint: () => void = () => {}): Layout | null {
  const amps = pieces.filter((p) => p.kind === 'amp')
  if (amps.length === 0) return null
  const grouped = new Map<string, { type: PackType; count: number }>()
  for (const p of pieces.filter((p) => p.kind === 'refiner')) {
    const key = `${p.id}:${p.level}`
    const entry = grouped.get(key) ?? { type: { id: p.id, level: p.level, value: p.value, need: p.needMask, needCount: popcount(p.needMask) }, count: 0 }
    entry.count++
    grouped.set(key, entry)
  }
  const sorted = [...grouped.values()].sort((a, b) => b.type.value - a.type.value)
  const types = sorted.map((s) => s.type)
  const left = sorted.map((s) => s.count)
  const inBox = new Uint8Array(GRID_WIDTH * GRID_HEIGHT)
  const boxes = placeBoxes(amps, board, inBox)
  if (boxes === null) return null

  const width = GRID_WIDTH
  const pieceAt = new Map<number, PlacedPiece>()
  const centerAt = new Map<number, number>()
  for (const box of boxes) pieceAt.set(box.ay * width + box.ax, { x: box.ax, y: box.ay, id: box.amp.id, level: box.amp.level })

  const byFactor = new Map<number, ZoneBox[]>()
  for (const box of boxes) byFactor.set(box.amp.value, [...(byFactor.get(box.amp.value) ?? []), box])
  for (const factor of [...byFactor.keys()].sort((a, b) => b - a)) {
    if (factor <= 1) continue
    const group = [...byFactor.get(factor)!].sort((a, b) => a.amp.radius - b.amp.radius)
    let split: number[][] | null
    try {
      split = splitPack(group, types, left, nodeLimit, checkpoint)
    } catch (e) {
      if (!(e instanceof PackStop)) throw e
      split = null
    }
    if (split !== null) {
      for (const [x, y, k] of split) {
        if (k >= 0) {
          left[k]--
          pieceAt.set(y * width + x, { x, y, id: types[k].id, level: types[k].level })
        } else {
          centerAt.set(y * width + x, -1 - k)
        }
      }
      continue
    }
    const search = new GroupSearch(group, types, left, nodeLimit, checkpoint)
    search.run()
    if (search.solution === null) continue
    const [role, color] = search.solution
    for (let c = 0; c < search.n; c++) {
      const cell = search.gy[c] * width + search.gx[c]
      if (role[c] >= 0) {
        const type = types[role[c]]
        left[role[c]]--
        pieceAt.set(cell, { x: search.gx[c], y: search.gy[c], id: type.id, level: type.level })
      } else if (color[c] >= 0) {
        centerAt.set(cell, color[c])
      }
    }
  }

  // Refiner còn lại: đặt ngoài các vùng, ô đầu tiên theo thứ tự hàng rồi cột còn đủ chỗ cho center nó thiếu.
  const free = (x: number, y: number): boolean => {
    if (!isOpen(board, x, y)) return false
    const cell = y * width + x
    return !inBox[cell] && !pieceAt.has(cell) && !centerAt.has(cell)
  }
  const rest = types.flatMap((t, k) => new Array<PackType>(left[k]).fill(t)).sort((a, b) => b.needCount - a.needCount)
  for (const type of rest) {
    let done = false
    for (let y = 0; y < GRID_HEIGHT && !done; y++) {
      for (let x = 0; x < GRID_WIDTH; x++) {
        if (!free(x, y)) continue
        let have = 0
        const open: number[] = []
        for (const [dx, dy] of STEPS) {
          const nx = x + dx
          const ny = y + dy
          if (nx < 0 || ny < 0 || nx >= GRID_WIDTH || ny >= GRID_HEIGHT) continue
          const center = centerAt.get(ny * width + nx)
          if (center !== undefined) have |= 1 << center
          if (free(nx, ny)) open.push(ny * width + nx)
        }
        const missing = [0, 1, 2].filter((t) => (type.need & ~have & (1 << t)) !== 0)
        if (missing.length > open.length) continue
        pieceAt.set(y * width + x, { x, y, id: type.id, level: type.level })
        missing.forEach((t, i) => centerAt.set(open[i], t))
        done = true
        break
      }
    }
    if (!done) return null
  }

  // Bỏ center không kề refiner nào. Piece và center trả về theo thứ tự ô (hàng rồi cột), giống bản Kotlin: các bước
  // giảm center sau đó phụ thuộc thứ tự piece.
  const isRefiner = (cell: number) => {
    const p = pieceAt.get(cell)
    return p !== undefined && BUILDING_BY_ID.get(p.id)!.kind === 'refiner'
  }
  const byCell = <T,>(map: Map<number, T>) => [...map].sort((a, b) => a[0] - b[0])
  const centers: PlacedCenter[] = []
  for (const [cell, type] of byCell(centerAt)) {
    const x = cell % width
    const y = Math.floor(cell / width)
    const nextToRefiner = STEPS.some(([dx, dy]) => {
      const nx = x + dx
      const ny = y + dy
      return nx >= 0 && nx < GRID_WIDTH && ny >= 0 && ny < GRID_HEIGHT && isRefiner(ny * width + nx)
    })
    if (nextToRefiner) centers.push({ x, y, type })
  }
  return { pieces: byCell(pieceAt).map(([, piece]) => piece), centers }
}
