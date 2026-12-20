// Một lượt tìm kiếm cho một cấu hình, theo ba giai đoạn:
// 1. seed: tính cận theo sức chứa vùng (dùng cận đã lưu nếu nó thấp hơn), lấy mốc ban đầu từ bố cục mồi, từ kết quả đã
//    lưu, từ bố cục dựng theo vùng amp (ZonePack.ts) và từ simulated annealing; mỗi bố cục này được dời refiner để bớt
//    center (CenterReduce.ts), trừ bố cục đã chạm cả cận trên năng lượng lẫn cận dưới số center;
// 2. bound: tính cận chia kho theo vùng (chỉ khi mọi amp giống nhau), có giới hạn thời gian;
// 3. search: duyệt theo phương pháp sinh.
// Dừng sớm và đánh dấu đã chứng minh khi bố cục tốt nhất chạm cận trên. Kết quả gửi ra qua callback post.
//
// runSolver là hàm async chạy trên luồng gọi (main thread của trang), chỉ chờ, so sánh và sắp xếp; mọi bước nặng là
// một việc của Jobs.ts giao qua SolverControl cho nhóm worker. Bộ duyệt chạy thành một việc tuần tự (chưa tách nhánh
// như Search.kt).
import { annealLayout } from './Anneal.ts'
import { reduceCenters } from './CenterReduce.ts'
import { centerLowerBoundAt } from './Centers.ts'
import { sweepCenters, type SweepState } from './CenterSweep.ts'
import { Expired, type Emit, type Exec, type JobArgs, type JobName, type JobResult, type Runner, type SearchEvent, type Task } from './Jobs.ts'
import { baseEnergyOf, boardFor, ceilingOf, evaluateLayout, fits, fitToBoard, toPieces, type Input, type Layout } from './Model.ts'
import type { SearchProgress } from './Search.ts'

const EPS = 1e-9
// Search cộng năng lượng theo thứ tự khác evaluateLayout, nên hai số của cùng một bố cục lệch nhau ở phần làm tròn.
const SEARCH_ENERGY_EPS = 1e-6
const BOUND_TIME_LIMIT_MS = 120_000
const CENTER_SWEEP_TIME_LIMIT_MS = 20 * 60_000

export type SolverMessage =
  | { type: 'progress'; phase: string; data: Record<string, number | boolean> }
  | { type: 'best'; energy: number; layout: Layout; source: string }
  | { type: 'bound'; upperBound: number; source: string; timedOut: boolean }
  | { type: 'done'; proven: boolean; provenBy: string; upperBound: number; upperBoundSource: string }
  | { type: 'error'; message: string }

export class Cancelled extends Error {
  constructor() {
    super('Lượt chạy đã bị dừng')
  }
}

// Giao việc qua một Exec, và cho trang tạm dừng hoặc dừng lượt chạy. Tạm dừng thì huỷ mọi việc đang chạy, tiếp tục thì
// giao lại đúng những việc đó: mỗi việc chạy lại cùng tham số ra cùng kết quả (trừ việc dừng vì chạm giới hạn thời
// gian), nên chỉ mất phần đã chạy dở. Dừng thì huỷ mọi việc và mọi lời gọi run đang chờ ném Cancelled. signal của một
// lời gọi run bị huỷ thì chỉ việc đó bị huỷ, và lời gọi ném Expired.
export class SolverControl implements Runner {
  readonly parallelism: number
  private readonly exec: Exec
  private readonly running = new Set<Task<unknown>>()
  private waiters: (() => void)[] = []
  private paused = false
  private pausedAt = 0
  private pausedTotal = 0
  cancelled = false

  constructor(exec: Exec, parallelism: number) {
    this.exec = exec
    this.parallelism = parallelism
  }

  get isPaused(): boolean {
    return this.paused
  }

  pause() {
    if (this.paused || this.cancelled) return
    this.paused = true
    this.pausedAt = Date.now()
    for (const task of this.running) task.cancel()
  }

  resume() {
    if (!this.paused) return
    this.paused = false
    this.pausedTotal += Date.now() - this.pausedAt
    this.wake()
  }

  cancel() {
    if (this.cancelled) return
    this.cancelled = true
    for (const task of this.running) task.cancel()
    this.wake()
  }

  // Đồng hồ không tính thời gian tạm dừng.
  now(): number {
    const current = Date.now()
    return current - this.pausedTotal - (this.paused ? current - this.pausedAt : 0)
  }

  // Chờ tới khi không còn tạm dừng; ném Cancelled nếu lượt đã bị dừng.
  async ready(): Promise<void> {
    while (this.paused && !this.cancelled) await new Promise<void>((resolve) => this.waiters.push(resolve))
    if (this.cancelled) throw new Cancelled()
  }

  async run<K extends JobName>(name: K, args: JobArgs<K>, onEvent?: Emit, signal?: AbortSignal): Promise<JobResult<K>> {
    for (;;) {
      await this.ready()
      if (signal?.aborted) throw new Expired()
      const task = this.exec(name, args, onEvent)
      // Không trả về giá trị của cancel(): EventTarget của Node ném lại promise bị reject mà listener trả về.
      const onAbort = () => {
        task.cancel()
      }
      signal?.addEventListener('abort', onAbort)
      this.running.add(task)
      try {
        return await task.promise
      } catch (error) {
        if (this.cancelled) throw new Cancelled()
        if (signal?.aborted) throw new Expired()
        if (this.paused) continue
        throw error
      } finally {
        this.running.delete(task)
        signal?.removeEventListener('abort', onAbort)
      }
    }
  }

  private wake() {
    const waiters = this.waiters
    this.waiters = []
    for (const resolve of waiters) resolve()
  }
}

export interface SolverOptions {
  // Bố cục mồi ở toạ độ bất kỳ, được đặt lên bản đồ bằng fitToBoard rồi đưa vào trước kết quả đã lưu.
  seedLayout?: Layout | null
  // Khi năng lượng đã chứng minh tối ưu mà số center còn trên cận dưới, chạy thêm sweepCenters trước khi kết thúc.
  centerSweep?: boolean
  sweepTimeLimitMs?: number
  // Trạng thái chạy dở của sweepCenters từ lần trước, và nơi nhận trạng thái mới để lưu.
  sweepState?: SweepState
  onSweepState?: (state: SweepState) => void
  // Cận trên đã biết từ kết quả đã lưu. Thấp hơn cận lượt tự tính thì lượt dùng nó để dừng sớm; bố cục nào vượt nó thì
  // nó sai và bị bỏ.
  knownBound?: { upperBound: number; source: string } | null
}

// Mọi bố cục nằm trên bản đồ của cấp căn cứ (boardFor). Lỗi khác Cancelled được gửi bằng message error; Cancelled thì
// ném ra cho nơi gọi.
export async function runSolver(
  input: Input,
  savedLayout: Layout | null,
  control: SolverControl,
  options: SolverOptions,
  post: (message: SolverMessage) => void,
): Promise<void> {
  const pieces = toPieces(input)
  const board = boardFor(input.baseLevel)
  const ceiling = ceilingOf(pieces)
  const baseEnergy = baseEnergyOf(pieces)
  const amps = pieces.filter((p) => p.kind === 'amp')
  let bestEnergy = -1
  let bestLayout: Layout | null = null
  // Cận lượt tự tính, cận đã biết, và cận đang dùng là cận thấp hơn trong hai cận đó.
  let computedBound = ceiling
  let computedSource = 'ceiling'
  let known = options.knownBound != null && options.knownBound.upperBound < ceiling - EPS ? options.knownBound : null
  let upperBound = ceiling
  let upperBoundSource = 'ceiling'

  // Tính lại cận đang dùng; trả về true khi nó đổi.
  const refreshBound = () => {
    if (known !== null && bestEnergy > known.upperBound + EPS) known = null
    const useKnown = known !== null && known.upperBound < computedBound - EPS
    const bound = useKnown ? known!.upperBound : computedBound
    const source = useKnown ? known!.source : computedSource
    const changed = bound !== upperBound || source !== upperBoundSource
    upperBound = bound
    upperBoundSource = source
    return changed
  }

  const progress = (phase: string, data: Record<string, number | boolean> = {}) =>
    post({ type: 'progress', phase, data: { ...data, best: bestEnergy, ceiling, baseEnergy } })

  const accept = (layout: Layout, source: string) => {
    bestEnergy = evaluateLayout(layout).energy
    bestLayout = layout
    post({ type: 'best', energy: bestEnergy, layout, source })
    if (refreshBound()) post({ type: 'bound', upperBound, source: upperBoundSource, timedOut: false })
  }

  const improves = (layout: Layout) => {
    if (!fits(layout, board)) return null
    const evaluation = evaluateLayout(layout)
    return evaluation.inactive > 0 || evaluation.energy <= bestEnergy + EPS ? null : evaluation
  }

  // Bố cục từ nguồn khác bộ duyệt được dời cả refiner để bớt center (CenterReduce.ts), việc này có thể làm năng lượng
  // tăng thêm. Bố cục đã chạm cả cận trên năng lượng lẫn cận dưới số center thì không còn gì để giảm, nên nhận luôn. Bố
  // cục từ bộ duyệt đã được chọn lại center trong worker.
  const offerBest = async (layout: Layout, source: string) => {
    const evaluation = improves(layout)
    if (evaluation === null) return
    if (evaluation.energy >= upperBound - EPS && layout.centers.length <= centerLowerBoundAt(input, evaluation.energy)) {
      accept(layout, source)
      return
    }
    post({ type: 'progress', phase: 'reduce', data: { best: evaluation.energy, ceiling, baseEnergy } })
    accept(await reduceCenters(control, layout, board), source)
  }

  const sweepCentersPhase = async () => {
    const layout = bestLayout
    if (layout === null) return
    const lowerBound = centerLowerBoundAt(input, bestEnergy)
    if (layout.centers.length <= lowerBound) return
    await sweepCenters(control, pieces, board, layout, lowerBound, options.sweepTimeLimitMs ?? CENTER_SWEEP_TIME_LIMIT_MS, {
      resume: options.sweepState,
      onProgress: (p) => progress('centers', { limit: p.limit, candidates: p.candidates, tried: p.tried, centers: p.centers, lowerBound: p.lowerBound }),
      onBetter: (better) => {
        bestLayout = better
        post({ type: 'best', energy: evaluateLayout(better).energy, layout: better, source: 'center-sweep' })
      },
      onState: options.onSweepState,
    })
  }

  const finishIfReached = async () => {
    if (bestEnergy < upperBound - EPS) return false
    // Bố cục mồi đã tối ưu được nhận mà không qua việc nào của worker, nên phải tự chờ ở đây để lượt đang tạm dừng không
    // báo done.
    await control.ready()
    if (options.centerSweep) await sweepCentersPhase()
    post({ type: 'done', proven: true, provenBy: upperBoundSource, upperBound, upperBoundSource })
    return true
  }

  try {
    // Giai đoạn 1: mốc ban đầu. Cận theo sức chứa vùng tính nhanh, và phải có trước khi xét bố cục mồi thì offerBest mới
    // biết bố cục đó đã tối ưu hay chưa.
    const capacityBound = await control.run('zoneCapacityBound', [pieces])
    if (capacityBound !== null && capacityBound < computedBound - EPS) {
      computedBound = capacityBound
      computedSource = 'zone-capacity'
    }
    if (refreshBound()) post({ type: 'bound', upperBound, source: upperBoundSource, timedOut: false })
    const seed = options.seedLayout ? fitToBoard(options.seedLayout, board) : null
    if (seed !== null) await offerBest(seed, 'seed')
    if (savedLayout !== null) await offerBest(savedLayout, 'saved')
    if (await finishIfReached()) return
    progress('pack')
    const packed = await control.run('packZones', [pieces, board])
    if (packed !== null) await offerBest(packed, 'zone-pack')
    if (await finishIfReached()) return
    progress('seed', { run: 0, runs: 8 })
    const seeded = await annealLayout(control, pieces, board, 8, 1_000_000, (run, runs) => progress('seed', { run, runs }))
    await offerBest(seeded, 'anneal')
    if (await finishIfReached()) return

    // Giai đoạn 2: cận chia kho theo vùng.
    if (amps.length > 0 && amps.every((a) => a.id === amps[0].id && a.level === amps[0].level)) {
      progress('bound')
      const covered = Math.round((bestEnergy - baseEnergy) / (amps[0].value - 1))
      const { result, timedOut } = await control.run('zoneSplitBound', [pieces, covered, BOUND_TIME_LIMIT_MS])
      if (result !== null && result.upperBound < computedBound) {
        computedBound = result.upperBound
        computedSource = 'zone-split'
      }
      refreshBound()
      post({ type: 'bound', upperBound, source: upperBoundSource, timedOut })
      if (await finishIfReached()) return
    }

    // Giai đoạn 3: duyệt theo phương pháp sinh.
    const searchProgress = (p: SearchProgress, rate: number) =>
      post({
        type: 'progress',
        phase: 'search',
        data: {
          nodes: p.nodes,
          doneLog: p.doneLog,
          totalLog: p.totalLog,
          ceiling: p.ceiling,
          ...(p.completed ? { completed: true } : {}),
          best: bestEnergy,
          baseEnergy,
          upperBound,
          rate,
        },
      })
    const onSearchEvent = (event: unknown) => {
      const e = event as SearchEvent
      if (e.type === 'progress') searchProgress(e.progress, e.rate)
      else if (improves(e.layout) !== null) accept(e.layout, 'search')
    }
    for (;;) {
      const boundUsed = upperBound
      const search = await control.run('search', [pieces, board, bestEnergy, upperBound], onSearchEvent)
      if (search.reached) {
        if (await finishIfReached()) return
        // Bộ duyệt dừng vì ra bố cục vượt cận đã biết: cận đó sai và đã bị bỏ, nên duyệt lại với cận lượt tự tính.
        if (upperBound !== boundUsed) continue
        throw new Error('Bộ duyệt báo chạm cận trên nhưng không có bố cục nào được nhận')
      }
      searchProgress(search.progress!, 0)
      if (await finishIfReached()) return
      // Duyệt hết cây mà không bố cục nào vượt bestEnergy, nên bestEnergy chính là cận trên. Chưa nhận bố cục nào, hay bộ
      // duyệt đã gặp bố cục tốt hơn mà lượt không nhận, thì không ghi được cận đó.
      if (bestLayout === null) throw new Error('Bộ duyệt đã duyệt hết nhưng lượt chưa nhận bố cục nào')
      if (search.progress!.best > bestEnergy + SEARCH_ENERGY_EPS) {
        throw new Error(`Bộ duyệt gặp bố cục ${search.progress!.best} nhưng lượt chỉ nhận tới ${bestEnergy}`)
      }
      upperBound = bestEnergy
      upperBoundSource = 'exhaustive'
      // Gửi cận trước bước thử cách đặt amp, để lượt bị dừng giữa bước đó vẫn ghi được là đã chứng minh.
      post({ type: 'bound', upperBound, source: upperBoundSource, timedOut: false })
      await finishIfReached()
      return
    }
  } catch (error) {
    if (error instanceof Cancelled) throw error
    post({ type: 'error', message: error instanceof Error ? (error.stack ?? error.message) : String(error) })
  }
}
