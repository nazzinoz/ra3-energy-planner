// Bản TS của src/experiments/kotlin/ra3/CenterSweep.kt: tìm bố cục ít center hơn bằng cách thử nhiều cách đặt amp, mỗi cách
// giải bằng anneal với amp đứng yên (CenterReduce.ts). Các bước (liệt kê, lọc, xếp, sàng bằng anneal ngắn, chạy anneal
// đầy đủ) và lý do ghi ở CenterSweep.kt.
//
// Như bản Kotlin, liệt kê chia theo việc của AmpConfigEnumerator, sàng một nhóm cách đặt cùng lúc rồi xét kết quả theo
// thứ tự; mọi việc giao qua runner (Jobs.ts). Liệt kê giao việc nối tiếp (worker rảnh là giao việc kế) và gộp kết quả
// theo thứ tự việc. Giới hạn thời gian đo bằng runner.now(), không tính thời gian tạm dừng. Khác bản Kotlin, tới hạn thì
// mọi việc đang chạy bị huỷ qua signal của runner: việc liệt kê bị huỷ thì lần chạy tiếp làm lại, nhóm đang sàng và cách
// đang chạy đầy đủ không tính là đã thử.
//
// Trạng thái (SweepState) được gửi ra sau mỗi nhóm và định kỳ trong lúc liệt kê; truyền lại nó thì bước này chạy tiếp
// từ chỗ đã dừng, kể cả khi lần trước dừng giữa lúc liệt kê, nên giới hạn thời gian ngắn hơn bước liệt kê vẫn tiến được
// qua nhiều lần chạy.
import { AmpConfigEnumerator, canonicalKey, type AmpConfigJob, type AmpSpot } from './AmpConfigs.ts'
import { AmpFilter } from './AmpFilter.ts'
import { denseCenters, reduceCentersAtAmps } from './CenterReduce.ts'
import { FullZoneFilter } from './FullZoneFilter.ts'
import { Expired, type Runner } from './Jobs.ts'
import { BUILDING_BY_ID, GRID_HEIGHT, GRID_WIDTH, evaluateLayout, isOpen, type Board, type Layout, type Piece, type PlacedPiece } from './Model.ts'
import { zoneCapacity } from './ZonePack.ts'

const SCREEN_ITERATIONS = 1_000_000
const SCREEN_SEEDS = 2
const FULL_ITERATIONS = 3_000_000
const FULL_RESTARTS = 16
const FULL_ROUNDS = 3
const RUN_TIME_LIMIT_MS = 60_000
const SWEEP_ENERGY_EPS = 1e-6
const ENUMERATION_SAVE_MS = 10_000

// limit: mức N đang xét. candidates bằng -1 khi đang liệt kê cách đặt amp của mức đó.
export interface CenterSweepProgress {
  limit: number
  candidates: number
  tried: number
  centers: number
  lowerBound: number
}

// Các cách đặt amp dạng mảng gọn để lưu: cách thứ i gồm amps điểm (loại, x, y) ở spots[3 * amps * i ...], cùng room và
// covered của nó. canonicalKey tính lại khi nạp.
export interface PackedCandidates {
  amps: number
  spots: Int16Array
  room: Int32Array
  covered: Int32Array
}

// Tiến độ liệt kê ở mức limit: các việc trước nextJob đã gộp vào found (mỗi canonicalKey một lần, theo thứ tự việc).
// nextJob bằng số việc thì liệt kê đã xong và found là danh sách đã xếp, gồm cả cách đã thử.
export interface EnumerationProgress {
  limit: number
  nextJob: number
  found: PackedCandidates
}

// Trạng thái để chạy tiếp: target là năng lượng của bố cục xuất phát (trạng thái chỉ dùng lại được với cùng target),
// tried là canonicalKey các cách đặt đã thử theo thứ tự thử, elapsedMs là tổng thời gian đã chạy qua mọi lần.
export interface SweepState {
  target: number
  limit: number
  tried: string[]
  best: Layout
  elapsedMs: number
  enumeration: EnumerationProgress | null
}

export interface SweepOptions {
  resume?: SweepState
  onProgress?: (progress: CenterSweepProgress) => void
  onBetter?: (layout: Layout) => void
  onState?: (state: SweepState) => void
}

export interface AmpCandidate {
  key: string
  spots: AmpSpot[]
  room: number
  covered: number
}

// Tham số liệt kê và lọc của một mức N, gửi kèm mỗi việc enumerateAmpJob.
export interface AmpEnumeration {
  radii: number[]
  counts: number[]
  refiners: number
  limit: number
  demand: number
  full: { capacity: [number, number][]; needTwo: number; needThree: number } | null
}

const popcount = (mask: number) => (mask & 1) + ((mask >> 1) & 1) + ((mask >> 2) & 1)

// Bố cục ít center nhất tìm được, năng lượng không thấp hơn start; start nếu không tìm được gì tốt hơn.
export async function sweepCenters(
  runner: Runner,
  pieces: Piece[],
  board: Board,
  start: Layout,
  lowerBound: number,
  timeLimitMs: number,
  options: SweepOptions = {},
): Promise<Layout> {
  const { onProgress = () => {}, onBetter = () => {}, onState = () => {} } = options
  const evaluation = evaluateLayout(start)
  if (evaluation.inactive > 0) return start
  const target = evaluation.energy
  const resume = options.resume !== undefined && Math.abs(options.resume.target - target) < SWEEP_ENERGY_EPS ? options.resume : undefined
  let best = resume !== undefined && resume.best.centers.length < start.centers.length ? resume.best : start
  if (best.centers.length <= lowerBound) return best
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
  const capacity: [number, number][] = [...new Set(radii)].map((r) => [r, zoneCapacity(r)])
  const needTwo = covered.filter((mask) => popcount(mask) >= 2).length
  const needThree = covered.filter((mask) => popcount(mask) === 3).length
  const tried = new Set<string>(resume?.tried ?? [])
  let enumerationProgress = resume?.enumeration ?? null

  const startedAt = runner.now()
  const deadline = startedAt + timeLimitMs
  const expired = () => runner.now() >= deadline
  const elapsedBefore = resume?.elapsedMs ?? 0
  const saveState = (limit: number) =>
    onState({ target, limit, tried: [...tried], best, elapsedMs: elapsedBefore + runner.now() - startedAt, enumeration: enumerationProgress })

  // Tới hạn thì huỷ signal. runner.now() đứng yên khi tạm dừng, nên hẹn giờ lại tới khi đồng hồ của runner thật sự tới hạn.
  const abort = new AbortController()
  let timer: ReturnType<typeof setTimeout> | undefined
  const arm = () => {
    const left = deadline - runner.now()
    if (left <= 0) abort.abort()
    else timer = setTimeout(arm, left)
  }
  const timed: Runner = {
    parallelism: runner.parallelism,
    now: () => runner.now(),
    run: (name, args, onEvent) => runner.run(name, args, onEvent, abort.signal),
  }

  const valid = (layout: Layout | null): layout is Layout => {
    if (layout === null) return false
    const check = evaluateLayout(layout)
    return check.inactive === 0 && check.energy >= target - SWEEP_ENERGY_EPS
  }

  // Các cách đặt qua bộ lọc ở giới hạn limit, đã xếp, chưa thử; null nếu hết giờ giữa chừng (tiến độ đã lưu vào trạng
  // thái). Kết quả gộp theo thứ tự việc nên không phụ thuộc việc nào xong trước.
  const enumerate = async (limit: number): Promise<AmpCandidate[] | null> => {
    const enumeration: AmpEnumeration = {
      radii,
      counts,
      refiners: covered.length,
      limit,
      demand,
      full: fullZones ? { capacity, needTwo, needThree } : null,
    }
    const jobs = new AmpConfigEnumerator(radii, counts).jobs()
    const found = new Map<string, AmpCandidate>()
    let next = 0
    if (enumerationProgress?.limit === limit) {
      for (const candidate of unpackCandidates(enumerationProgress.found)) found.set(candidate.key, candidate)
      next = enumerationProgress.nextJob
    }
    const untried = (list: AmpCandidate[]) => list.filter((c) => !tried.has(c.key))
    if (next >= jobs.length) return untried([...found.values()])

    const remember = () => (enumerationProgress = { limit, nextJob: next, found: packCandidates([...found.values()], counts) })
    const results = new Map<number, AmpCandidate[]>()
    let lastSave = runner.now()
    let submitted = next
    const maxRunning = Math.max(1, runner.parallelism * 2)
    await new Promise<void>((resolve, reject) => {
      let running = 0
      let failed = false
      const pump = () => {
        while (!failed && running < maxRunning && submitted < jobs.length && !expired()) {
          const index = submitted++
          running++
          timed.run('enumerateAmpJob', [enumeration, jobs[index]]).then(
            (list) => {
              running--
              results.set(index, list)
              while (results.has(next)) {
                for (const candidate of results.get(next)!) if (!found.has(candidate.key)) found.set(candidate.key, candidate)
                results.delete(next)
                next++
              }
              if (runner.now() - lastSave >= ENUMERATION_SAVE_MS) {
                lastSave = runner.now()
                remember()
                saveState(limit)
              }
              pump()
            },
            (error) => {
              running--
              if (error instanceof Expired) {
                pump()
                return
              }
              failed = true
              reject(error)
            },
          )
        }
        if (running === 0 && !failed) resolve()
      }
      pump()
    })
    if (next < jobs.length) {
      remember()
      saveState(limit)
      return null
    }
    const sorted = [...found.values()].sort((a, b) => b.room - a.room || b.covered - a.covered || (a.key < b.key ? -1 : a.key > b.key ? 1 : 0))
    enumerationProgress = { limit, nextJob: jobs.length, found: packCandidates(sorted, counts) }
    saveState(limit)
    return untried(sorted)
  }

  arm()
  try {
    for (let limit = resume?.limit ?? lowerBound; limit < best.centers.length; limit++) {
      if (best.centers.length <= limit) break
      onProgress({ limit, candidates: -1, tried: 0, centers: best.centers.length, lowerBound })
      const candidates = await enumerate(limit)
      if (candidates === null) break
      onProgress({ limit, candidates: candidates.length, tried: 0, centers: best.centers.length, lowerBound })
      let index = 0
      while (index < candidates.length && best.centers.length > limit) {
        if (expired()) return best
        const chunk = candidates.slice(index, index + Math.max(1, Math.floor(runner.parallelism / SCREEN_SEEDS)))
        const amps = chunk.map((c) => placeOnBoard(c.spots, kindPieces, radii, board))
        let screened: (Layout | null)[][]
        try {
          screened = await Promise.all(
            amps.map((placed) =>
              placed === null
                ? Promise.resolve([])
                : Promise.all(
                    Array.from({ length: SCREEN_SEEDS }, (_, s) =>
                      timed.run('reduceAtAmpsOnce', [pieces, board, placed, denseCenters(placed, board), target, SCREEN_ITERATIONS, RUN_TIME_LIMIT_MS, 1_000 * s + 17]),
                    ),
                  ),
            ),
          )
        } catch (error) {
          // Hết giờ giữa lúc sàng thì cả nhóm chưa tính là đã thử.
          if (!(error instanceof Expired)) throw error
          saveState(limit)
          return best
        }
        // Hết giờ trước hay giữa lượt chạy đầy đủ của một cách thì cách đó không tính là đã thử, và các cách sau nó trong
        // nhóm cũng vậy: lần chạy tiếp thử lại chúng, lượt đầy đủ dùng lại đúng hạt vì tried.size như cũ.
        let interrupted = false
        let processed = 0
        for (let i = 0; i < chunk.length; i++) {
          tried.add(chunk[i].key)
          processed++
          const placed = amps[i]
          if (placed === null) continue
          let layout: Layout | null = null
          for (const result of screened[i]) if (valid(result) && (layout === null || result.centers.length < layout.centers.length)) layout = result
          if (layout === null) continue
          if (layout.centers.length < best.centers.length) {
            best = layout
            onBetter(best)
          }
          if (layout.centers.length > best.centers.length || best.centers.length <= limit) continue
          if (expired()) {
            tried.delete(chunk[i].key)
            interrupted = true
            break
          }
          let cut = false
          const full = await reduceCentersAtAmps(
            timed, pieces, board, placed, layout.centers, target, FULL_RESTARTS, FULL_ROUNDS, FULL_ITERATIONS, RUN_TIME_LIMIT_MS, tried.size,
            () => (cut = expired()),
          )
          if (valid(full) && full.centers.length < best.centers.length) {
            best = full
            onBetter(best)
          }
          if (cut) {
            tried.delete(chunk[i].key)
            interrupted = true
            break
          }
        }
        index += interrupted ? processed - 1 : processed
        onProgress({ limit, candidates: candidates.length, tried: index, centers: best.centers.length, lowerBound })
        saveState(limit)
        if (interrupted) return best
      }
    }
    return best
  } finally {
    clearTimeout(timer)
  }
}

// Một việc liệt kê: các cách đặt amp của việc job qua bộ lọc ở mức enumeration.limit, mỗi canonicalKey một lần. Bộ lọc
// dựng lại mỗi việc, giống mỗi luồng của bản Kotlin có bộ lọc riêng.
export function enumerateAmpJob(enumeration: AmpEnumeration, job: AmpConfigJob): AmpCandidate[] {
  const { radii, counts, refiners, limit, demand } = enumeration
  const filter = new AmpFilter(radii, refiners, limit, demand)
  const full =
    enumeration.full === null
      ? null
      : new FullZoneFilter(radii, new Map(enumeration.full.capacity), enumeration.full.needTwo, enumeration.full.needThree, 4 * limit - demand)
  const found = new Map<string, AmpCandidate>()
  new AmpConfigEnumerator(radii, counts).runJob(job, (spots) => {
    if (!filter.passes(spots) || (full !== null && !full.passes(spots))) return
    const copy = spots.map((s) => ({ type: s.type, x: s.x, y: s.y }))
    const key = canonicalKey(copy)
    if (!found.has(key)) found.set(key, { key, spots: copy, room: filter.g0 + filter.g0Out, covered: filter.covered })
  })
  return [...found.values()]
}

function packCandidates(list: AmpCandidate[], counts: number[]): PackedCandidates {
  const amps = counts.reduce((a, b) => a + b, 0)
  const spots = new Int16Array(3 * amps * list.length)
  list.forEach((c, i) => c.spots.forEach((s, j) => spots.set([s.type, s.x, s.y], 3 * (amps * i + j))))
  return { amps, spots, room: Int32Array.from(list, (c) => c.room), covered: Int32Array.from(list, (c) => c.covered) }
}

function unpackCandidates(packed: PackedCandidates): AmpCandidate[] {
  const { amps, spots } = packed
  return Array.from(packed.room, (room, i) => {
    const list = Array.from({ length: amps }, (_, j) => {
      const at = 3 * (amps * i + j)
      return { type: spots[at], x: spots[at + 1], y: spots[at + 2] }
    })
    return { key: canonicalKey(list), spots: list, room, covered: packed.covered[i] }
  })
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
