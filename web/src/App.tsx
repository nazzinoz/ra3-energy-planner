// Giao diện của trang: bảng cấu hình, bàn cờ, quản lý dữ liệu và kết quả đã lưu. Không có bản Kotlin. Mọi tính toán nằm ở Planner.ts và nhóm worker, trang chỉ đọc signal của Planner và
// Storage rồi vẽ. Tên hiển thị, nhãn và màu của công trình chỉ trang dùng nên chỉ có ở đây.
import { computed, signal } from '@preact/signals'
import { render, type ComponentChildren } from 'preact'
import workerpool from 'workerpool'
import { poolExec } from './Jobs.ts'
import { parseLayout } from './JsonCodec.ts'
import {
  BUILDINGS,
  BUILDING_BY_ID,
  CENTER_LABELS,
  GRID_HEIGHT,
  GRID_WIDTH,
  boardFor,
  defaultStage,
  deployLimit,
  evaluateLayout,
  isOpen,
  isUnlocked,
  maxBuildingLevel,
  normalizeInput,
  resultKey,
  validateInput,
  type Building,
  type Layout,
} from './Model.ts'
import { Planner, sampleLayouts, type RunState, type SavedResult } from './Planner.ts'
import { STORAGE_LIMIT_BYTES, Storage, browserStore } from './Storage.ts'
import { flipHorizontal, flipVertical, inGrid, rotateLeft, rotateRight, translate } from './Transform.ts'
import workerUrl from './worker.ts?worker&url'

const WORKERS = navigator.hardwareConcurrency || 4
const pool = workerpool.pool(workerUrl, { maxWorkers: WORKERS, workerOpts: { type: 'module' } })
const storage = new Storage(browserStore())
const planner = new Planner(storage, poolExec(pool), WORKERS)

const LOOK: Record<string, { label: string; color: string }> = {
  wood: { label: 'R-W', color: '#b7793f' },
  stone: { label: 'R-S', color: '#84878d' },
  iron: { label: 'R-I', color: '#4f7fa8' },
  woodStone: { label: 'R-WS', color: '#9a7f45' },
  stoneIron: { label: 'R-SI', color: '#4f8a83' },
  efficient: { label: 'R-E', color: '#c9950c' },
  amp: { label: 'Amp', color: '#8a5cc7' },
  effAmp: { label: 'Amp+', color: '#c2410c' },
}
const CENTER_NAMES = ['Wood Process Center', 'Stone Process Center', 'Iron Ore Process Center']
const CENTER_COLORS = ['#b7793f', '#84878d', '#4f7fa8']
const STATUS_TEXT: Record<string, string> = { running: 'Đang chạy', paused: 'Tạm dừng', done: 'Xong', stopped: 'Đã dừng', error: 'Lỗi' }
const PROVEN_BY_TEXT: Record<string, string> = {
  ceiling: 'chạm mức trần',
  'zone-capacity': 'chạm cận theo sức chứa vùng',
  'zone-split': 'chạm cận chia kho theo vùng',
  exhaustive: 'duyệt hết',
}
const BOUND_SOURCE_TEXT: Record<string, string> = { ceiling: 'mức trần', 'zone-capacity': 'sức chứa vùng', 'zone-split': 'chia kho theo vùng' }

const fmt = (n: number) => (Math.round(n * 10) / 10).toLocaleString('vi-VN')
const mb = (bytes: number) =>
  bytes < 1024 * 1024
    ? `${Math.ceil(bytes / 1024).toLocaleString('vi-VN')} KB`
    : `${(bytes / 1024 / 1024).toLocaleString('vi-VN', { maximumFractionDigits: 1 })} MB`
const errorText = (error: unknown) => (error instanceof Error ? error.message : String(error))

// Số dạng a,bc x 10^n từ log10.
function scientific(log: number): ComponentChildren {
  const exp = Math.floor(log)
  return (
    <>
      {Math.pow(10, log - exp).toFixed(2).replace('.', ',')} x 10<sup>{exp}</sup>
    </>
  )
}
function fmtLog(log: number | undefined): ComponentChildren {
  if (log === undefined || log === -Infinity) return '0'
  return log < 6 ? Math.round(Math.pow(10, log)).toLocaleString('vi-VN') : scientific(log)
}
function fmtPercent(doneLog: number | undefined, totalLog: number): ComponentChildren {
  if (doneLog === undefined || doneLog === -Infinity) return '0%'
  const log = doneLog - totalLog + 2
  if (log >= -3) return `${Math.min(100, Math.pow(10, log)).toLocaleString('vi-VN', { maximumFractionDigits: 4 })}%`
  return <>{scientific(log)} %</>
}

// ---------- Cấu hình ----------
// Số lượng mặc định: công trình đã mở bán dồn hết vào cấp tối đa của căn cứ.
function defaultCounts(base: number, stage: number): Record<string, number[]> {
  return Object.fromEntries(
    BUILDINGS.map((b) => {
      const row = [0, 0, 0, 0, 0]
      if (isUnlocked(b, base, stage)) row[maxBuildingLevel(b, base) - 1] = deployLimit(b, base)
      return [b.id, row]
    }),
  )
}

const baseLevel = signal(10)
const stage = signal(defaultStage(10))
const counts = signal(defaultCounts(10, defaultStage(10)))
const timeLimitMinutes = signal(5)
// Dưới mức này, thời gian tối đa có thể ngắn hơn thời gian sàng rồi chạy đầy đủ một cách đặt amp: lượt chạy bị cắt
// giữa chừng, cách đó không tính là đã thử, nên lần "Chạy tiếp" nào cũng làm lại đúng cách đó.
const SHORT_TIME_LIMIT_MINUTES = 3
const seedText = signal('')
const configMessage = signal('')

// Ô của công trình chưa mở bán hay cấp vượt cấp tối đa của căn cứ thì khoá và không tính vào cấu hình.
const editable = (b: Building, level: number) => isUnlocked(b, baseLevel.value, stage.value) && level <= maxBuildingLevel(b, baseLevel.value)
const input = computed(() =>
  normalizeInput(
    baseLevel.value,
    stage.value,
    BUILDINGS.flatMap((b) => counts.value[b.id].flatMap((count, i) => (editable(b, i + 1) ? [{ id: b.id, count, level: i + 1 }] : []))),
  ),
)
const inputErrors = computed(() => validateInput(input.value))

function setBaseLevel(level: number) {
  baseLevel.value = level
  stage.value = defaultStage(level)
  counts.value = defaultCounts(level, stage.value)
  view.value = { kind: 'preview' }
}
function setStage(text: string) {
  stage.value = text.trim() === '' ? defaultStage(baseLevel.value) : Math.min(19, Math.max(0, Math.trunc(+text) || 0))
  counts.value = defaultCounts(baseLevel.value, stage.value)
}
function setCount(id: string, index: number, value: number) {
  counts.value = { ...counts.value, [id]: counts.value[id].map((c, i) => (i === index ? value : c)) }
}

// Bố cục mồi: JSON của một bố cục, hoặc của một kết quả có trường layout.
function parseSeed(text: string): Layout {
  let json: unknown
  try {
    json = JSON.parse(text)
  } catch {
    throw new Error('Bố cục mồi không phải JSON hợp lệ')
  }
  const layout = typeof json === 'object' && json !== null && 'layout' in json ? json.layout : json
  return parseLayout(layout)
}

async function start() {
  try {
    const seed = seedText.value.trim() === '' ? null : parseSeed(seedText.value)
    await planner.start(input.value, Math.max(1, timeLimitMinutes.value) * 60_000, seed)
    configMessage.value = ''
    view.value = { kind: 'run' }
  } catch (error) {
    configMessage.value = errorText(error)
  }
}

function statText(b: Building, level: number) {
  return b.kind === 'amp' ? `x${b.values[level - 1]}, bán kính ${b.radius}` : `${b.values[level - 1]} năng lượng`
}

function ConfigPanel() {
  const status = planner.run.value?.status
  const key = resultKey(input.value)
  const hasSweep = storage.items.value.some((i) => i.kind === 'sweep' && i.key === key)
  const errors = [...inputErrors.value, ...(configMessage.value ? [configMessage.value] : [])]
  const shortTimeLimit = timeLimitMinutes.value < SHORT_TIME_LIMIT_MINUTES
  return (
    <section class="panel">
      <h2>Cấu hình</h2>
      <div class="row">
        <label>
          Cấp New R.I{' '}
          <select value={baseLevel.value} onChange={(e) => setBaseLevel(+e.currentTarget.value)}>
            {Array.from({ length: 11 }, (_, i) => (
              <option value={i + 2}>{i + 2}</option>
            ))}
          </select>
        </label>
        <label>
          Màn RA cao nhất đã qua <input type="number" min={0} max={19} value={stage.value} onChange={(e) => setStage(e.currentTarget.value)} />
        </label>
        <label title="Giới hạn cho bước thử cách đặt amp cần ít process center hơn, tính riêng cho mỗi lần bấm chạy">
          Thời gian tối đa tìm số center ít nhất (phút){' '}
          <input
            type="number"
            min={1}
            value={timeLimitMinutes.value}
            class={shortTimeLimit ? 'warn' : undefined}
            aria-describedby={shortTimeLimit ? 'time-limit-warn' : undefined}
            onChange={(e) => (timeLimitMinutes.value = Math.max(1, Math.trunc(+e.currentTarget.value) || 1))}
          />
        </label>
      </div>
      {shortTimeLimit && (
        <p id="time-limit-warn" class="field-warn" role="status">
          Dưới {SHORT_TIME_LIMIT_MINUTES} phút có thể không đủ để thử xong một cách đặt amp. Khi đó bấm "Chạy tiếp" bao nhiêu lần
          cũng bị dừng ở đúng cách đó.
        </p>
      )}
      <div class="row" style="margin-top:10px">
        <button
          disabled={inputErrors.value.length > 0}
          onClick={start}
          title={hasSweep ? 'Cấu hình này có lượt tìm số center ít nhất đang dở, lần chạy này làm tiếp từ chỗ đã dừng' : undefined}
        >
          {hasSweep ? 'Chạy tiếp' : 'Chạy'}
        </button>
        <button disabled={status !== 'running'} onClick={() => planner.pause()}>
          Tạm dừng
        </button>
        <button disabled={status !== 'paused'} onClick={() => planner.resume()}>
          Tiếp tục
        </button>
        <button disabled={status !== 'running' && status !== 'paused'} onClick={() => planner.stop()}>
          Dừng
        </button>
      </div>
      {errors.length > 0 && <p class="error">{errors.join('\n')}</p>}
      <div class="table-wrap" style="margin-top:10px">
        <table>
          <thead>
            <tr>
              <th rowSpan={2}>Công trình</th>
              <th rowSpan={2}>Mở bán</th>
              <th rowSpan={2}>Giới hạn</th>
              <th colSpan={5}>Số lượng theo cấp</th>
            </tr>
            <tr>
              {[1, 2, 3, 4, 5].map((level) => (
                <th>Cấp {level}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {BUILDINGS.map((b) => {
              const locked = isUnlocked(b, baseLevel.value, stage.value) ? '' : 'locked'
              return (
                <tr>
                  <td class={locked}>
                    <span class="swatch" style={{ background: LOOK[b.id].color }} />
                    {b.name}
                  </td>
                  <td class={locked}>{b.buy.level !== undefined ? `Căn cứ cấp ${b.buy.level}` : `Qua RA-${b.buy.stage}`}</td>
                  <td>{deployLimit(b, baseLevel.value)}</td>
                  {[1, 2, 3, 4, 5].map((level) => (
                    <td>
                      <input
                        type="number"
                        min={0}
                        max={99}
                        value={counts.value[b.id][level - 1]}
                        disabled={!editable(b, level)}
                        title={`Cấp ${level}: ${statText(b, level)}`}
                        onInput={(e) => setCount(b.id, level - 1, +e.currentTarget.value || 0)}
                      />
                    </td>
                  ))}
                </tr>
              )
            })}
          </tbody>
        </table>
      </div>
      <details>
        <summary>Bố cục mồi</summary>
        <p class="muted">
          Dán JSON của một bố cục tìm được ngoài trang này (dạng {'{"pieces": [...], "centers": [...]}'}, hoặc một kết quả có trường
          layout). Bố cục phải có đúng bộ công trình của cấu hình, ở toạ độ nào cũng được: lần chạy tới tự dời nó lên bản đồ và dùng làm mốc.
        </p>
        <textarea value={seedText.value} onInput={(e) => (seedText.value = e.currentTarget.value)} />
      </details>
    </section>
  )
}

// ---------- Bàn cờ ----------
type View = { kind: 'run' } | { kind: 'preview' } | { kind: 'saved'; key: string }
const view = signal<View>({ kind: 'run' })
// Amp đang rê chuột vào: tô vùng của nó.
const hover = signal<{ x: number; y: number; radius: number } | null>(null)
// Bố cục user đang dời, xoay hay lật từ kết quả đang xem, chưa lưu; null khi chưa biến hình gì.
const draft = signal<Layout | null>(null)
const draftMessage = signal('')
// Bố cục mẫu user vừa chọn bằng nút ‹ ›; null khi chưa chọn, lúc đó trang tìm bố cục mẫu trùng với bố cục đang xem.
const sampleIndex = signal<number | null>(null)

function showSaved(result: SavedResult) {
  draft.value = null
  draftMessage.value = ''
  sampleIndex.value = null
  view.value = { kind: 'saved', key: result.key }
}

// Bố cục mẫu trong layouts/ theo khoá kết quả, kèm năng lượng và số center chung của chúng; đọc một lần mỗi khoá.
const samplesByKey = new Map<string, { layouts: Layout[]; ids: string[]; energy: number; centers: number }>()
const layoutId = (l: Layout) =>
  JSON.stringify([l.pieces.map((p) => `${p.x}:${p.y}:${p.id}:${p.level}`).sort(), l.centers.map((c) => `${c.x}:${c.y}:${c.type}`).sort()])

// Bố cục mẫu mà kết quả nhận được làm bố cục của nó: cùng năng lượng và cùng số center, như saveLayout đòi hỏi.
function samplesFor(result: SavedResult): { layouts: Layout[]; ids: string[] } | null {
  let samples = samplesByKey.get(result.key)
  if (samples === undefined) {
    const layouts = sampleLayouts(result.key)
    const energy = layouts.length > 0 ? evaluateLayout(layouts[0]).energy : 0
    samples = { layouts, ids: layouts.map(layoutId), energy, centers: layouts[0]?.centers.length ?? 0 }
    samplesByKey.set(result.key, samples)
  }
  if (samples.layouts.length === 0 || Math.abs(samples.energy - result.energy) > 1e-6 || samples.centers !== result.centers) return null
  return samples
}

// Bảng vẽ đúng lưới GRID_WIDTH x GRID_HEIGHT; bản nháp đang dời có ô ra ngoài lưới thì bảng nở thêm hàng, cột tới đó.
function Board({ layout, level }: { layout: Layout | null; level: number }) {
  const board = boardFor(level)
  const at = (x: number, y: number) => `${x},${y}`
  const details = new Map((layout ? evaluateLayout(layout).details : []).map((d) => [at(d.x, d.y), d]))
  const pieces = new Map((layout?.pieces ?? []).map((p) => [at(p.x, p.y), p]))
  const centers = new Map((layout?.centers ?? []).map((c) => [at(c.x, c.y), c]))
  const all = layout ? [...layout.pieces, ...layout.centers] : []
  const minX = Math.min(0, ...all.map((c) => c.x))
  const maxX = Math.max(GRID_WIDTH - 1, ...all.map((c) => c.x))
  const minY = Math.min(0, ...all.map((c) => c.y))
  const maxY = Math.max(GRID_HEIGHT - 1, ...all.map((c) => c.y))
  const h = hover.value
  const cells = []
  for (let y = minY; y <= maxY; y++) {
    for (let x = minX; x <= maxX; x++) {
      const index = at(x, y)
      const open = isOpen(board, x, y)
      const lit = open && h !== null && Math.abs(x - h.x) + Math.abs(y - h.y) <= h.radius
      const center = centers.get(index)
      const piece = pieces.get(index)
      // Công trình đè lên ô không đặt được hay nằm ngoài lưới chỉ có ở bản nháp đang dời: viền đỏ thay cho gạch chéo.
      const empty = inGrid(x, y) ? 'blocked' : 'outside'
      const classes = ['cell', open ? '' : center || piece ? 'bad' : empty, lit ? 'hl' : '']
      if (center) {
        cells.push(
          <div class={[...classes, 'center'].join(' ')} style={{ background: CENTER_COLORS[center.type] }} title={CENTER_NAMES[center.type]}>
            {CENTER_LABELS[center.type]}
          </div>,
        )
      } else if (piece) {
        const b = BUILDING_BY_ID.get(piece.id)!
        const value = b.values[piece.level - 1]
        if (b.kind === 'amp') {
          cells.push(
            <div
              class={[...classes, 'piece', 'amp'].join(' ')}
              style={{ background: LOOK[b.id].color }}
              title={`${b.name} cấp ${piece.level}: x${value}, bán kính ${b.radius}`}
              onMouseEnter={() => (hover.value = { x, y, radius: b.radius })}
              onMouseLeave={() => (hover.value = null)}
            >
              {LOOK[b.id].label}
              <span>x{value}</span>
            </div>,
          )
        } else {
          const d = details.get(index)!
          cells.push(
            <div
              class={[...classes, 'piece'].join(' ')}
              style={{ background: LOOK[b.id].color }}
              title={`${b.name} cấp ${piece.level}: ${value} x ${d.factor} = ${fmt(d.energy)}${d.active ? '' : ' (chưa hoạt động)'}`}
            >
              {LOOK[b.id].label}
              <span>{fmt(d.energy)}</span>
            </div>,
          )
        }
      } else if (!inGrid(x, y)) {
        cells.push(<div class={classes.join(' ')} title="Ngoài bản đồ" />)
      } else {
        cells.push(
          <div
            class={classes.join(' ')}
            style={open ? undefined : { '--x': x, '--y': y }}
            title={open ? undefined : 'Không đặt được công trình'}
          />,
        )
      }
    }
  }
  return (
    <div class="board" style={{ gridTemplateColumns: `repeat(${maxX - minX + 1}, var(--cell))` }}>
      {cells}
    </div>
  )
}

function Legend() {
  return (
    <div class="legend">
      {CENTER_NAMES.map((name, t) => (
        <span>
          <span class="swatch" style={{ background: CENTER_COLORS[t], borderRadius: '50%' }} />
          {CENTER_LABELS[t]}: {name}
        </span>
      ))}
      {BUILDINGS.map((b) => (
        <span>
          <span class="swatch" style={{ background: LOOK[b.id].color }} />
          {LOOK[b.id].label}: {b.name}
        </span>
      ))}
      <span>Rê chuột vào amp để xem vùng của nó.</span>
      <span>
        <span class="swatch blocked" />
        Ô gạch chéo: không đặt được công trình
      </span>
    </div>
  )
}

function centersText(r: SavedResult): ComponentChildren {
  return r.centersProven ? (
    <>
      {r.centers} <span class="badge ok">Ít nhất</span>
    </>
  ) : (
    <>
      {r.centers} <span class="muted">(cận dưới {r.centersLowerBound})</span>
    </>
  )
}

function phaseText(run: RunState, num: (key: string) => number | undefined): string {
  switch (run.phase) {
    case 'pack':
      return 'Dựng bố cục theo vùng amp'
    case 'seed':
      return `Tìm mốc ban đầu bằng simulated annealing (${num('run') ?? 0}/${num('runs') ?? '?'})`
    case 'bound':
      return 'Tính cận chia kho theo vùng'
    case 'reduce':
      return 'Dời refiner để bớt process center'
    case 'centers':
      return (num('candidates') ?? 0) < 0
        ? `Liệt kê cách đặt amp có thể chỉ cần ${num('limit')} process center (đang ${num('centers')})`
        : `Thử cách đặt amp có thể chỉ cần ${num('limit')} process center: ${num('tried')}/${num('candidates')} (đang ${num('centers')}, cận dưới ${num('lowerBound')})`
    default:
      return 'Duyệt theo phương pháp sinh'
  }
}

function RunStats({ run }: { run: RunState }) {
  const p = run.progress ?? {}
  const num = (key: string) => (typeof p[key] === 'number' ? (p[key] as number) : undefined)
  const progressBest = num('best') ?? 0
  const bestEnergy = run.best?.energy ?? (progressBest > 0 ? progressBest : null)
  const proven = run.proven && run.status === 'done'
  const nodes = num('nodes')
  const rate = num('rate')
  const totalLog = num('totalLog')
  return (
    <div class="stats">
      <div>
        <span>Trạng thái</span>
        {STATUS_TEXT[run.status]}
        {run.error && <pre>{run.error}</pre>}
      </div>
      <div>
        <span>Giai đoạn</span>
        {phaseText(run, num)}
      </div>
      <div>
        <span>Năng lượng tốt nhất</span>
        {bestEnergy !== null ? fmt(bestEnergy) : '-'} <span class="muted">(chưa tính amp: {fmt(run.baseEnergy)})</span>
      </div>
      <div>
        <span>Cận trên ({BOUND_SOURCE_TEXT[run.upperBoundSource] ?? 'mức trần'})</span>
        {fmt(run.upperBound)}
        {bestEnergy !== null && <span class="muted"> còn cách {fmt(run.upperBound - bestEnergy)}</span>}
        {run.boundTimedOut && <span class="muted"> (tính cận chia kho bị hết giờ)</span>}
      </div>
      <div>
        <span>Mức trần</span>
        {fmt(run.ceiling)}
      </div>
      <div>
        <span>Đã chứng minh tối ưu</span>
        {proven ? <span class="badge ok">Có ({PROVEN_BY_TEXT[run.provenBy ?? ''] ?? run.provenBy})</span> : <span class="badge warn">Chưa</span>}
      </div>
      <div>
        <span>Process center</span>
        {run.best ? run.best.layout.centers.length : '-'}
      </div>
      <div>
        <span>Số nút đã duyệt</span>
        {nodes !== undefined ? nodes.toLocaleString('vi-VN') : '-'}
        {rate ? <span class="muted"> ({Math.round(rate).toLocaleString('vi-VN')}/giây)</span> : null}
      </div>
      <div>
        <span>Bố cục thứ k / N</span>
        {totalLog !== undefined ? (
          <>
            {fmtLog(num('doneLog'))} / {fmtLog(totalLog)}
          </>
        ) : (
          '-'
        )}
      </div>
      <div>
        <span>Phần cây đã xong</span>
        {totalLog !== undefined ? fmtPercent(num('doneLog'), totalLog) : '-'}
      </div>
    </div>
  )
}

function SavedStats({ r }: { r: SavedResult }) {
  return (
    <div class="stats">
      <div>
        <span>Năng lượng</span>
        {fmt(r.energy)}
      </div>
      <div>
        <span>Cận trên ({BOUND_SOURCE_TEXT[r.upperBoundSource] ?? 'mức trần'})</span>
        {fmt(r.upperBound)} (còn cách {fmt(r.gap)})
      </div>
      <div>
        <span>Trạng thái</span>
        {r.proven ? (
          <span class="badge ok">Đã chứng minh tối ưu ({PROVEN_BY_TEXT[r.provenBy ?? ''] ?? r.provenBy})</span>
        ) : (
          <span class="badge warn">Chưa chứng minh</span>
        )}
      </div>
      <div>
        <span>Process center</span>
        {centersText(r)}
      </div>
      <div>
        <span>Khoá</span>
        <code>{r.key}</code>
      </div>
    </div>
  )
}

// Nút lật qua bố cục mẫu và nút dời, xoay, lật cả bố cục của kết quả đang xem. Mỗi lần bấm chỉ đổi bản nháp; "Lưu" ghi
// bản nháp thành bố cục của kết quả, khoá khi còn ô đè lên ô không đặt được.
function TransformBar({ result }: { result: SavedResult }) {
  const layout = draft.value ?? result.layout
  const board = boardFor(result.baseLevel)
  const bad = [...layout.pieces, ...layout.centers].filter((c) => !isOpen(board, c.x, c.y)).length
  const step = (label: string, title: string, next: Layout | null) => (
    <button
      title={title}
      disabled={next === null}
      onClick={() => {
        draft.value = next
        draftMessage.value = ''
      }}
    >
      {label}
    </button>
  )
  const save = async () => {
    try {
      const saved = await planner.saveLayout(result.key, draft.value!)
      showSaved(saved)
      draftMessage.value = 'Đã lưu bố cục.'
    } catch (error) {
      draftMessage.value = errorText(error)
    }
  }
  const samples = samplesFor(result)
  const shown = samples === null ? -1 : (sampleIndex.value ?? samples.ids.indexOf(layoutId(layout)))
  const pick = (index: number) => {
    const n = samples!.layouts.length
    const i = (index + n) % n
    sampleIndex.value = i
    draft.value = samples!.layouts[i]
    draftMessage.value = ''
  }
  return (
    <>
      {samples !== null && (
        <div class="row" style="margin-bottom:10px">
          <span class="muted" title="Các bố cục cùng năng lượng và cùng số center trong layouts/. Chọn một bố cục rồi bấm Lưu.">
            Bố cục mẫu:
          </span>
          <button title="Bố cục mẫu trước" onClick={() => pick(shown < 0 ? samples.layouts.length - 1 : shown - 1)}>
            ‹
          </button>
          <span>
            {shown < 0 ? '-' : shown + 1}/{samples.layouts.length}
          </span>
          <button title="Bố cục mẫu sau" onClick={() => pick(shown + 1)}>
            ›
          </button>
        </div>
      )}
      <div class="row" style="margin-bottom:10px">
        <span class="muted">Dời:</span>
        {step('Lên', 'Dời cả bố cục lên một ô', translate(layout, 0, -1))}
        {step('Xuống', 'Dời cả bố cục xuống một ô', translate(layout, 0, 1))}
        {step('Trái', 'Dời cả bố cục sang trái một ô', translate(layout, -1, 0))}
        {step('Phải', 'Dời cả bố cục sang phải một ô', translate(layout, 1, 0))}
        <span class="muted">Xoay, lật:</span>
        {step('Xoay trái', 'Xoay cả bố cục 90 độ ngược chiều kim đồng hồ', rotateLeft(layout))}
        {step('Xoay phải', 'Xoay cả bố cục 90 độ theo chiều kim đồng hồ', rotateRight(layout))}
        {step('Lật ngang', 'Lật cả bố cục trái sang phải', flipHorizontal(layout))}
        {step('Lật dọc', 'Lật cả bố cục trên xuống dưới', flipVertical(layout))}
        <button disabled={draft.value === null || bad > 0} onClick={save}>
          Lưu
        </button>
        <button
          disabled={draft.value === null}
          onClick={() => {
            draft.value = null
            draftMessage.value = ''
            sampleIndex.value = null
          }}
        >
          Huỷ
        </button>
      </div>
      {bad > 0 && <p class="error">{bad} công trình đè lên ô không đặt được hoặc nằm ngoài bản đồ (viền đỏ). Dời tiếp tới chỗ hợp lệ rồi mới lưu được.</p>}
      {draftMessage.value && <p class="muted">{draftMessage.value}</p>}
    </>
  )
}

function BoardPanel() {
  const v = view.value
  const run = planner.run.value
  const back = run && (
    <button onClick={() => (view.value = { kind: 'run' })} style="margin-left:8px">
      Về lượt đang chạy
    </button>
  )
  let title: ComponentChildren
  let stats: ComponentChildren
  let tools: ComponentChildren = null
  let layout: Layout | null = null
  let level: number
  // Đọc kết quả mới nhất theo khoá, nên lần ghi nào tới sau khi bấm vào dòng cũng hiện ra; kết quả đã bị xoá thì hiện bản đồ.
  const saved = v.kind === 'saved' ? planner.results.value.find((r) => r.key === v.key) : undefined
  if (saved !== undefined) {
    title = <>Kết quả đã lưu: cấp {saved.baseLevel}{back}</>
    stats = <SavedStats r={saved} />
    tools = <TransformBar result={saved} />
    layout = draft.value ?? saved.layout
    level = saved.baseLevel
  } else if (v.kind !== 'run' || run === null) {
    level = baseLevel.value
    const open = boardFor(level).open.reduce((sum, x) => sum + x, 0)
    title = <>Bản đồ căn cứ cấp {level}{back}</>
    stats = (
      <div class="stats">
        <div>
          <span>Ô đặt được công trình</span>
          {open} / {GRID_WIDTH * GRID_HEIGHT}
        </div>
        {run === null && <div class="muted">Chưa có lượt nào. Chọn cấu hình rồi bấm "Chạy".</div>}
      </div>
    )
  } else {
    title = 'Lượt đang chạy'
    stats = <RunStats run={run} />
    layout = run.best?.layout ?? null
    level = run.input.baseLevel
  }
  return (
    <section class="panel">
      <h2>{title}</h2>
      {stats}
      {tools}
      <div class="board-wrap">
        <Board layout={layout} level={level} />
      </div>
      <Legend />
    </section>
  )
}

// ---------- Dữ liệu đã lưu ----------
const manageOpen = signal(false)
const selected = signal<string[]>([])
const persisted = signal<boolean | null>(null)
const resultsMessage = signal('')

function StoragePanel() {
  const need = planner.storageFull.value
  if (!manageOpen.value && need === null) return null
  const items = [...storage.items.value].sort((a, b) => b.usedAt - a.usedAt)
  const toggle = (id: string) => (selected.value = selected.value.includes(id) ? selected.value.filter((x) => x !== id) : [...selected.value, id])
  const removeSelected = async () => {
    await planner.removeItems(selected.value)
    selected.value = []
  }
  return (
    <section class="panel">
      <h2>Dữ liệu đã lưu</h2>
      {need !== null && (
        <p class="error">
          Ghi dữ liệu mới sẽ vượt giới hạn {mb(STORAGE_LIMIT_BYTES)} dù đã xoá hết lượt chạy dở. Chọn mục cần xoá, cần giải phóng thêm khoảng {mb(need)}.
        </p>
      )}
      <p class="muted">Khi đầy, trang tự xoá lượt chạy dở ghi lâu nhất trước; kết quả không bao giờ tự xoá.</p>
      <div class="table-wrap">
        <table>
          <thead>
            <tr>
              <th />
              <th>Loại</th>
              <th>Dung lượng</th>
              <th>Ghi lần cuối</th>
              <th>Khoá</th>
            </tr>
          </thead>
          <tbody>
            {items.map((i) => (
              <tr>
                <td>
                  <input type="checkbox" checked={selected.value.includes(i.id)} onChange={() => toggle(i.id)} />
                </td>
                <td>{i.kind === 'result' ? 'Kết quả' : 'Lượt chạy dở'}</td>
                <td>{mb(i.bytes)}</td>
                <td>{new Date(i.usedAt).toLocaleString('vi-VN')}</td>
                <td>
                  <code>{i.key}</code>
                </td>
              </tr>
            ))}
            {items.length === 0 && (
              <tr>
                <td colSpan={5} class="muted">
                  Chưa lưu gì.
                </td>
              </tr>
            )}
          </tbody>
        </table>
      </div>
      <div class="row" style="margin-top:10px">
        <button disabled={selected.value.length === 0} onClick={removeSelected}>
          Xoá mục đã chọn
        </button>
        <button disabled={need !== null} onClick={() => (manageOpen.value = false)}>
          Đóng
        </button>
      </div>
    </section>
  )
}

function exportResults() {
  const url = URL.createObjectURL(new Blob([planner.exportResults()], { type: 'application/json' }))
  const link = document.createElement('a')
  link.href = url
  link.download = `ra3-results-${new Date().toISOString().slice(0, 10)}.json`
  link.click()
  URL.revokeObjectURL(url)
}

async function importFiles(files: FileList | null) {
  let imported = 0
  let skipped = 0
  try {
    for (const file of files ?? []) {
      const counts = await planner.importResults(await file.text())
      imported += counts.imported
      skipped += counts.skipped
    }
    resultsMessage.value = `Đã nhập ${imported} kết quả${skipped > 0 ? `, bỏ qua ${skipped} kết quả không hợp lệ` : ''}.`
  } catch (error) {
    resultsMessage.value = `Nhập lỗi: ${errorText(error)}`
  }
}

function ResultsPanel() {
  const results = planner.results.value
  const usage = storage.usage.value
  return (
    <section class="panel">
      <h2>Kết quả đã lưu</h2>
      <p class="muted">
        Mỗi cấu hình (số lượng và cấp của từng công trình) có một kết quả, lưu trong trình duyệt này. Bấm một dòng để xem bố cục. Xoá dữ
        liệu trình duyệt là mất, nên thỉnh thoảng xuất ra file.
      </p>
      <div class="row" style="margin-bottom:10px">
        <button onClick={exportResults} disabled={results.length === 0}>
          Xuất ra file
        </button>
        <button onClick={() => document.getElementById('importFile')!.click()}>Nhập từ file</button>
        <input
          id="importFile"
          type="file"
          accept=".json,application/json"
          multiple
          hidden
          onChange={(e) => {
            void importFiles(e.currentTarget.files).then(() => (e.currentTarget.value = ''))
          }}
        />
        <button onClick={() => (manageOpen.value = true)}>Quản lý dữ liệu</button>
        <span class="muted">
          Đã dùng {usage === null ? '?' : mb(usage)} / {mb(STORAGE_LIMIT_BYTES)}
          {persisted.value === false && ' (trình duyệt chưa cho lưu bền, có thể tự xoá dữ liệu khi đĩa đầy)'}
        </span>
      </div>
      {resultsMessage.value && <p class="muted">{resultsMessage.value}</p>}
      <div class="table-wrap">
        <table>
          <thead>
            <tr>
              <th>Cấp</th>
              <th>Năng lượng</th>
              <th>Cận trên</th>
              <th>Trạng thái</th>
              <th>Process center</th>
              <th>Cập nhật</th>
              <th>Khoá</th>
            </tr>
          </thead>
          <tbody>
            {results.map((r) => (
              <tr class="clickable" onClick={() => showSaved(r)}>
                <td>{r.baseLevel}</td>
                <td>{fmt(r.energy)}</td>
                <td>{fmt(r.upperBound)}</td>
                <td>{r.proven ? <span class="badge ok">Tối ưu</span> : <span class="badge warn">Chưa chứng minh</span>}</td>
                <td>{centersText(r)}</td>
                <td>{new Date(r.updatedAt).toLocaleString('vi-VN')}</td>
                <td>
                  <code>{r.key}</code>
                </td>
              </tr>
            ))}
            {results.length === 0 && (
              <tr>
                <td colSpan={7} class="muted">
                  Chưa có kết quả nào.
                </td>
              </tr>
            )}
          </tbody>
        </table>
      </div>
    </section>
  )
}

function App() {
  return (
    <>
      <h1>RA3 Energy Planner</h1>
      <p class="sub">
        Tìm bố cục process center, refiner và amp cho nhiều năng lượng nhất trong New R.I, trên bản đồ căn cứ của từng cấp. Mọi tính toán
        chạy ngay trong trình duyệt này, trên {WORKERS} worker.
      </p>
      <ConfigPanel />
      <BoardPanel />
      <StoragePanel />
      <ResultsPanel />
    </>
  )
}

void navigator.storage?.persist?.().then((granted) => (persisted.value = granted))
render(<App />, document.getElementById('app')!)
planner.load().catch((error) => (resultsMessage.value = `Không đọc được dữ liệu đã lưu: ${errorText(error)}`))
