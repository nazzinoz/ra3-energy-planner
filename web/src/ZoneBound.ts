// Bản TS của src/experiments/kotlin/ra3/ZoneBound.kt: cận trên "chia kho cho các vùng", dùng khi mọi amp giống hệt nhau
// (cùng loại, cùng cấp). Lập luận ghi ở đầu ZoneBound.kt và trong docs/bounds.md.
import { popcount } from './Anneal.ts'
import type { Piece } from './Model.ts'

export class BoundTimeout extends Error {
  constructor() {
    super('Hết giờ tính cận chia kho theo vùng')
  }
}

export interface ZoneSplitResult {
  upperBound: number
  covered: number
}

interface ZoneCell {
  x: number
  y: number
  inZone: boolean
  neighbors: number[]
}

interface Zone {
  cells: ZoneCell[]
  ringLinks: number
  zoneCells: number[]
}

interface RefinerGroup {
  value: number
  need: number
}

function buildZone(radius: number): Zone {
  const cells: ZoneCell[] = []
  for (let y = -radius - 1; y <= radius + 1; y++) {
    for (let x = -radius - 1; x <= radius + 1; x++) {
      const d = Math.abs(x) + Math.abs(y)
      if (d === 0 || d > radius + 1) continue
      cells.push({ x, y, inZone: d <= radius, neighbors: [] })
    }
  }
  const index = new Map(cells.map((c, i) => [`${c.x},${c.y}`, i]))
  for (const c of cells) {
    c.neighbors = [
      [1, 0],
      [-1, 0],
      [0, 1],
      [0, -1],
    ].flatMap(([dx, dy]) => {
      const i = index.get(`${c.x + dx},${c.y + dy}`)
      return i === undefined ? [] : [i]
    })
  }
  let ringLinks = 0
  for (const c of cells) if (!c.inZone) ringLinks += c.neighbors.filter((i) => cells[i].inZone).length
  return { cells, ringLinks, zoneCells: cells.flatMap((c, i) => (c.inZone ? [i] : [])) }
}

// Quay lui một vùng. types sắp giá trị giảm dần; counts: số lượng mỗi loại.
// Không có collect: trả về giá trị lớn nhất > above, hoặc null nếu không có.
// Có collect: ghi mọi tập khả thi có giá trị > above (khoá = counts còn lại) rồi trả về null.
function solveZone(
  zone: Zone,
  types: RefinerGroup[],
  counts: number[],
  above: number,
  tick: () => void,
  collect: Map<string, number> | null = null,
): number | null {
  const cells = zone.cells
  const zoneCells = zone.zoneCells
  const n = cells.length
  const left = counts.slice()
  const role: number[] = cells.map((c) => (c.inZone ? -1 : -2)) // -1 chưa quyết, -2 center, k >= 0 refiner loại k
  const needCount = types.map((t) => popcount(t.need))
  const byRatio = types.map((_, i) => i).sort((a, b) => types[b].value / (needCount[b] + 4) - types[a].value / (needCount[a] + 4))
  let best = above
  let found: number | null = null
  let placedNeed = 0
  let zoneCenters = 0

  const upperBound = (slots: number): number => {
    let byCount = 0
    let rest = slots
    for (let k = 0; k < types.length && rest > 0; k++) {
      const take = Math.min(rest, left[k])
      byCount += take * types[k].value
      rest -= take
    }
    let capacity = zone.ringLinks + 4 * (zoneCenters + slots) - placedNeed
    let byLinks = 0
    for (const r of byRatio) {
      if (capacity <= 0) break
      const weight = needCount[r] + 4
      const take = Math.min(left[r], capacity / weight)
      byLinks += take * types[r].value
      capacity -= take * weight
    }
    return Math.min(byCount, byLinks)
  }

  const roomOk = (c: number): boolean => {
    if (role[c] < 0) return true
    let room = 0
    for (const nb of cells[c].neighbors) if (role[nb] < 0) room++
    return needCount[role[c]] <= room
  }

  const checkAround = (c: number): boolean => roomOk(c) && cells[c].neighbors.every(roomOk)

  const assignCenters = (): boolean => {
    const refiners = role
      .map((_, i) => i)
      .filter((i) => role[i] >= 0)
      .sort((a, b) => needCount[role[b]] - needCount[role[a]])
    const centerType = new Array<number>(n).fill(-1)
    const satisfy = (ri: number): boolean => {
      if (ri === refiners.length) return true
      const c = refiners[ri]
      const need = types[role[c]].need
      let have = 0
      const free: number[] = []
      for (const nb of cells[c].neighbors) {
        if (role[nb] >= 0) continue
        if (centerType[nb] >= 0) have |= 1 << centerType[nb]
        else free.push(nb)
      }
      const missing = need & ~have
      if (missing === 0) return satisfy(ri + 1)
      if (popcount(missing) > free.length) return false
      const t = [0, 1, 2].find((i) => (missing & (1 << i)) !== 0)!
      for (const cell of free) {
        centerType[cell] = t
        if (satisfy(ri)) return true
        centerType[cell] = -1
      }
      return false
    }
    return satisfy(0)
  }

  const search = (pos: number, value: number) => {
    tick()
    if (value + upperBound(zoneCells.length - pos) <= best + 1e-9) return
    if (pos === zoneCells.length) {
      if (collect !== null) {
        const key = left.join(',')
        if (!collect.has(key) && assignCenters()) collect.set(key, value)
      } else if (assignCenters()) {
        best = value
        found = value
      }
      return
    }
    const c = zoneCells[pos]
    for (let k = 0; k < types.length; k++) {
      if (left[k] === 0) continue
      role[c] = k
      left[k]--
      placedNeed += needCount[k]
      if (checkAround(c)) search(pos + 1, value + types[k].value)
      left[k]++
      placedNeed -= needCount[k]
    }
    role[c] = -2
    zoneCenters++
    if (checkAround(c)) search(pos + 1, value)
    role[c] = -1
    zoneCenters--
  }

  search(0, 0)
  return found
}

// Có cách chia kho cho m vùng với tổng giá trị > target không? Trả về một tổng như vậy, hoặc null.
function exceed(zone: Zone, types: RefinerGroup[], counts: number[], m: number, target: number, tick: () => void): number | null {
  if (m === 0) return target < 0 ? 0 : null
  if (m === 1) return solveZone(zone, types, counts, target, tick)
  const sets = new Map<string, number>()
  solveZone(zone, types, counts, target / m, tick, sets)
  for (const [key, value] of [...sets.entries()].sort((a, b) => b[1] - a[1])) {
    const rest = exceed(zone, types, key.split(',').map(Number), m - 1, target - value, tick)
    if (rest !== null) return value + rest
  }
  return null
}

// Cận trên của năng lượng, hoặc null nếu không áp dụng được (không có amp, hay amp không giống nhau).
// coveredStart: tổng giá trị refiner được phủ của bố cục tốt nhất hiện có, dùng làm mốc đầu.
// Ném BoundTimeout khi isExpired() trả về true. onTick được gọi định kỳ (để tạm dừng).
export function zoneSplitBound(
  pieces: Piece[],
  coveredStart: number,
  isExpired: () => boolean = () => false,
  onTick: () => void = () => {},
): ZoneSplitResult | null {
  const amps = pieces.filter((p) => p.kind === 'amp')
  if (amps.length === 0 || amps.some((a) => a.id !== amps[0].id || a.level !== amps[0].level)) return null
  const radius = amps[0].radius
  const factor = amps[0].value
  const groups = new Map<string, { group: RefinerGroup; count: number }>()
  for (const p of pieces.filter((p) => p.kind === 'refiner')) {
    const key = `${p.value}:${p.needMask}`
    const entry = groups.get(key) ?? { group: { value: p.value, need: p.needMask }, count: 0 }
    entry.count++
    groups.set(key, entry)
  }
  const sorted = [...groups.values()].sort((a, b) => b.group.value - a.group.value)
  const types = sorted.map((s) => s.group)
  const counts = sorted.map((s) => s.count)
  const base = sorted.reduce((sum, s) => sum + s.group.value * s.count, 0)
  const zone = buildZone(radius)
  let ticks = 0
  const tick = () => {
    if (++ticks % 4096 === 0) {
      onTick()
      if (isExpired()) throw new BoundTimeout()
    }
  }
  // Nâng mốc cho tới khi không còn cách chia nào vượt: mốc cuối cùng là tối ưu của bài chia kho.
  let covered = Math.max(0, coveredStart)
  while (true) {
    const higher = exceed(zone, types, counts, amps.length, covered, tick)
    if (higher === null) break
    covered = higher
  }
  return { upperBound: base + covered * (factor - 1), covered }
}
