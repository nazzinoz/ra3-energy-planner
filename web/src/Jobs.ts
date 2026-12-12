// Các việc nặng mà nhóm Web Worker chạy (không có bản Kotlin tương ứng: bên Kotlin chúng là thân các coroutine). Mỗi
// việc chỉ nhận và trả dữ liệu thuần để gửi qua postMessage, và không phụ thuộc worker nào chạy nó, nên chạy lại cùng
// tham số thì ra cùng kết quả (trừ việc dừng vì chạm giới hạn thời gian). Tham số đầu của mỗi việc là emit, để gửi
// tiến độ về giữa chừng; nơi gọi không truyền tham số này.
//
// Runner là thứ giao việc: SolverControl (Solver.ts) bọc một Exec để tạm dừng và dừng được, localRunner chạy ngay trên
// luồng đang gọi.
import type { Pool } from 'workerpool'
import type { AmpConfigJob } from './AmpConfigs.ts'
import { annealRun } from './Anneal.ts'
import { reduceAtAmpsOnce, reduceCentersRun } from './CenterReduce.ts'
import { minimizeCenters } from './Centers.ts'
import { enumerateAmpJob, type AmpEnumeration } from './CenterSweep.ts'
import { evaluateLayout, type Board, type Layout, type Piece, type PlacedCenter, type PlacedPiece } from './Model.ts'
import { Search, type SearchProgress } from './Search.ts'
import { BoundTimeout, zoneSplitBound, type ZoneSplitResult } from './ZoneBound.ts'
import { packZones, zoneCapacityBound } from './ZonePack.ts'

const EPS = 1e-9
const SEARCH_PROGRESS_MS = 300

export type Emit = (event: unknown) => void

// Sự kiện việc search gửi về: bố cục tốt hơn (đã chọn lại center) hoặc tiến độ kèm tốc độ (nút mỗi giây).
export type SearchEvent = { type: 'best'; energy: number; layout: Layout } | { type: 'progress'; progress: SearchProgress; rate: number }

class ReachedBound extends Error {}

export const JOBS = {
  annealRun: (_emit: Emit, pieces: Piece[], board: Board, run: number, iterations: number) => annealRun(pieces, board, run, iterations),

  reduceCentersRun: (_emit: Emit, start: Layout, board: Board, target: number, round: number, run: number, iterations: number, timeLimitMs: number) =>
    reduceCentersRun(start, board, target, round, run, iterations, timeLimitMs),

  reduceAtAmpsOnce: (
    _emit: Emit,
    pieces: Piece[],
    board: Board,
    amps: PlacedPiece[],
    startCenters: PlacedCenter[],
    target: number,
    iterations: number,
    timeLimitMs: number,
    seed: number,
  ) => reduceAtAmpsOnce(pieces, board, amps, startCenters, target, iterations, timeLimitMs, seed),

  minimizeCenters: (_emit: Emit, layout: Layout, board: Board) => minimizeCenters(layout, board),

  zoneCapacityBound: (_emit: Emit, pieces: Piece[]) => zoneCapacityBound(pieces),

  packZones: (_emit: Emit, pieces: Piece[], board: Board) => packZones(pieces, board),

  // Cận chia kho theo vùng, giới hạn timeLimitMs; timedOut khi hết giờ trước khi xong.
  zoneSplitBound: (_emit: Emit, pieces: Piece[], coveredStart: number, timeLimitMs: number): { result: ZoneSplitResult | null; timedOut: boolean } => {
    const deadline = Date.now() + timeLimitMs
    try {
      return { result: zoneSplitBound(pieces, coveredStart, () => Date.now() > deadline), timedOut: false }
    } catch (error) {
      if (error instanceof BoundTimeout) return { result: null, timedOut: true }
      throw error
    }
  },

  enumerateAmpJob: (_emit: Emit, enumeration: AmpEnumeration, job: AmpConfigJob) => enumerateAmpJob(enumeration, job),

  // Bộ duyệt chạy tuần tự trong một việc. Mỗi bố cục tốt hơn được chọn lại center rồi gửi về; chạm upperBound thì dừng
  // và trả về reached = true.
  search: (emit: Emit, pieces: Piece[], board: Board, bestEnergy: number, upperBound: number): { progress: SearchProgress | null; reached: boolean } => {
    let lastPost = 0
    let lastNodes = 0
    const search = new Search(pieces, board, {
      bestEnergy,
      upperBound,
      onBest: (_, layout) => {
        const minimized = minimizeCenters(layout, board)
        const energy = evaluateLayout(minimized).energy
        emit({ type: 'best', energy, layout: minimized } satisfies SearchEvent)
        if (energy >= upperBound - EPS) throw new ReachedBound()
      },
      onTick: (progress) => {
        const now = Date.now()
        if (now - lastPost < SEARCH_PROGRESS_MS) return
        const rate = lastPost > 0 ? (progress.nodes - lastNodes) / ((now - lastPost) / 1000) : 0
        emit({ type: 'progress', progress, rate } satisfies SearchEvent)
        lastPost = now
        lastNodes = progress.nodes
      },
    })
    try {
      return { progress: search.run(), reached: false }
    } catch (error) {
      if (error instanceof ReachedBound) return { progress: null, reached: true }
      throw error
    }
  },
}

export type Jobs = typeof JOBS
export type JobName = keyof Jobs
export type JobArgs<K extends JobName> = Parameters<Jobs[K]> extends [Emit, ...infer A] ? A : never
export type JobResult<K extends JobName> = ReturnType<Jobs[K]>

// Một việc đã giao: kết quả và cách huỷ.
export interface Task<T> {
  promise: Promise<T>
  cancel(): void
}

export type Exec = <K extends JobName>(name: K, args: JobArgs<K>, onEvent?: Emit) => Task<JobResult<K>>

// Lỗi run ném ra khi signal của việc đã bị huỷ.
export class Expired extends Error {
  constructor() {
    super('Việc bị huỷ vì hết giờ')
  }
}

export interface Runner {
  // Số việc nên giao cùng lúc để giữ mọi worker bận.
  readonly parallelism: number
  // signal bị huỷ thì việc bị huỷ và run ném Expired; runner không huỷ được giữa chừng thì chạy việc tới hết.
  run<K extends JobName>(name: K, args: JobArgs<K>, onEvent?: Emit, signal?: AbortSignal): Promise<JobResult<K>>
  // Đồng hồ tính bằng mili giây, không tính thời gian tạm dừng.
  now(): number
}

// Exec giao việc cho một nhóm worker của workerpool đã nạp worker.ts.
export function poolExec(pool: Pool): Exec {
  return (name, args, onEvent) => {
    const promise = pool.exec(name, args as unknown[], onEvent ? { on: onEvent } : undefined)
    return { promise, cancel: () => promise.cancel() }
  }
}

function callJob<K extends JobName>(name: K, emit: Emit, args: JobArgs<K>): JobResult<K> {
  return (JOBS[name] as (emit: Emit, ...rest: unknown[]) => JobResult<K>)(emit, ...args)
}

// Exec chạy việc ngay trên luồng đang gọi; không huỷ được giữa chừng.
export const localExec: Exec = (name, args, onEvent) => {
  const promise = new Promise<JobResult<typeof name>>((resolve) => resolve(callJob(name, onEvent ?? (() => {}), args)))
  return { promise, cancel: () => {} }
}

// Runner chạy mọi việc tuần tự trên luồng đang gọi, không tạm dừng hay huỷ được.
export const localRunner: Runner = {
  parallelism: 1,
  run: (name, args, onEvent) => localExec(name, args, onEvent).promise,
  now: () => Date.now(),
}

// Đăng ký các việc cho worker: thêm emit vào đầu tham số.
export function workerMethods(emit: Emit): Record<string, (...args: unknown[]) => unknown> {
  return Object.fromEntries(Object.keys(JOBS).map((name) => [name, (...args: unknown[]) => callJob(name as JobName, emit, args as never)]))
}
