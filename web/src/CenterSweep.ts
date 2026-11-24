// Bản TS của src/main/kotlin/ra3/CenterSweep.kt: tìm bố cục ít center hơn bằng cách thử nhiều cách đặt amp, mỗi cách
// giải bằng anneal với amp đứng yên (CenterReduce.ts). Các bước (liệt kê, lọc, xếp, sàng bằng anneal ngắn, chạy anneal
// đầy đủ) và lý do ghi ở CenterSweep.kt.
//
// Bản này chạy tuần tự trên luồng đang gọi, thử từng cách đặt một; bản Kotlin thử một nhóm cách song song rồi mới xét
// kết quả theo thứ tự, nên hai bản chỉ khác nhau ở chỗ dừng giữa nhóm. Thời gian tạm dừng do checkpoint báo về không
// tính vào timeLimitMs ở mọi bước, kể cả trong các lượt anneal.
import { AmpConfigEnumerator, canonicalKey, type AmpSpot } from './AmpConfigs.ts'
import { AmpFilter } from './AmpFilter.ts'
import { denseCenters, reduceAtAmpsOnce, reduceCentersAtAmps } from './CenterReduce.ts'
import { FullZoneFilter } from './FullZoneFilter.ts'
import { BUILDING_BY_ID, GRID_HEIGHT, GRID_WIDTH, evaluateLayout, isOpen, type Board, type Layout, type Piece, type PlacedPiece } from './Model.ts'
import { zoneCapacity } from './ZonePack.ts'

const SCREEN_ITERATIONS = 1_000_000
const SCREEN_SEEDS = 2
const FULL_ITERATIONS = 3_000_000
const FULL_RESTARTS = 16
const FULL_ROUNDS = 3
const RUN_TIME_LIMIT_MS = 60_000
const SWEEP_ENERGY_EPS = 1e-6

// limit: mức N đang xét. candidates bằng -1 khi đang liệt kê cách đặt amp của mức đó.
export interface CenterSweepProgress {
  limit: number
  candidates: number
  tried: number
  centers: number
  lowerBound: number
}

interface AmpCandidate {
  key: string
  spots: AmpSpot[]
  room: number
  covered: number
}

const popcount = (mask: number) => (mask & 1) + ((mask >> 1) & 1) + ((mask >> 2) & 1)

// Bố cục ít center nhất tìm được, năng lượng không thấp hơn start; start nếu không tìm được gì tốt hơn. timeLimitMs tính
// cả phần liệt kê lẫn phần thử, không tính thời gian tạm dừng: checkpoint trả về số mili giây đã đứng chờ, hoặc ném lỗi
// để huỷ.
export function sweepCenters(
  pieces: Piece[],
  board: Board,
  start: Layout,
  lowerBound: number,
  timeLimitMs: number,
  checkpoint: () => number = () => 0,
  onProgress: (progress: CenterSweepProgress) => void = () => {},
  onBetter: (layout: Layout) => void = () => {},
): Layout {
  let best = start
  if (best.centers.length <= lowerBound) return best
  const evaluation = evaluateLayout(best)
  if (evaluation.inactive > 0) return best
  const target = evaluation.energy
  const ampKinds = new Map<string, { piece: Piece; count: number }>()
  for (const p of pieces) {
    if (p.kind !== 'amp') continue
    const kind = ampKinds.get(`${p.id}@${p.level}`)
    if (kind === undefined) ampKinds.set(`${p.id}@${p.level}`, { piece: p, count: 1 })
    else kind.count++
  }
  if (ampKinds.size === 0) return best
  const kindPieces = [...ampKinds.values()].map((k) => k.piece)
  const radii = kindPieces.map((p) => p.radius)
  const counts = [...ampKinds.values()].map((k) => k.count)

  const radiusOf = (id: string) => BUILDING_BY_ID.get(id)!.radius
  const placedAmps = best.pieces.filter((p) => BUILDING_BY_ID.get(p.id)!.kind === 'amp')
  const covered = best.pieces
    .filter((p) => BUILDING_BY_ID.get(p.id)!.kind === 'refiner' && placedAmps.some((a) => Math.abs(a.x - p.x) + Math.abs(a.y - p.y) <= radiusOf(a.id)))
    .map((p) => BUILDING_BY_ID.get(p.id)!.needMask)
  if (covered.length === 0) return best
  const demand = covered.reduce((sum, mask) => sum + popcount(mask), 0)
  const fullZones = covered.length === pieces.filter((p) => p.kind === 'amp').reduce((sum, p) => sum + zoneCapacity(p.radius), 0)
  const capacity = new Map([...new Set(radii)].map((r) => [r, zoneCapacity(r)]))
  const needTwo = covered.filter((mask) => popcount(mask) >= 2).length
  const needThree = covered.filter((mask) => popcount(mask) === 3).length
  const tried = new Set<string>()

  let deadline = Date.now() + timeLimitMs
  const pausable = () => {
    const waited = checkpoint()
    if (waited > 0) deadline += waited
    return waited
  }
  const expired = () => Date.now() >= deadline

  const valid = (layout: Layout | null): layout is Layout => {
    if (layout === null) return false
    const check = evaluateLayout(layout)
    return check.inactive === 0 && check.energy >= target - SWEEP_ENERGY_EPS
  }

  // Các cách đặt qua bộ lọc ở giới hạn limit, chưa thử; null nếu hết giờ giữa chừng.
  const enumerate = (limit: number): AmpCandidate[] | null => {
    const found = new Map<string, AmpCandidate>()
    const enumerator = new AmpConfigEnumerator(radii, counts)
    const filter = new AmpFilter(radii, covered.length, limit, demand)
    const full = fullZones ? new FullZoneFilter(radii, capacity, needTwo, needThree, 4 * limit - demand) : null
    let visits = 0
    enumerator.forEach((spots) => {
      if ((++visits & 0xfffff) === 0) {
        pausable()
        if (expired()) {
          enumerator.stopped = true
          return
        }
      }
      if (!filter.passes(spots) || (full !== null && !full.passes(spots))) return
      const copy = spots.map((s) => ({ type: s.type, x: s.x, y: s.y }))
      const key = canonicalKey(copy)
      if (!tried.has(key) && !found.has(key)) found.set(key, { key, spots: copy, room: filter.g0 + filter.g0Out, covered: filter.covered })
    })
    if (enumerator.stopped) return null
    return [...found.values()].sort((a, b) => b.room - a.room || b.covered - a.covered || (a.key < b.key ? -1 : a.key > b.key ? 1 : 0))
  }

  for (let limit = lowerBound; limit < best.centers.length; limit++) {
    if (best.centers.length <= limit) break
    onProgress({ limit, candidates: -1, tried: 0, centers: best.centers.length, lowerBound })
    const candidates = enumerate(limit)
    if (candidates === null) break
    let index = 0
    while (index < candidates.length && best.centers.length > limit) {
      pausable()
      if (expired()) return best
      const candidate = candidates[index]
      const placed = placeOnBoard(candidate.spots, kindPieces, radii, board)
      tried.add(candidate.key)
      if (placed !== null) {
        let layout: Layout | null = null
        for (let s = 0; s < SCREEN_SEEDS; s++) {
          const screened = reduceAtAmpsOnce(pieces, board, placed, denseCenters(placed, board), target, SCREEN_ITERATIONS, RUN_TIME_LIMIT_MS, 1_000 * s + 17, pausable)
          if (valid(screened) && (layout === null || screened.centers.length < layout.centers.length)) layout = screened
        }
        if (layout !== null) {
          if (layout.centers.length < best.centers.length) {
            best = layout
            onBetter(best)
          }
          if (layout.centers.length <= best.centers.length && best.centers.length > limit) {
            const full = reduceCentersAtAmps(pieces, board, placed, layout.centers, target, FULL_RESTARTS, FULL_ROUNDS, FULL_ITERATIONS, RUN_TIME_LIMIT_MS, tried.size, pausable)
            if (valid(full) && full.centers.length < best.centers.length) {
              best = full
              onBetter(best)
            }
          }
        }
      }
      index++
      onProgress({ limit, candidates: candidates.length, tried: index, centers: best.centers.length, lowerBound })
    }
  }
  return best
}

// Đặt cách đặt amp (toạ độ tương đối) lên bản đồ: thử 8 phép xoay, lật cùng mọi phép tịnh tiến mà amp nằm trên ô đặt
// được; chọn chỗ có nhiều ô đặt được nhất trong vùng và vành ngoài, bằng nhau thì lấy chỗ thử trước. Null nếu không chỗ
// nào hợp.
function placeOnBoard(spots: AmpSpot[], kinds: Piece[], radii: number[], board: Board): PlacedPiece[] | null {
  let best: PlacedPiece[] | null = null
  let bestOpen = -1
  const mark = new Int32Array(GRID_WIDTH * GRID_HEIGHT)
  let stamp = 0
  for (let s = 0; s < 8; s++) {
    const moved = spots.map((p) => {
      let x = p.x
      let y = p.y
      if (s & 1) x = -x
      if (s & 2) y = -y
      if (s & 4) [x, y] = [y, x]
      return { type: p.type, x, y }
    })
    const minX = Math.min(...moved.map((m) => m.x))
    const maxX = Math.max(...moved.map((m) => m.x))
    const minY = Math.min(...moved.map((m) => m.y))
    const maxY = Math.max(...moved.map((m) => m.y))
    for (let oy = -minY; oy <= GRID_HEIGHT - 1 - maxY; oy++) {
      for (let ox = -minX; ox <= GRID_WIDTH - 1 - maxX; ox++) {
        if (moved.some((m) => !isOpen(board, m.x + ox, m.y + oy))) continue
        stamp++
        let open = 0
        for (const m of moved) {
          const reach = radii[m.type] + 1
          for (let dy = -reach; dy <= reach; dy++) {
            for (let dx = -reach; dx <= reach; dx++) {
              if (Math.abs(dx) + Math.abs(dy) > reach) continue
              const x = m.x + ox + dx
              const y = m.y + oy + dy
              if (x < 0 || x >= GRID_WIDTH || y < 0 || y >= GRID_HEIGHT) continue
              const cell = y * GRID_WIDTH + x
              if (mark[cell] === stamp) continue
              mark[cell] = stamp
              if (board.open[cell] === 1) open++
            }
          }
        }
        if (open > bestOpen) {
          bestOpen = open
          best = moved.map((m) => ({ x: m.x + ox, y: m.y + oy, id: kinds[m.type].id, level: kinds[m.type].level }))
        }
      }
    }
  }
  return best
}
