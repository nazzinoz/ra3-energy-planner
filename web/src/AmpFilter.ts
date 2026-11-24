// Bản TS của src/experiments/kotlin/ra3/AmpFilter.kt: điều kiện cần, tính nhanh, để một cách đặt amp có bố cục với mọi refiner
// nằm trong vùng amp và dùng không quá maxCenters center. Lập luận (ô dùng được, g(c), budget, ô G0, ô xấu) ghi ở
// AmpFilter.kt.
import type { AmpSpot } from './AmpConfigs.ts'

// Đủ chỗ cho các nhóm amp đặt cách nhau 100 ô theo trục x (AmpSweep.kt).
const SIZE = 640
const OFFSET = 100

export class AmpFilter {
  private readonly zone = new Uint8Array(SIZE * SIZE)
  private readonly amp = new Uint8Array(SIZE * SIZE)
  private readonly touched = new Int32Array(SIZE * SIZE)
  private readonly g = new Int32Array(SIZE * SIZE)
  private readonly chosen = new Int32Array(16)
  private readonly badCells = new Int32Array(SIZE * SIZE)
  private readonly shares = new Int32Array(SIZE * SIZE)
  private badCount = 0
  private stamp = 0
  // Số center nhỏ nhất có thể: mỗi center kích hoạt tối đa 4 refiner.
  private readonly minCenters: number

  g0 = 0
  covered = 0
  cells = 0
  g0Out = 0
  // Số center nhỏ nhất mà lần passes gần nhất (trả về true) chấp nhận.
  passedAt = 0
  // Cận dưới cho tổng lãng phí, đơn vị 1/6 (xem shareBound trong AmpFilter.kt).
  shareBound = 0
  private readonly radii: number[]
  private readonly refiners: number
  private readonly maxCenters: number
  private readonly demand: number
  private readonly coverLimit: number

  constructor(radii: number[], refiners: number, maxCenters: number, demand: number, coverLimit = 8) {
    this.radii = radii
    this.refiners = refiners
    this.maxCenters = maxCenters
    this.demand = demand
    this.coverLimit = coverLimit
    this.minCenters = Math.floor((demand + 3) / 4)
  }

  private usable(i: number): boolean {
    return this.zone[i] === 1 && this.amp[i] === 0
  }

  passes(spots: AmpSpot[]): boolean {
    const { zone, amp, touched, g, radii } = this
    const stamp = ++this.stamp
    let minX = Infinity
    let maxX = -Infinity
    let minY = Infinity
    let maxY = -Infinity
    for (const s of spots) {
      const r = radii[s.type]
      minX = Math.min(minX, s.x - r - 2)
      maxX = Math.max(maxX, s.x + r + 2)
      minY = Math.min(minY, s.y - r - 2)
      maxY = Math.max(maxY, s.y + r + 2)
    }
    for (let y = minY; y <= maxY; y++) {
      for (let x = minX; x <= maxX; x++) {
        const i = (y + OFFSET) * SIZE + x + OFFSET
        zone[i] = 0
        amp[i] = 0
      }
    }
    for (const s of spots) {
      const r = radii[s.type]
      for (let dx = -r; dx <= r; dx++) {
        for (let dy = -r; dy <= r; dy++) {
          if (Math.abs(dx) + Math.abs(dy) > r) continue
          zone[(s.y + dy + OFFSET) * SIZE + s.x + dx + OFFSET] = 1
        }
      }
    }
    for (const s of spots) amp[(s.y + OFFSET) * SIZE + s.x + OFFSET] = 1
    this.g0 = 0
    this.covered = 0
    this.cells = 0
    this.g0Out = 0
    for (let y = minY + 1; y < maxY; y++) {
      for (let x = minX + 1; x < maxX; x++) {
        const i = (y + OFFSET) * SIZE + x + OFFSET
        if (this.usable(i)) this.cells++
        if (amp[i]) {
          g[i] = 99
          continue
        }
        let bad = 0
        if (!this.usable(i - 1)) bad++
        if (!this.usable(i + 1)) bad++
        if (!this.usable(i - SIZE)) bad++
        if (!this.usable(i + SIZE)) bad++
        g[i] = bad
        if (bad === 0) {
          this.g0++
          if (zone[i] === 0) this.g0Out++
          for (const n of [i - 1, i + 1, i - SIZE, i + SIZE]) {
            if (touched[n] !== stamp) {
              touched[n] = stamp
              this.covered++
            }
          }
        }
      }
    }
    // Ô xấu: dùng được, g > 0 và không kề ô G0 nào. Ô ở mép khung không dùng được nên không cần xét.
    this.badCount = 0
    for (let y = minY + 1; y < maxY; y++) {
      for (let x = minX + 1; x < maxX; x++) {
        const i = (y + OFFSET) * SIZE + x + OFFSET
        if (!this.usable(i) || g[i] === 0 || touched[i] === stamp) continue
        this.badCells[this.badCount++] = i
      }
    }
    this.shareBound = this.computeShareBound()
    for (let n = this.minCenters; n <= this.maxCenters; n++) {
      if (this.acceptsWithCover(n)) {
        this.passedAt = n
        return true
      }
    }
    return false
  }

  // Ô xấu x nếu là refiner thì kề một center c có g(c) >= 1 và gánh ít nhất g(c) / (4 - g(c)); bỏ đi cells - refiners
  // ô xấu có phần gánh lớn nhất, cộng phần còn lại.
  private computeShareBound(): number {
    const { badCount, badCells, shares, amp, g } = this
    if (badCount === 0) return 0
    for (let k = 0; k < badCount; k++) {
      const x = badCells[k]
      let best = Number.MAX_SAFE_INTEGER
      for (const c of [x - 1, x + 1, x - SIZE, x + SIZE]) {
        if (amp[c]) continue
        const share = g[c] === 1 ? 2 : g[c] === 2 ? 6 : g[c] === 3 ? 18 : Number.MAX_SAFE_INTEGER
        if (share < best) best = share
      }
      shares[k] = Math.min(best, 0x7fffffff)
    }
    shares.subarray(0, badCount).sort()
    const keep = badCount - Math.max(0, this.cells - this.refiners)
    let sum = 0
    for (let k = 0; k < keep; k++) sum += shares[k]
    return Math.min(sum, 0x7fffffff)
  }

  // Chỉ dùng các số liệu cộng được (khi ghép các nhóm amp xa nhau).
  accepts(g0: number, covered: number, cells: number, g0Out: number): boolean {
    for (let n = this.minCenters; n <= this.maxCenters; n++) {
      const budget = 4 * n - this.demand
      if (budget < 0) continue
      if (g0 >= n - budget && covered >= this.refiners - 3 * budget && cells >= this.refiners && cells + g0Out >= this.refiners + n - budget) return true
    }
    return false
  }

  private acceptsWithCover(n: number): boolean {
    const budget = 4 * n - this.demand
    if (budget < 0) return false
    const { g0, covered, cells, g0Out, refiners } = this
    if (!(g0 >= n - budget && covered >= refiners - 3 * budget && cells >= refiners && cells + g0Out >= refiners + n - budget)) return false
    if (this.shareBound > 6 * budget) return false
    // Budget lớn thì bước phủ ô xấu chạy quá lâu mà cũng không loại được gì; bỏ qua.
    if (budget > this.coverLimit) return true
    const emptyBase = cells - refiners - n + g0Out
    return this.cover(0, 0, 0, 0, 0, budget, emptyBase)
  }

  // Phủ ô xấu thứ index trở đi; ý nghĩa tham số ghi ở cover trong AmpFilter.kt.
  private cover(index: number, picked: number, spent: number, empties: number, outside: number, budget: number, emptyBase: number): boolean {
    let k = index
    while (k < this.badCount && this.isCovered(this.badCells[k], picked)) k++
    if (k === this.badCount) return empties <= emptyBase + outside + (budget - spent)
    const x = this.badCells[k]
    if (empties + 1 <= emptyBase + outside + (budget - spent) && this.cover(k + 1, picked, spent, empties + 1, outside, budget, emptyBase)) return true
    for (const c of [x, x - 1, x + 1, x - SIZE, x + SIZE]) {
      if (this.amp[c] || this.g[c] === 0 || spent + this.g[c] > budget) continue
      let dup = false
      for (let j = 0; j < picked; j++) {
        if (this.chosen[j] === c) {
          dup = true
          break
        }
      }
      if (dup) continue
      this.chosen[picked] = c
      const out = this.zone[c] === 0 ? 1 : 0
      if (this.cover(k + 1, picked + 1, spent + this.g[c], empties, outside + out, budget, emptyBase)) return true
    }
    return false
  }

  private isCovered(x: number, picked: number): boolean {
    for (let j = 0; j < picked; j++) {
      const c = this.chosen[j]
      if (c === x || c === x - 1 || c === x + 1 || c === x - SIZE || c === x + SIZE) return true
    }
    return false
  }
}
