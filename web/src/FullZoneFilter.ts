// Bản TS của src/experiments/kotlin/ra3/FullZoneFilter.kt: điều kiện cần cho cấu hình mà các vùng amp phải đầy. Mỗi tổ hợp
// mẫu (tập ô không phải refiner của từng vùng đầy) cho một cận dưới lãng phí; cách đặt amp qua bộ lọc khi cận nhỏ nhất
// không lớn hơn wasteBudget. Lập luận ghi ở FullZoneFilter.kt.
import type { AmpSpot } from './AmpConfigs.ts'

// Lớn hơn mọi giới hạn lãng phí (đơn vị 1/6) có thể gặp.
const INF = 1_000_000
const INT_MAX = 0x7fffffff
const SIDES = [
  [1, 0],
  [-1, 0],
  [0, 1],
  [0, -1],
]

const inZone = (dx: number, dy: number, radius: number) => {
  const d = Math.abs(dx) + Math.abs(dy)
  return d >= 1 && d <= radius
}

// Mẫu của vùng bán kính radius chứa đúng cap refiner: mọi tập độ lệch [dx, dy] không phải refiner, không gồm ô amp, có
// (số ô) - cap phần tử, sao cho ô còn lại nào cũng kề một ô trong tập hoặc kề ô ngoài vùng.
export function fullZonePatterns(radius: number, cap: number): [number, number][][] {
  const cells: [number, number][] = []
  for (let dx = -radius; dx <= radius; dx++) for (let dy = -radius; dy <= radius; dy++) if (inZone(dx, dy, radius)) cells.push([dx, dy])
  const free = cells.length - cap
  const result: [number, number][][] = []
  const pick = new Int32Array(free)
  const valid = (): boolean => {
    const non = new Set(Array.from(pick, (i) => `${cells[i][0]},${cells[i][1]}`))
    for (const [cx, cy] of cells) {
      if (non.has(`${cx},${cy}`)) continue
      const ok = SIDES.some(([ox, oy]) => non.has(`${cx + ox},${cy + oy}`) || Math.abs(cx + ox) + Math.abs(cy + oy) > radius)
      if (!ok) return false
    }
    return true
  }
  const rec = (i: number, start: number) => {
    if (i === free) {
      if (valid()) result.push(Array.from(pick, (s) => cells[s]))
      return
    }
    for (let s = start; s < cells.length; s++) {
      pick[i] = s
      rec(i + 1, s + 1)
    }
  }
  rec(0, 0)
  return result
}

interface Pattern {
  cells: [number, number][]
  keys: Set<string>
}

export class FullZoneFilter {
  // Mẫu của từng bán kính.
  private readonly patterns = new Map<number, Pattern[]>()

  bestBound = INT_MAX

  // Lưới cục bộ của lần passes đang chạy, dùng lại giữa các lần gọi: ô (x, y) có chỉ số cell(x, y).
  private gridX = 0
  private gridY = 0
  private gridW = 0
  private amp = new Uint8Array(0)
  private maybe = new Uint8Array(0)
  private inFull = new Uint8Array(0)
  private refiner = new Uint8Array(0)
  private second = new Int32Array(0)
  private third = new Int32Array(0)
  private readonly radii: number[]
  private readonly needTwoOrMore: number
  private readonly needThree: number
  private readonly wasteBudget: number
  private readonly full: boolean[] | null

  // capacity: bán kính -> sức chứa; full[t] cho biết loại amp t phải đầy (null: mọi loại).
  constructor(
    radii: number[],
    capacity: Map<number, number>,
    needTwoOrMore: number,
    needThree: number,
    wasteBudget: number,
    full: boolean[] | null = null,
  ) {
    this.radii = radii
    this.needTwoOrMore = needTwoOrMore
    this.needThree = needThree
    this.wasteBudget = wasteBudget
    this.full = full
    for (const [r, cap] of capacity) {
      this.patterns.set(
        r,
        fullZonePatterns(r, cap).map((cells) => ({ cells, keys: new Set(cells.map(([dx, dy]) => `${dx},${dy}`)) })),
      )
    }
  }

  private isFull(type: number): boolean {
    return this.full === null || this.full[type]
  }

  patternCount(radius: number): number {
    return this.patterns.get(radius)!.length
  }

  // Cận dưới lãng phí nhỏ nhất (đơn vị 1/6) qua mọi tổ hợp mẫu; qua khi không lớn hơn budget.
  passes(spots: AmpSpot[]): boolean {
    this.bestBound = INT_MAX
    // Vùng không phải đầy chỉ có một "mẫu" rỗng, không dùng tới. Vùng đầy chỉ giữ mẫu có mọi ô bắt buộc không phải
    // refiner trong số ô không phải refiner của mẫu; vùng nào không còn mẫu thì cách đặt không hợp.
    const choices: (Pattern | null)[][] = spots.map((s) => {
      if (!this.isFull(s.type)) return [null]
      const forced = this.forcedNonRefiner(spots, s)
      return this.patterns.get(this.radii[s.type])!.filter((p) => forced.every((key) => p.keys.has(key)))
    })
    if (choices.some((c) => c.length === 0)) return false

    // Lưới cục bộ phủ mọi vùng cùng 2 vòng ô quanh vùng.
    let minX = Infinity
    let maxX = -Infinity
    let minY = Infinity
    let maxY = -Infinity
    for (const s of spots) {
      const r = this.radii[s.type] + 2
      minX = Math.min(minX, s.x - r)
      maxX = Math.max(maxX, s.x + r)
      minY = Math.min(minY, s.y - r)
      maxY = Math.max(maxY, s.y + r)
    }
    this.gridX = minX
    this.gridY = minY
    this.gridW = maxX - minX + 1
    const size = this.gridW * (maxY - minY + 1)
    if (this.amp.length < size) {
      this.amp = new Uint8Array(size)
      this.maybe = new Uint8Array(size)
      this.refiner = new Uint8Array(size)
      this.inFull = new Uint8Array(size)
    } else {
      this.amp.fill(0, 0, size)
      this.maybe.fill(0, 0, size)
      this.inFull.fill(0, 0, size)
    }
    for (const s of spots) this.amp[this.cell(s.x, s.y)] = 1
    for (const s of spots) if (this.isFull(s.type)) this.forZone(s, (c) => (this.inFull[c] = 1))
    // Ô có thể là refiner của vùng không phải đầy: không có amp và không thuộc vùng đầy nào.
    for (const s of spots) {
      if (!this.isFull(s.type)) this.forZone(s, (c) => {
        if (!this.amp[c] && !this.inFull[c]) this.maybe[c] = 1
      })
    }

    // Chỉ số các ô refiner của từng mẫu còn lại ở từng vùng đầy.
    const cells: Int32Array[][] = spots.map((s, i) => {
      if (!this.isFull(s.type)) return [new Int32Array(0)]
      const r = this.radii[s.type]
      return choices[i].map((pattern) => {
        const list: number[] = []
        for (let dx = -r; dx <= r; dx++) {
          for (let dy = -r; dy <= r; dy++) {
            if (!inZone(dx, dy, r) || pattern!.keys.has(`${dx},${dy}`)) continue
            list.push(this.cell(s.x + dx, s.y + dy))
          }
        }
        return Int32Array.from(list)
      })
    })
    const refinerCount = cells.reduce((sum, c) => sum + c[0].length, 0)
    if (this.second.length < refinerCount) {
      this.second = new Int32Array(refinerCount)
      this.third = new Int32Array(refinerCount)
    }

    const index = new Int32Array(spots.length)
    while (true) {
      const bound = this.boundFor(cells, index)
      if (bound < this.bestBound) this.bestBound = bound
      if (this.bestBound <= 6 * this.wasteBudget) return true
      let k = 0
      while (k < spots.length) {
        index[k]++
        if (index[k] < choices[k].length) break
        index[k] = 0
        k++
      }
      if (k === spots.length) return false
    }
  }

  // Khoá "dx,dy" các ô trong vùng của amp s chắc chắn không phải refiner: ô có amp khác, và ô nằm trong vùng đầy khác.
  private forcedNonRefiner(spots: AmpSpot[], s: AmpSpot): string[] {
    const r = this.radii[s.type]
    const forced: string[] = []
    for (let dx = -r; dx <= r; dx++) {
      for (let dy = -r; dy <= r; dy++) {
        if (!inZone(dx, dy, r)) continue
        const x = s.x + dx
        const y = s.y + dy
        for (const o of spots) {
          if (o === s) continue
          const d = Math.abs(o.x - x) + Math.abs(o.y - y)
          if (d === 0 || (this.isFull(o.type) && d <= this.radii[o.type])) {
            forced.push(`${dx},${dy}`)
            break
          }
        }
      }
    }
    return forced
  }

  private cell(x: number, y: number): number {
    return (y - this.gridY) * this.gridW + (x - this.gridX)
  }

  private forZone(s: AmpSpot, action: (c: number) => void) {
    const r = this.radii[s.type]
    for (let dx = -r; dx <= r; dx++) for (let dy = -r; dy <= r; dy++) if (inZone(dx, dy, r)) action(this.cell(s.x + dx, s.y + dy))
  }

  // Phần gánh của một center ở ô c, đơn vị 1/6; INF nếu c không đặt được center.
  private share(c: number): number {
    const { refiner, maybe, amp, gridW } = this
    if (refiner[c] || amp[c]) return INF
    let adjacent = 0
    if (refiner[c + 1] || maybe[c + 1]) adjacent++
    if (refiner[c - 1] || maybe[c - 1]) adjacent++
    if (refiner[c + gridW] || maybe[c + gridW]) adjacent++
    if (refiner[c - gridW] || maybe[c - gridW]) adjacent++
    switch (4 - adjacent) {
      case 0:
        return 0
      case 1:
        return 2
      case 2:
        return 6
      case 3:
        return 18
      default:
        return INF
    }
  }

  // Cận dưới lãng phí với mẫu index[i] ở vùng i.
  private boundFor(cells: Int32Array[][], index: Int32Array): number {
    const { refiner, second, third, gridW } = this
    for (let i = 0; i < cells.length; i++) for (const c of cells[i][index[i]]) refiner[c] = 1
    let total = 0
    let n = 0
    const s = new Int32Array(4)
    for (let i = 0; i < cells.length; i++) {
      for (const x of cells[i][index[i]]) {
        s[0] = this.share(x + 1)
        s[1] = this.share(x - 1)
        s[2] = this.share(x + gridW)
        s[3] = this.share(x - gridW)
        s.sort()
        total += s[0]
        second[n] = s[1]
        third[n] = s[2]
        n++
      }
    }
    for (let i = 0; i < cells.length; i++) for (const c of cells[i][index[i]]) refiner[c] = 0
    second.subarray(0, n).sort()
    third.subarray(0, n).sort()
    for (let i = 0; i < Math.min(this.needTwoOrMore, n); i++) total += second[i]
    for (let i = 0; i < Math.min(this.needThree, n); i++) total += third[i]
    return total >= INF ? INT_MAX : total
  }
}
