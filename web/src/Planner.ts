// Quản lý lượt chạy (chạy, tạm dừng, tiếp tục, dừng) và lưu bố cục tốt nhất của mỗi cấu hình vào IndexedDB qua
// Storage.ts, khoá theo resultKey. Quy tắc ghi nằm ở mergeResult. Trạng thái đưa cho giao diện qua signal, bố cục mồi
// nhận từ trang, và trạng thái chạy dở của bước thử cách đặt amp được lưu để lần sau chạy tiếp từ đó.
import { signal } from '@preact/signals'
import { centerLowerBoundAt } from './Centers.ts'
import type { SweepState } from './CenterSweep.ts'
import { UserError } from './Errors.ts'
import type { Exec } from './Jobs.ts'
import { parseInput, parseLayout } from './JsonCodec.ts'
import {
  ASSUMPTIONS,
  BUILDING_BY_ID,
  baseEnergyOf,
  boardFor,
  ceilingOf,
  evaluateLayout,
  fits,
  layoutToText,
  requiredStage,
  resultKey,
  toPieces,
  validateInput,
  type BuildingInput,
  type Evaluation,
  type Input,
  type Layout,
} from './Model.ts'
import { Cancelled, runSolver, SolverControl, type SolverMessage } from './Solver.ts'
import { itemId, StorageFull, type Storage } from './Storage.ts'

const EPS = 1e-9
const DATA_SOURCE =
  'Arknights CN gamedata (ArknightsAssets/ArknightsGamedata cn/), topic sandbox_2; English names from ArknightsAssets/ArknightsGamedata en/'
// Tăng khi đổi thuật toán của CenterSweep.ts làm trạng thái cũ không dùng lại được nữa.
const SWEEP_STATE_VERSION = 1
const SWEEP_SAVE_MS = 10_000

const round6 = (x: number) => Math.round(x * 1e6) / 1e6

export type RunStatus = 'running' | 'paused' | 'done' | 'stopped' | 'error'

export interface BestLayout {
  energy: number
  layout: Layout
  source: string
  evaluation: Evaluation
}

export interface RunState {
  key: string
  input: Input
  status: RunStatus
  phase: string
  progress: Record<string, number | boolean> | null
  // Tiến độ gần nhất của bộ duyệt. Bước thử cách đặt amp chạy sau đó ghi đè progress, nên phải giữ riêng.
  searchProgress: Record<string, number | boolean> | null
  best: BestLayout | null
  ceiling: number
  baseEnergy: number
  proven: boolean
  provenBy: string | null
  upperBound: number
  upperBoundSource: string
  boundTimedOut?: boolean
  error?: string
}

// Cùng hình dạng với file kết quả trong .local/results/ mà server Kotlin cũ ghi ra, nên nhập được cả file đó.
export interface SavedResult {
  key: string
  buildings: (BuildingInput & { name: string })[]
  baseLevel: number
  energy: number
  baseEnergy: number
  ceiling: number
  upperBound: number
  upperBoundSource: string
  gap: number
  proven: boolean
  provenBy: string | null
  centers: number
  centersLowerBound: number
  centersProven: boolean
  layout: Layout
  layoutText: string[]
  search: { nodes: number; doneLog10: number | null; totalLog10: number | null }
  assumptions: string[]
  dataSource: string
  updatedAt: string
}

interface StoredSweep {
  version: number
  state: SweepState
}

interface Current {
  key: string
  control: SolverControl
  state: RunState
  detached: boolean
  task: Promise<void>
  sweep: SweepState | null
  sweepSaved: SweepState | null
  sweepSavedAt: number
  sweepTimer: ReturnType<typeof setTimeout> | null
}

// Bố cục của cấu hình mặc định, ở màn RA cấp căn cứ yêu cầu hoặc màn RA cao hơn, trong layouts/. Mỗi file là một danh sách bố cục cùng năng lượng và cùng số center; bố
// cục đầu là bố cục mồi khi trang không có bố cục mồi user dán vào, cả danh sách là các bố cục mẫu để user lật qua chọn.
const LAYOUT_FILES = import.meta.glob<{ levels: number[]; buildings: unknown; layouts: unknown[] }>('../../layouts/*.json', {
  eager: true,
  import: 'default',
})

export function sampleLayouts(key: string): Layout[] {
  for (const name of Object.keys(LAYOUT_FILES).sort()) {
    const file = LAYOUT_FILES[name]
    try {
      if (resultKey(parseInput({ baseLevel: file.levels[0], buildings: file.buildings })) === key) return file.layouts.map(parseLayout)
    } catch {
      // File hỏng thì bỏ qua.
    }
  }
  return []
}

export function sampleLayout(key: string): Layout | null {
  return sampleLayouts(key)[0] ?? null
}

// Bố cục có đúng bộ công trình (loại và cấp) của cấu hình.
export function samePieces(layout: Layout, input: Input): boolean {
  const ofLayout = layout.pieces.map((p) => `${p.id}@${p.level}`).sort()
  const ofInput = toPieces(input).map((p) => `${p.id}@${p.level}`).sort()
  return ofLayout.length === ofInput.length && ofLayout.every((x, i) => x === ofInput[i])
}

// Bố cục có hai công trình hay center nằm chung một ô. evaluateLayout vẫn tính từng công trình chồng lên nhau, nên bố cục
// từ ngoài vào (nhập file, link chia sẻ, bố cục mồi) phải qua bước kiểm tra này.
export function hasOverlap(layout: Layout): boolean {
  const cells = [...layout.pieces, ...layout.centers].map((c) => `${c.x},${c.y}`)
  return new Set(cells).size !== cells.length
}

function parseLayoutOrNull(element: unknown): Layout | null {
  try {
    return parseLayout(element)
  } catch {
    return null
  }
}

// Cận trên chỉ phụ thuộc cấu hình, nên lượt mới bắt đầu từ cận của kết quả đã lưu, kể cả khi kết quả đó chưa proven,
// miễn là cận nằm giữa năng lượng đã lưu và mức trần. Cờ proven thì gắn với năng lượng đã lưu, mà lượt có thể tìm ra
// năng lượng cao hơn, nên lượt mới bắt đầu với proven là false; cùng năng lượng thì mergeResult giữ cờ đã lưu.
export function newRunState(input: Input, saved: SavedResult | null): RunState {
  const pieces = toPieces(input)
  const ceiling = ceilingOf(pieces)
  const savedBound = saved !== null && saved.upperBound <= ceiling + EPS && saved.upperBound >= saved.energy - EPS
  return {
    key: resultKey(input),
    input,
    status: 'running',
    phase: 'seed',
    progress: null,
    searchProgress: null,
    best: null,
    ceiling,
    baseEnergy: baseEnergyOf(pieces),
    proven: false,
    provenBy: null,
    upperBound: savedBound ? saved.upperBound : ceiling,
    upperBoundSource: savedBound ? saved.upperBoundSource : 'ceiling',
  }
}

// Kết quả cần ghi khi lượt có trạng thái run: không ghi đè kết quả đã lưu
// có năng lượng cao hơn (trả về null), cùng năng lượng mà bố cục đã lưu không nhiều center hơn thì giữ bố cục đã lưu (bố
// cục user tự dời, xoay hay lật không bị lượt sau thay mất), giữ cờ proven nếu kết quả đã lưu đã chứng minh cùng mức năng
// lượng, giữ cận trên đã lưu theo boundOf và ghi proven khi bố cục chạm cận trên.
export function mergeResult(previous: SavedResult | null, run: RunState, now: Date = new Date()): SavedResult | null {
  const best = run.best
  if (best === null) return null
  const previousEnergy = previous?.energy ?? null
  if (previousEnergy !== null && previousEnergy > best.energy + EPS) return null
  let previousLayout = previous ? parseLayoutOrNull(previous.layout) : null
  if (previousLayout !== null && !fits(previousLayout, boardFor(run.input.baseLevel))) previousLayout = null
  const sameEnergy = previousEnergy !== null && Math.abs(previousEnergy - best.energy) < EPS
  const layout = sameEnergy && previousLayout !== null && previousLayout.centers.length <= best.layout.centers.length ? previousLayout : best.layout
  const { upperBound, upperBoundSource } = boundOf(previous, run)
  // Bố cục chạm cận trên thì ghi proven ngay, không chờ lượt báo done: lượt có thể còn chạy bước thử cách đặt amp rất lâu
  // sau đó, hoặc bị tạm dừng hay dừng giữa chừng.
  const reachedBound = best.energy >= upperBound - EPS
  const proven = run.proven || reachedBound || (previous?.proven === true && sameEnergy)
  const provenBy = proven ? (run.provenBy ?? (reachedBound ? upperBoundSource : previous?.provenBy) ?? null) : null
  const centersLowerBound = centerLowerBoundAt(run.input, best.energy)
  const progress = run.searchProgress ?? {}
  return {
    key: run.key,
    buildings: run.input.buildings.map((b) => ({ ...b, name: BUILDING_BY_ID.get(b.id)!.name })),
    baseLevel: run.input.baseLevel,
    energy: round6(best.energy),
    baseEnergy: round6(run.baseEnergy),
    ceiling: round6(run.ceiling),
    upperBound: round6(upperBound),
    upperBoundSource,
    gap: round6(upperBound - best.energy),
    proven,
    provenBy,
    centers: layout.centers.length,
    centersLowerBound,
    centersProven: evaluateLayout(layout).inactive === 0 && layout.centers.length === centersLowerBound,
    layout,
    layoutText: layoutToText(layout),
    search: {
      nodes: typeof progress.nodes === 'number' ? progress.nodes : 0,
      doneLog10: typeof progress.doneLog === 'number' ? progress.doneLog : null,
      totalLog10: typeof progress.totalLog === 'number' ? progress.totalLog : null,
    },
    assumptions: ASSUMPTIONS,
    dataSource: DATA_SOURCE,
    updatedAt: now.toISOString(),
  }
}

// Bố cục mở từ link chia sẻ so với kết quả đã lưu của cùng cấu hình: new khi chưa có kết quả; better khi năng lượng cao
// hơn, hoặc cùng năng lượng mà ít center hơn; same khi cùng năng lượng và cùng số center; còn lại là worse.
export type SharedVerdict = 'new' | 'better' | 'same' | 'worse'

// Năng lượng làm tròn như khi ghi kết quả, để so cùng sai số với mergeResult.
export function sharedVerdict(previous: SavedResult | null, energy: number, centers: number): SharedVerdict {
  if (previous === null) return 'new'
  const rounded = round6(energy)
  if (Math.abs(rounded - previous.energy) >= EPS) return rounded > previous.energy ? 'better' : 'worse'
  return centers < previous.centers ? 'better' : centers === previous.centers ? 'same' : 'worse'
}

// Cận trên chỉ phụ thuộc cấu hình, không phụ thuộc bố cục, nên cận của kết quả đã lưu thấp hơn cận của lượt thì dùng cận
// đã lưu, trừ khi bố cục tốt nhất của lượt vượt cận đó (cận đã lưu sai). Cận của lượt cũng có thể là cận sai lấy từ kết
// quả đã lưu, khi lượt chưa kịp gửi cận mới; bố cục vượt nó thì lấy mức trần.
function boundOf(previous: SavedResult | null, run: RunState): { upperBound: number; upperBoundSource: string } {
  if (previous !== null && run.best !== null && previous.upperBound < run.upperBound - EPS && previous.upperBound >= run.best.energy - EPS) {
    return { upperBound: previous.upperBound, upperBoundSource: previous.upperBoundSource }
  }
  if (run.best !== null && run.best.energy > run.upperBound + EPS) return { upperBound: run.ceiling, upperBoundSource: 'ceiling' }
  return { upperBound: run.upperBound, upperBoundSource: run.upperBoundSource }
}

// Lượt nhập hay lưu bố cục chia sẻ lấy cận theo boundOf; bố cục chạm cận đó thì ghi proven, provenBy là nguồn của cận.
function keepSavedBound(state: RunState, previous: SavedResult | null) {
  const { upperBound, upperBoundSource } = boundOf(previous, state)
  state.upperBound = upperBound
  state.upperBoundSource = upperBoundSource
  if (state.proven || state.best === null || state.best.energy < state.upperBound - EPS) return
  state.proven = true
  state.provenBy = state.upperBoundSource
}

// Kết quả đã lưu có bố cục không đọc được, hay có hai thứ chung một ô (ghi từ trước khi có hasOverlap), thì năng lượng
// ghi trong đó không đáng tin, coi như chưa có kết quả.
export function trusted(saved: SavedResult | undefined): SavedResult | null {
  if (saved === undefined) return null
  const layout = parseLayoutOrNull(saved.layout)
  return layout === null || hasOverlap(layout) ? null : saved
}

const byLevelThenKey = (a: SavedResult, b: SavedResult) => a.baseLevel - b.baseLevel || (a.key < b.key ? -1 : a.key > b.key ? 1 : 0)

export class Planner {
  // Lượt đang chạy hoặc vừa xong; null khi chưa chạy lượt nào.
  readonly run = signal<RunState | null>(null)
  readonly results = signal<SavedResult[]>([])
  // Số byte cần giải phóng khi lần ghi gần nhất vượt giới hạn mà không tự xoá đủ; null khi không vướng.
  readonly storageFull = signal<number | null>(null)
  private readonly storage: Storage
  private readonly exec: Exec
  private readonly parallelism: number
  private current: Current | null = null
  private queue: Promise<void> = Promise.resolve()

  constructor(storage: Storage, exec: Exec, parallelism: number) {
    this.storage = storage
    this.exec = exec
    this.parallelism = parallelism
  }

  async load() {
    await this.storage.load()
    this.results.value = (await this.storage.readAll<SavedResult>('result')).sort(byLevelThenKey)
  }

  // Chờ mọi lần ghi đã xếp hàng xong.
  flush(): Promise<void> {
    return this.queue
  }

  // Cấu hình không hợp lệ hoặc bố cục mồi không khớp bộ công trình thì ném lỗi, lượt đang chạy vẫn chạy tiếp.
  async start(input: Input, sweepTimeLimitMs: number, seedLayout: Layout | null = null) {
    const errors = validateInput(input)
    if (errors.length > 0) throw new UserError('input-invalid', { errors })
    if (seedLayout !== null && !samePieces(seedLayout, input)) throw new UserError('seed-pieces-mismatch')
    if (seedLayout !== null && hasOverlap(seedLayout)) throw new UserError('layout-overlap')
    await this.stop()
    const key = resultKey(input)
    const saved = trusted(await this.storage.read<SavedResult>('result', key))
    const stored = await this.storage.read<StoredSweep>('sweep', key)
    const current: Current = {
      key,
      control: new SolverControl(this.exec, this.parallelism),
      state: newRunState(input, saved),
      detached: false,
      task: Promise.resolve(),
      sweep: null,
      sweepSaved: null,
      sweepSavedAt: Date.now(),
      sweepTimer: null,
    }
    this.current = current
    this.run.value = current.state
    current.task = runSolver(
      input,
      saved ? parseLayoutOrNull(saved.layout) : null,
      current.control,
      {
        seedLayout: seedLayout ?? sampleLayout(key),
        centerSweep: true,
        sweepTimeLimitMs,
        sweepState: stored?.version === SWEEP_STATE_VERSION ? stored.state : undefined,
        onSweepState: (state) => this.onSweepState(current, state),
        knownBound: { upperBound: current.state.upperBound, source: current.state.upperBoundSource },
      },
      (message) => this.onMessage(current, message),
    ).catch((error) => {
      if (!(error instanceof Cancelled)) throw error
    })
  }

  pause() {
    const current = this.current
    if (current === null || current.state.status !== 'running') return
    current.control.pause()
    this.update(current, { status: 'paused' })
    this.saveSweep(current)
    this.saveResult(current)
  }

  resume() {
    const current = this.current
    if (current === null || current.state.status !== 'paused') return
    this.update(current, { status: 'running' })
    current.control.resume()
  }

  async stop() {
    const current = this.current
    if (current === null || current.detached || (current.state.status !== 'running' && current.state.status !== 'paused')) return
    current.detached = true
    current.control.cancel()
    await current.task
    this.update(current, { status: 'stopped' })
    this.saveSweep(current)
    this.saveResult(current)
    await this.flush()
  }

  // Xoá các mục user chọn, rồi ghi lại những gì lần trước không ghi được vì vượt giới hạn.
  async removeItems(ids: string[]) {
    await this.storage.remove(ids)
    this.results.value = this.results.value.filter((r) => !ids.includes(itemId('result', r.key)))
    if (this.storageFull.value === null) return
    this.storageFull.value = null
    const current = this.current
    if (current === null) return
    current.sweepSaved = null
    this.saveSweep(current)
    this.saveResult(current)
  }

  exportResults(): string {
    return JSON.stringify(this.results.value, null, 2)
  }

  // Nhập một kết quả hoặc một mảng kết quả cùng dạng file xuất ra. Chỉ tin cấu hình và bố cục: năng lượng và khoá tính
  // lại, cờ proven trong file chỉ giữ khi năng lượng ghi trong file khớp năng lượng tính lại, file có provenBy và cận trên
  // của file nằm giữa năng lượng tính lại và mức trần (bố cục chạm cận trên thì vẫn ghi proven, xem keepSavedBound). Bỏ
  // qua kết quả có cấu hình không hợp lệ hay bố cục không nằm gọn trên bản đồ, có hai thứ chung một ô, không khớp bộ
  // công trình hoặc có refiner tắt. File không phải JSON thì ném UserError import-not-json.
  async importResults(text: string): Promise<{ imported: number; skipped: number }> {
    let json: unknown
    try {
      json = JSON.parse(text)
    } catch {
      throw new UserError('import-not-json')
    }
    let imported = 0
    let skipped = 0
    for (const raw of Array.isArray(json) ? json : [json]) {
      const item = typeof raw === 'object' && raw !== null ? (raw as Record<string, unknown>) : {}
      // File kết quả không ghi màn RA, nên lấy màn thấp nhất mà cấu hình cần.
      const parsed = parseInput({ baseLevel: item.baseLevel, buildings: item.buildings })
      const input = { ...parsed, stage: requiredStage(parsed.baseLevel, parsed.buildings.map((b) => b.id)) }
      const layout = parseLayoutOrNull(item.layout)
      if (
        layout === null ||
        validateInput(input).length > 0 ||
        !samePieces(layout, input) ||
        !fits(layout, boardFor(input.baseLevel)) ||
        hasOverlap(layout)
      ) {
        skipped++
        continue
      }
      // evaluateLayout ném lỗi khi gặp mã công trình lạ, nên chỉ gọi sau khi samePieces đã loại bố cục như vậy.
      const evaluation = evaluateLayout(layout)
      if (evaluation.inactive > 0) {
        skipped++
        continue
      }
      const state: RunState = {
        ...newRunState(input, null),
        status: 'done',
        best: { energy: evaluation.energy, layout, source: 'import', evaluation },
      }
      // Cận trên trong file phải nằm giữa năng lượng tính lại và mức trần; file ghi cận nằm ngoài khoảng đó là file tự
      // mâu thuẫn, nên cờ proven của nó cũng không được tin.
      const bound = item.upperBound
      const boundValid =
        typeof bound === 'number' && bound >= evaluation.energy - 1e-6 && bound <= state.ceiling + 1e-6 && typeof item.upperBoundSource === 'string'
      const claimed =
        typeof item.energy === 'number' &&
        Math.abs(item.energy - evaluation.energy) < 1e-6 &&
        item.proven === true &&
        typeof item.provenBy === 'string' &&
        boundValid
      if (claimed) {
        state.proven = true
        state.provenBy = item.provenBy as string
        // Cận trong file có thể thấp hơn năng lượng tính lại một chút do làm tròn; boundOf coi cận như vậy là cận sai.
        state.upperBound = Math.max(bound as number, evaluation.energy)
        state.upperBoundSource = item.upperBoundSource as string
      }
      const previous = trusted(await this.storage.read<SavedResult>('result', state.key))
      keepSavedBound(state, previous)
      const merged = mergeResult(previous, state)
      if (merged !== null) await this.writeResult(merged)
      imported++
    }
    return { imported, skipped }
  }

  // Nhập các file user chọn. Chỉ có một file thì lỗi của file đó ném ra như importResults, để trang nói rõ lý do. Nhiều
  // file thì bỏ qua file không đọc được hay không phải JSON, đếm vào badFiles, rồi nhập tiếp. Lỗi khi ghi kết quả thì
  // luôn ném ra.
  async importFiles(files: Pick<File, 'text'>[]): Promise<{ imported: number; skipped: number; badFiles: number }> {
    if (files.length === 1) return { ...(await this.importResults(await files[0].text())), badFiles: 0 }
    const total = { imported: 0, skipped: 0, badFiles: 0 }
    for (const file of files) {
      const text = await file.text().catch(() => null)
      if (text === null) {
        total.badFiles++
        continue
      }
      try {
        const counts = await this.importResults(text)
        total.imported += counts.imported
        total.skipped += counts.skipped
      } catch (error) {
        if (!(error instanceof UserError) || error.code !== 'import-not-json') throw error
        total.badFiles++
      }
    }
    return total
  }

  // Thay bố cục của kết quả đã lưu bằng bố cục user dời, xoay hay lật trên trang. Chỉ nhận bố cục đúng bộ công trình,
  // nằm gọn trên bản đồ, không có hai thứ chung một ô, cùng năng lượng và cùng số center với bố cục đã lưu, nên các trường khác của kết quả giữ nguyên.
  async saveLayout(key: string, layout: Layout): Promise<SavedResult> {
    const task = this.queue.then(async () => {
      const previous = await this.storage.read<SavedResult>('result', key)
      if (previous === undefined) throw new UserError('saved-result-missing')
      const input = parseInput({ baseLevel: previous.baseLevel, buildings: previous.buildings })
      const evaluation = evaluateLayout(layout)
      if (!samePieces(layout, input) || !fits(layout, boardFor(previous.baseLevel))) throw new UserError('layout-outside-board')
      if (hasOverlap(layout)) throw new UserError('layout-overlap')
      if (evaluation.inactive > 0 || Math.abs(evaluation.energy - previous.energy) > 1e-6 || layout.centers.length !== previous.centers) {
        throw new UserError('layout-changed')
      }
      const result: SavedResult = { ...previous, layout, layoutText: layoutToText(layout), updatedAt: new Date().toISOString() }
      await this.writeResult(result)
      return result
    })
    this.queue = task.then(
      () => undefined,
      (error: unknown) => {
        if (error instanceof StorageFull) this.storageFull.value = error.need
      },
    )
    return task
  }

  // Lưu bố cục mở từ link chia sẻ, giống nhập một kết quả từ file: năng lượng tính lại, cờ proven không đi theo link mà
  // chỉ có khi bố cục chạm cận trên (xem keepSavedBound). Bố cục new
  // hay better (xem sharedVerdict) thì ghi qua mergeResult; same thì thay bố cục và giữ các trường khác như saveLayout;
  // worse thì từ chối, không ghi gì.
  async saveShared(input: Input, layout: Layout): Promise<SavedResult> {
    const task = this.queue.then(async () => {
      const errors = validateInput(input)
      if (errors.length > 0) throw new UserError('input-invalid', { errors })
      if (!samePieces(layout, input) || !fits(layout, boardFor(input.baseLevel))) throw new UserError('layout-outside-board')
      if (hasOverlap(layout)) throw new UserError('layout-overlap')
      const evaluation = evaluateLayout(layout)
      if (evaluation.inactive > 0) throw new UserError('layout-inactive')
      const previous = trusted(await this.storage.read<SavedResult>('result', resultKey(input)))
      const verdict = sharedVerdict(previous, evaluation.energy, layout.centers.length)
      if (verdict === 'worse') throw new UserError('share-saved-better')
      if (verdict === 'same') {
        const result: SavedResult = { ...previous!, layout, layoutText: layoutToText(layout), updatedAt: new Date().toISOString() }
        await this.writeResult(result)
        return result
      }
      // Năng lượng làm tròn như sharedVerdict, để mergeResult không xét khác với sharedVerdict.
      const state: RunState = {
        ...newRunState(input, null),
        status: 'done',
        best: { energy: round6(evaluation.energy), layout, source: 'share', evaluation },
      }
      keepSavedBound(state, previous)
      const merged = mergeResult(previous, state)
      if (merged === null) throw new UserError('share-saved-better')
      await this.writeResult(merged)
      return merged
    })
    this.queue = task.then(
      () => undefined,
      (error: unknown) => {
        if (error instanceof StorageFull) this.storageFull.value = error.need
      },
    )
    return task
  }

  private update(current: Current, patch: Partial<RunState>) {
    current.state = { ...current.state, ...patch }
    if (this.current === current) this.run.value = current.state
  }

  private onMessage(current: Current, message: SolverMessage) {
    if (this.current !== current || current.detached) return
    switch (message.type) {
      case 'progress':
        this.update(current, { phase: message.phase, progress: message.data, ...(message.phase === 'search' ? { searchProgress: message.data } : {}) })
        break
      case 'best':
        this.update(current, {
          best: { energy: message.energy, layout: message.layout, source: message.source, evaluation: evaluateLayout(message.layout) },
        })
        this.saveResult(current)
        break
      case 'bound':
        this.update(current, { upperBound: message.upperBound, upperBoundSource: message.source, boundTimedOut: message.timedOut })
        // Bố cục chạm cận là đã chứng minh xong, nên ghi ngay: bước thử cách đặt amp sau đó có thể chạy lâu, và đóng trang
        // giữa chừng thì không có message done.
        if (current.state.best !== null && current.state.best.energy >= message.upperBound - EPS) this.saveResult(current)
        break
      case 'done':
        this.update(current, {
          status: 'done',
          proven: message.proven,
          provenBy: message.provenBy,
          upperBound: message.upperBound,
          upperBoundSource: message.upperBoundSource,
        })
        this.saveSweep(current)
        this.saveResult(current)
        this.enqueue(() => this.dropFinishedSweep(current))
        break
      case 'error':
        this.update(current, { status: 'error', error: message.message })
        break
    }
  }

  // Ghi trạng thái chạy dở tối đa mỗi SWEEP_SAVE_MS một lần; trạng thái tới sớm hơn thì hẹn ghi bù khi đủ thời gian.
  private onSweepState(current: Current, state: SweepState) {
    current.sweep = state
    const wait = current.sweepSavedAt + SWEEP_SAVE_MS - Date.now()
    if (wait <= 0) this.saveSweep(current)
    else if (current.sweepTimer === null) {
      current.sweepTimer = setTimeout(() => {
        current.sweepTimer = null
        if (!current.detached) this.saveSweep(current)
      }, wait)
    }
  }

  private saveSweep(current: Current) {
    const state = current.sweep
    if (state === null || state === current.sweepSaved) return
    current.sweepSaved = state
    current.sweepSavedAt = Date.now()
    this.enqueue(() => this.storage.write('sweep', current.key, { version: SWEEP_STATE_VERSION, state } satisfies StoredSweep))
  }

  // Lượt xong mà bố cục đã chạm cận dưới số center thì trạng thái chạy dở không còn dùng tới.
  private async dropFinishedSweep(current: Current) {
    const best = current.state.best
    if (best === null || best.layout.centers.length > centerLowerBoundAt(current.state.input, best.energy)) return
    await this.storage.remove([itemId('sweep', current.key)])
  }

  private saveResult(current: Current) {
    this.enqueue(async () => {
      const previous = trusted(await this.storage.read<SavedResult>('result', current.key))
      const merged = mergeResult(previous, current.state)
      if (merged !== null) await this.writeResult(merged)
    })
  }

  private async writeResult(result: SavedResult) {
    await this.storage.write('result', result.key, result)
    this.results.value = [...this.results.value.filter((r) => r.key !== result.key), result].sort(byLevelThenKey)
  }

  // Các lần ghi chạy tuần tự. Vượt giới hạn thì báo qua storageFull; lỗi khác in ra console, lượt vẫn chạy tiếp.
  private enqueue(write: () => Promise<void>) {
    this.queue = this.queue.then(write).catch((error) => {
      if (error instanceof StorageFull) this.storageFull.value = error.need
      else console.error(error)
    })
  }
}
