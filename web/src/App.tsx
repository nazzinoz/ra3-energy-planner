// Giao diện của trang: bảng cấu hình, bàn cờ, quản lý dữ liệu và kết quả đã lưu. Không có bản Kotlin. Mọi tính toán nằm ở Planner.ts và nhóm worker, trang chỉ đọc signal của Planner và
// Storage rồi vẽ. Tên hiển thị, nhãn và màu của công trình chỉ trang dùng nên chỉ có ở đây; chữ theo ngôn ngữ nằm ở I18n.ts.
import { computed, effect, signal } from '@preact/signals'
import {
  IconArrowDown,
  IconArrowLeft,
  IconArrowRight,
  IconArrowUp,
  IconBrandGithubFilled,
  IconChevronLeft,
  IconChevronRight,
  IconDeviceDesktop,
  IconFlipHorizontal,
  IconFlipVertical,
  IconMoon,
  IconRotate,
  IconRotateClockwise,
  IconShare,
  IconSun,
} from '@tabler/icons-preact'
import flagUS from 'flag-icons/flags/4x3/us.svg'
import flagVN from 'flag-icons/flags/4x3/vn.svg'
import { render, type ComponentChildren, type RefObject } from 'preact'
import { useLayoutEffect, useRef } from 'preact/hooks'
import workerpool from 'workerpool'
import { centerLowerBoundAt } from './Centers.ts'
import { UserError } from './Errors.ts'
import { errorText, formatBytes, lang, locale, setLang, t, type Lang } from './I18n.ts'
import { poolExec } from './Jobs.ts'
import { parseLayout } from './JsonCodec.ts'
import {
  BUILDINGS,
  BUILDING_BY_ID,
  GRID_HEIGHT,
  GRID_WIDTH,
  boardFor,
  defaultStage,
  deployLimit,
  evaluateLayout,
  fits,
  isOpen,
  isUnlocked,
  maxBuildingLevel,
  normalizeInput,
  resultKey,
  validateInput,
  type Building,
  type Input,
  type Layout,
  type RefinerDetail,
} from './Model.ts'
import { hasOverlap, Planner, sampleLayouts, sharedVerdict, trusted, type RunState, type SavedResult } from './Planner.ts'
import { parseShareHash, shareHash } from './ShareLink.ts'
import { STORAGE_LIMIT_BYTES, Storage, browserStore } from './Storage.ts'
import { setTheme, theme, type Theme } from './Theme.ts'
import { flipHorizontal, flipVertical, inGrid, rotateLeft, rotateRight, translate } from './Transform.ts'
import workerUrl from './worker.ts?worker&url'

const WORKERS = navigator.hardwareConcurrency || 4
const pool = workerpool.pool(workerUrl, { maxWorkers: WORKERS, workerOpts: { type: 'module' } })
const storage = new Storage(browserStore())
const planner = new Planner(storage, poolExec(pool), WORKERS)

const REPO_URL = 'https://github.com/nazzinoz/ra3-energy-planner'

const CENTER_NAMES = ['Wood Process Center', 'Stone Process Center', 'Iron Ore Process Center']
const CENTER_COLORS = ['#b7793f', '#84878d', '#4f7fa8']
const AMP_COLORS: Record<string, string> = { amp: '#8a5cc7', effAmp: '#c2410c' }
const ROMAN = ['I', 'II', 'III', 'IV', 'V']

// Refiner tô các dải chéo theo màu của những loại center nó cần, theo thứ tự gỗ, đá, sắt; amp tô một màu. Giữa hai dải
// có một đường mảnh cùng màu với viền hình (--edge), vẽ ở lớp trên. Mọi chỗ đổi màu đều chuyển dần qua khoảng 1px, vì
// gradient xiên đổi màu đột ngột thì Chrome vẽ ra răng cưa.
function fill(b: Building): string {
  if (b.kind === 'amp') return AMP_COLORS[b.id]
  const colors = b.needs.map((type) => CENTER_COLORS[type])
  if (colors.length === 1) return colors[0]
  const last = colors.length - 1
  const at = (i: number) => ((i + 1) * 100) / colors.length
  const bands = colors.map(
    (color, i) => `${color} ${i === 0 ? '0%' : `calc(${at(i - 1)}% + .5px)`} ${i === last ? '100%' : `calc(${at(i)}% - .5px)`}`,
  )
  const lines = colors
    .slice(0, last)
    .map((_, i) => `transparent calc(${at(i)}% - 1px), var(--edge) calc(${at(i)}% - .25px) calc(${at(i)}% + .25px), transparent calc(${at(i)}% + 1px)`)
  return `linear-gradient(65deg, ${lines.join(', ')}), linear-gradient(65deg, ${bands.join(', ')})`
}

// Hình của công trình: refiner vuông, amp mũi tên, kèm nhãn cấp bằng số La Mã khi có level. Mũi tên vẽ bằng SVG để có
// viền như các hình khác.
function Shape({ b, level }: { b: Building; level?: number }) {
  return (
    <>
      {b.kind === 'amp' ? (
        <span class="shape amp">
          <svg viewBox="0 0 100 100" preserveAspectRatio="none">
            <polygon points="50,0 100,48 74,48 74,100 26,100 26,48 0,48" fill={fill(b)} />
          </svg>
        </span>
      ) : (
        <span class="shape refiner" style={{ background: fill(b) }} />
      )}
      {level !== undefined && <span class="lv">{ROMAN[level - 1]}</span>}
    </>
  )
}

const CenterShape = ({ type }: { type: number }) => <span class="shape center" style={{ background: CENTER_COLORS[type] }} />

const fmt = (n: number) => (Math.round(n * 10) / 10).toLocaleString(locale())

// Số dạng a,bc x 10^n từ log10.
function scientific(log: number): ComponentChildren {
  const exp = Math.floor(log)
  return (
    <>
      {Math.pow(10, log - exp).toLocaleString(locale(), { minimumFractionDigits: 2, maximumFractionDigits: 2 })} x 10<sup>{exp}</sup>
    </>
  )
}
function fmtLog(log: number | undefined): ComponentChildren {
  if (log === undefined || log === -Infinity) return '0'
  return log < 6 ? Math.round(Math.pow(10, log)).toLocaleString(locale()) : scientific(log)
}
function fmtPercent(doneLog: number | undefined, totalLog: number): ComponentChildren {
  if (doneLog === undefined || doneLog === -Infinity) return '0%'
  const log = doneLog - totalLog + 2
  if (log >= -3) return `${Math.min(100, Math.pow(10, log)).toLocaleString(locale(), { maximumFractionDigits: 4 })}%`
  return <>{scientific(log)} %</>
}

// ---------- Chia sẻ ----------
// Thông báo sau khi bấm nút chia sẻ, hiện cạnh nút đó; copy không được thì kèm link để user tự copy.
const shareNotice = signal<{ where: 'page' | 'layout'; copied: boolean; url: string } | null>(null)
let shareNoticeTimer: ReturnType<typeof setTimeout> | null = null

// Trình duyệt có Web Share API thì mở hộp chia sẻ của hệ điều hành; không có, hoặc gọi lỗi, thì copy link.
// Thông báo của lần bấm trước được xoá trước, để nó không nằm lại khi lần này chia sẻ được.
async function shareUrl(url: string, where: 'page' | 'layout') {
  if (shareNoticeTimer !== null) clearTimeout(shareNoticeTimer)
  shareNotice.value = null
  if (navigator.share) {
    try {
      await navigator.share({ title: document.title, url })
      return
    } catch (error) {
      if (error instanceof DOMException && error.name === 'AbortError') return
    }
  }
  try {
    await navigator.clipboard.writeText(url)
    shareNotice.value = { where, copied: true, url }
    shareNoticeTimer = setTimeout(() => (shareNotice.value = null), 3000)
  } catch {
    shareNotice.value = { where, copied: false, url }
  }
}

const homeUrl = () => location.origin + location.pathname

// ---------- Icon ----------
const ShareIcon = () => <IconShare class="icon" aria-hidden="true" />
const GitHubIcon = () => <IconBrandGithubFilled class="icon" aria-hidden="true" />

function ShareNotice({ where }: { where: 'page' | 'layout' }) {
  const notice = shareNotice.value
  if (notice === null || notice.where !== where) return null
  if (notice.copied) return <span class="muted">{t().linkCopied}</span>
  return (
    <span class="muted">
      {t().copyFailed} <input readOnly value={notice.url} onFocus={(e) => e.currentTarget.select()} />
    </span>
  )
}

function Header() {
  const text = t()
  return (
    <header class="header">
      <h1>RA3 Energy Planner</h1>
      <div class="header-actions">
        {/* Thông báo trôi dưới cụm nút để không làm header dãn ra rồi các nút nhảy chỗ. */}
        {shareNotice.value?.where === 'page' && (
          <div class="header-notice">
            <ShareNotice where="page" />
          </div>
        )}
        <button
          class="icon-button"
          title={text.sharePageTitle}
          aria-label={text.sharePageTitle}
          onClick={() => void shareUrl(homeUrl(), 'page')}
        >
          <ShareIcon />
        </button>
        <a class="button icon-button" href={REPO_URL} target="_blank" rel="noopener" title={text.githubTitle} aria-label={text.githubTitle}>
          <GitHubIcon />
        </a>
        <ThemeMenu />
        <LangMenu />
      </div>
    </header>
  )
}

// Nút mở menu theme mang icon của chế độ đang dùng.
const THEMES: { id: Theme; icon: typeof IconSun }[] = [
  { id: 'system', icon: IconDeviceDesktop },
  { id: 'light', icon: IconSun },
  { id: 'dark', icon: IconMoon },
]
const themeMenuOpen = signal(false)
let themeToggle: HTMLButtonElement | null = null

// Đóng menu rồi trả focus về nút theme, như closeLangMenu.
function closeThemeMenu() {
  themeMenuOpen.value = false
  themeToggle?.focus()
}

function ThemeMenu() {
  const text = t()
  const Current = THEMES.find((m) => m.id === theme.value)!.icon
  return (
    <div
      class="menu-wrap theme-menu"
      onFocusOut={(e) => {
        // Cùng cách đóng với menu ngôn ngữ.
        const next = e.relatedTarget
        if (next instanceof Node && !e.currentTarget.contains(next)) themeMenuOpen.value = false
      }}
    >
      <button
        ref={(el) => {
          themeToggle = el
        }}
        class="icon-button"
        title={text.themeMenuTitle}
        aria-label={text.themeMenuTitle}
        aria-expanded={themeMenuOpen.value}
        onClick={() => {
          themeMenuOpen.value = !themeMenuOpen.value
          if (themeMenuOpen.value && shareNotice.value?.where === 'page') shareNotice.value = null
        }}
      >
        <Current class="icon" aria-hidden="true" />
      </button>
      {themeMenuOpen.value && (
        <div class="menu">
          {THEMES.map((m) => (
            <button
              aria-pressed={m.id === theme.value}
              class={m.id === theme.value ? 'with-icon active' : 'with-icon'}
              onClick={() => {
                setTheme(m.id)
                closeThemeMenu()
              }}
            >
              <m.icon class="icon" aria-hidden="true" />
              {text.themeName[m.id]}
            </button>
          ))}
        </div>
      )}
    </div>
  )
}

// Tên ngôn ngữ trong menu viết bằng chính ngôn ngữ đó nên không dịch. Cờ là SVG khung 4:3 của flag-icons, vì emoji cờ
// không hiện trên Windows.
const LANGS: { id: Lang; name: string; flag: string }[] = [
  { id: 'vi', name: 'Tiếng Việt', flag: flagVN },
  { id: 'en', name: 'English', flag: flagUS },
]
const Flag = ({ src }: { src: string }) => <img class="flag" src={src} alt="" />
const langMenuOpen = signal(false)
let langToggle: HTMLButtonElement | null = null

// Đóng menu rồi trả focus về nút cờ, để người dùng bàn phím không bị đưa về đầu trang.
function closeLangMenu() {
  langMenuOpen.value = false
  langToggle?.focus()
}

function LangMenu() {
  const text = t()
  const current = LANGS.find((l) => l.id === lang.value)!
  return (
    <div
      class="menu-wrap lang-menu"
      onFocusOut={(e) => {
        // Chỉ đóng khi focus sang một phần tử khác ngoài menu (Tab). relatedTarget null là khi bấm chuột vào chỗ không
        // nhận focus, hoặc Safari không focus nút được bấm; trường hợp đó để pointerdown bên dưới lo.
        const next = e.relatedTarget
        if (next instanceof Node && !e.currentTarget.contains(next)) langMenuOpen.value = false
      }}
    >
      <button
        ref={(el) => {
          langToggle = el
        }}
        class="icon-button"
        title={text.langMenuTitle}
        aria-label={text.langMenuTitle}
        aria-expanded={langMenuOpen.value}
        onClick={() => {
          langMenuOpen.value = !langMenuOpen.value
          // Menu mở cùng chỗ với thông báo chia sẻ trang nên đóng thông báo đi.
          if (langMenuOpen.value && shareNotice.value?.where === 'page') shareNotice.value = null
        }}
      >
        <Flag src={current.flag} />
      </button>
      {langMenuOpen.value && (
        <div class="menu">
          {LANGS.map((l) => (
            <button
              aria-pressed={l.id === lang.value}
              class={l.id === lang.value ? 'with-icon active' : 'with-icon'}
              onClick={() => {
                setLang(l.id)
                closeLangMenu()
              }}
            >
              <Flag src={l.flag} />
              {l.name}
            </button>
          ))}
        </div>
      )}
    </div>
  )
}

// Bấm ra ngoài hoặc bấm Escape thì đóng menu theme, menu ngôn ngữ và thông báo chia sẻ trang. Thông báo copy không được
// không tự tắt theo giờ, mà nó lại nổi đè lên trang, nên phải đóng được theo cách này.
document.addEventListener('pointerdown', (e) => {
  const target = e.target instanceof Element ? e.target : null
  if (themeMenuOpen.value && !target?.closest('.theme-menu')) themeMenuOpen.value = false
  if (langMenuOpen.value && !target?.closest('.lang-menu')) langMenuOpen.value = false
  if (shareNotice.value?.where === 'page' && !target?.closest('.header-notice')) shareNotice.value = null
})
document.addEventListener('keydown', (e) => {
  if (e.key !== 'Escape') return
  if (themeMenuOpen.value) closeThemeMenu()
  if (langMenuOpen.value) closeLangMenu()
  if (shareNotice.value?.where === 'page') shareNotice.value = null
})

// ---------- Khung cuộn ngang ----------
// Đánh dấu mép trái, mép phải của khung còn phần bị khuất hay không, để CSS làm mờ mép đó. Trình duyệt điện thoại ẩn
// thanh cuộn, nên đây là dấu hiệu cho biết còn cuộn ngang được. Đổi cỡ cửa sổ hay nội dung nở ra thì phần bị khuất cũng
// đổi dù không ai cuộn, nên phải theo dõi cả cỡ của khung lẫn của nội dung.
function useHiddenEdges(ref: RefObject<HTMLElement | null>) {
  useLayoutEffect(() => {
    const wrap = ref.current!
    // Chừa 1px vì scrollLeft có thể là số lẻ.
    const mark = () => {
      wrap.toggleAttribute('data-more-left', wrap.scrollLeft > 1)
      wrap.toggleAttribute('data-more-right', wrap.scrollLeft < wrap.scrollWidth - wrap.clientWidth - 1)
    }
    const observer = new ResizeObserver(mark)
    observer.observe(wrap)
    observer.observe(wrap.firstElementChild!)
    wrap.addEventListener('scroll', mark, { passive: true })
    return () => {
      observer.disconnect()
      wrap.removeEventListener('scroll', mark)
    }
  }, [])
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

// Số lượng theo cấp của một cấu hình, cùng dạng với bảng công trình.
function countsOf(input: Input): Record<string, number[]> {
  const rows: Record<string, number[]> = Object.fromEntries(BUILDINGS.map((b) => [b.id, [0, 0, 0, 0, 0]]))
  for (const b of input.buildings) rows[b.id][b.level - 1] = b.count
  return rows
}

const baseLevel = signal(10)
const stage = signal(defaultStage(10))
const counts = signal(defaultCounts(10, defaultStage(10)))
const timeLimitMinutes = signal(5)
// Một lượt anneal của bước thử cách đặt amp chạy tối đa 1 phút (RUN_TIME_LIMIT_MS trong CenterSweep.ts). Thời gian tối
// đa phải dài hơn mức đó thì mỗi lần "Chạy tiếp" mới chắc chắn xong được ít nhất một lượt.
const MIN_TIME_LIMIT_MINUTES = 2
const seedText = signal('')
// Lỗi lần bấm "Chạy" gần nhất; giữ nguyên object lỗi để câu báo lỗi đổi theo ngôn ngữ.
const configError = signal<unknown>(null)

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
// Lỗi của lần bấm "Chạy" trước không còn đúng khi cấu hình hay bố cục mồi đổi, kể cả khi đổi do mở link chia sẻ.
effect(() => {
  void input.value
  void seedText.value
  configError.value = null
})

function setBaseLevel(level: number) {
  baseLevel.value = level
  stage.value = defaultStage(level)
  counts.value = defaultCounts(level, stage.value)
  shareLinkError.value = null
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
    throw new UserError('layout-not-json')
  }
  const layout = typeof json === 'object' && json !== null && 'layout' in json ? json.layout : json
  return parseLayout(layout)
}

let boardPanel: HTMLElement | null = null

// Trang xếp dọc thì bàn cờ nằm dưới bảng cấu hình, nên bấm "Chạy" xong phải cuộn tới nó. Bàn cờ đã nằm trọn trong màn
// hình, như khi trang chia hai cột, thì nearest không cuộn gì.
function scrollToBoard() {
  const reduced = matchMedia('(prefers-reduced-motion: reduce)').matches
  boardPanel?.scrollIntoView({ block: 'nearest', behavior: reduced ? 'auto' : 'smooth' })
}

async function start() {
  try {
    const seed = seedText.value.trim() === '' ? null : parseSeed(seedText.value)
    await planner.start(input.value, Math.max(MIN_TIME_LIMIT_MINUTES, timeLimitMinutes.value) * 60_000, seed)
    configError.value = null
    shareLinkError.value = null
    view.value = { kind: 'run' }
    // Chờ trang vẽ xong số liệu của lượt mới, vì khung bàn cờ cao thêm.
    requestAnimationFrame(scrollToBoard)
  } catch (error) {
    configError.value = error
  }
}

function statText(b: Building, level: number) {
  return b.kind === 'amp' ? t().ampStat(b.values[level - 1], b.radius) : t().refinerStat(b.values[level - 1])
}

function ConfigPanel() {
  const text = t()
  const tableRef = useRef<HTMLDivElement>(null)
  useHiddenEdges(tableRef)
  const status = planner.run.value?.status
  const key = resultKey(input.value)
  const hasSweep = storage.items.value.some((i) => i.kind === 'sweep' && i.key === key)
  const errors = [...inputErrors.value.map(text.inputError), ...(configError.value !== null ? [errorText(configError.value)] : [])]
  return (
    <section class="panel config-panel">
      <h2>{text.config}</h2>
      <div class="row">
        <label>
          {text.baseLevel}{' '}
          <select value={baseLevel.value} onChange={(e) => setBaseLevel(+e.currentTarget.value)}>
            {Array.from({ length: 11 }, (_, i) => (
              <option value={i + 2}>{i + 2}</option>
            ))}
          </select>
        </label>
        <label>
          {text.stage} <input type="number" min={0} max={19} value={stage.value} onChange={(e) => setStage(e.currentTarget.value)} />
        </label>
        <label title={text.timeLimitTitle}>
          {text.timeLimit}{' '}
          <input
            type="number"
            min={MIN_TIME_LIMIT_MINUTES}
            value={timeLimitMinutes.value}
            onChange={(e) => (timeLimitMinutes.value = Math.max(MIN_TIME_LIMIT_MINUTES, Math.trunc(+e.currentTarget.value) || MIN_TIME_LIMIT_MINUTES))}
          />
        </label>
      </div>
      <div class="row" style="margin-top:10px">
        <button disabled={inputErrors.value.length > 0} onClick={start} title={hasSweep ? text.continueTitle : undefined}>
          {hasSweep ? text.continueRun : text.run}
        </button>
        <button disabled={status !== 'running'} onClick={() => planner.pause()}>
          {text.pause}
        </button>
        <button disabled={status !== 'paused'} onClick={() => planner.resume()}>
          {text.resume}
        </button>
        <button disabled={status !== 'running' && status !== 'paused'} onClick={() => planner.stop()}>
          {text.stop}
        </button>
      </div>
      {errors.length > 0 && <p class="error">{errors.join('\n')}</p>}
      <div class="table-wrap" style="margin-top:10px" ref={tableRef}>
        <table>
          <thead>
            <tr>
              <th rowSpan={2}>{text.building}</th>
              <th rowSpan={2}>{text.unlock}</th>
              <th rowSpan={2}>{text.limit}</th>
              <th colSpan={5}>{text.countByLevel}</th>
            </tr>
            <tr>
              {[1, 2, 3, 4, 5].map((level) => (
                <th>{text.level(level)}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {BUILDINGS.map((b) => {
              const locked = isUnlocked(b, baseLevel.value, stage.value) ? '' : 'locked'
              return (
                <tr>
                  <td class={locked}>
                    <span class="swatch">
                      <Shape b={b} />
                    </span>
                    {b.name}
                  </td>
                  <td class={locked}>{b.buy.level !== undefined ? text.unlockAtBase(b.buy.level) : text.unlockAtStage(b.buy.stage!)}</td>
                  <td>{deployLimit(b, baseLevel.value)}</td>
                  {[1, 2, 3, 4, 5].map((level) => (
                    <td>
                      <input
                        type="number"
                        min={0}
                        max={99}
                        value={counts.value[b.id][level - 1]}
                        disabled={!editable(b, level)}
                        title={text.levelStat(level, statText(b, level))}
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
        <summary>{text.seed}</summary>
        <p class="muted">{text.seedHelp('{"pieces": [...], "centers": [...]}')}</p>
        <textarea value={seedText.value} onInput={(e) => (seedText.value = e.currentTarget.value)} />
      </details>
    </section>
  )
}

// ---------- Bàn cờ ----------
// shared: bố cục mở từ link chia sẻ, chưa lưu; input là cấu hình suy ra từ link.
type View = { kind: 'run' } | { kind: 'preview' } | { kind: 'saved'; key: string } | { kind: 'shared'; input: Input; layout: Layout }
const view = signal<View>({ kind: 'run' })
// Amp đang rê chuột vào: tô vùng của nó.
const hover = signal<{ x: number; y: number; radius: number; color: string } | null>(null)
// Ô có công trình hay center mà user bấm vào: dòng dưới bàn cờ ghi thông tin của nó, và nếu là amp thì tô vùng. Màn cảm
// ứng không rê chuột được nên xem bằng cách này.
const picked = signal<{ x: number; y: number } | null>(null)
// Bố cục user đang dời, xoay hay lật từ kết quả hay bố cục chia sẻ đang xem, chưa lưu; null khi chưa biến hình gì.
const draft = signal<Layout | null>(null)
// Kết quả lần bấm "Lưu" gần nhất: đã lưu, hoặc object lỗi để câu báo lỗi đổi theo ngôn ngữ.
const draftNotice = signal<{ saved: true } | { error: unknown } | null>(null)
// Bố cục mẫu user vừa chọn bằng hai nút chuyển bố cục mẫu; null khi chưa chọn, lúc đó trang tìm bố cục mẫu trùng với bố cục đang xem.
const sampleIndex = signal<number | null>(null)
// Lỗi khi mở link chia sẻ bố cục.
const shareLinkError = signal<unknown>(null)
// Thông báo của nút "Chia sẻ bố cục" thuộc về bố cục lúc bấm, nên đổi view hay bản nháp thì xoá nó.
effect(() => {
  void view.value
  void draft.value
  if (shareNotice.peek()?.where === 'layout') shareNotice.value = null
})

function resetDraft() {
  draft.value = null
  draftNotice.value = null
  sampleIndex.value = null
}

function showSaved(result: SavedResult) {
  resetDraft()
  shareLinkError.value = null
  view.value = { kind: 'saved', key: result.key }
}

function clearShareHash() {
  if (location.hash !== '') history.replaceState(null, '', location.pathname + location.search)
}

function failShareLink(error: unknown) {
  clearShareHash()
  shareLinkError.value = error
}

// Mở link chia sẻ bố cục: điền cấu hình vào bảng và hiện bố cục thành bản nháp chưa lưu. Mở được hay không thì cũng xoá
// hash khỏi URL, nên tải lại trang không mở lại link đó, còn dán lại cùng link vẫn mở được. Link hỏng thì lỗi hiện phía
// trên bản đồ tới khi user chuyển sang xem thứ khác. Đang có bố cục sửa dở chưa lưu thì hỏi trước khi bỏ nó.
function openShareLink() {
  let shared
  try {
    shared = parseShareHash(location.hash)
  } catch (error) {
    failShareLink(error)
    return
  }
  if (shared === null) return
  const errors = validateInput(shared.input)
  if (errors.length > 0) return failShareLink(new UserError('input-invalid', { errors }))
  if (!fits(shared.layout, boardFor(shared.input.baseLevel))) return failShareLink(new UserError('layout-outside-board'))
  if (hasOverlap(shared.layout)) return failShareLink(new UserError('layout-overlap'))
  if (evaluateLayout(shared.layout).inactive > 0) return failShareLink(new UserError('layout-inactive'))
  clearShareHash()
  if (draftChanged(viewingLayout(view.value)) && !confirm(t().discardDraft)) return
  shareLinkError.value = null
  baseLevel.value = shared.input.baseLevel
  stage.value = shared.input.stage
  counts.value = countsOf(shared.input)
  resetDraft()
  view.value = { kind: 'shared', input: shared.input, layout: shared.layout }
}

function leaveShared() {
  resetDraft()
  view.value = { kind: 'preview' }
}

// Bố cục mẫu trong layouts/ theo khoá kết quả, kèm năng lượng và số center chung của chúng; đọc một lần mỗi khoá.
interface Samples {
  layouts: Layout[]
  ids: string[]
  energy: number
  centers: number
}
const samplesByKey = new Map<string, Samples>()
const layoutId = (l: Layout) =>
  JSON.stringify([l.pieces.map((p) => `${p.x}:${p.y}:${p.id}:${p.level}`).sort(), l.centers.map((c) => `${c.x}:${c.y}:${c.type}`).sort()])

function samplesOf(key: string): Samples {
  let samples = samplesByKey.get(key)
  if (samples === undefined) {
    const layouts = sampleLayouts(key)
    const energy = layouts.length > 0 ? evaluateLayout(layouts[0]).energy : 0
    samples = { layouts, ids: layouts.map(layoutId), energy, centers: layouts[0]?.centers.length ?? 0 }
    samplesByKey.set(key, samples)
  }
  return samples
}

// Bố cục mẫu mà kết quả nhận được làm bố cục của nó: cùng năng lượng và cùng số center, như saveLayout đòi hỏi.
function samplesFor(result: SavedResult): Samples | null {
  const samples = samplesOf(result.key)
  if (samples.layouts.length === 0 || Math.abs(samples.energy - result.energy) > 1e-6 || samples.centers !== result.centers) return null
  return samples
}

// Bố cục gốc mà bản nháp được so với: bố cục mẫu vừa chọn, hoặc bố cục của kết quả hay link chia sẻ đang xem. Chọn bố
// cục mẫu chỉ để xem, nên bản nháp chỉ tính là đã sửa khi khác bố cục gốc. Ngoài hai view đó thì không có bố cục gốc,
// và bản nháp còn sót lại (đổi cấp căn cứ hay bấm Chạy không xoá nó) không tính là đang sửa.
function viewingLayout(v: View): Layout | null {
  if (v.kind === 'shared') return v.layout
  if (v.kind !== 'saved') return null
  const saved = planner.results.value.find((r) => r.key === v.key)
  if (saved === undefined) return null
  const samples = samplesFor(saved)
  return samples !== null && sampleIndex.value !== null ? samples.layouts[sampleIndex.value] : saved.layout
}

const draftChanged = (viewing: Layout | null) => draft.value !== null && viewing !== null && layoutId(draft.value) !== layoutId(viewing)

// Thông tin của một công trình, dùng cho tooltip và dòng dưới bàn cờ; detail là phần evaluateLayout tính cho refiner.
function pieceText(piece: Layout['pieces'][number], detail: RefinerDetail | undefined): string {
  const b = BUILDING_BY_ID.get(piece.id)!
  const value = b.values[piece.level - 1]
  if (detail === undefined) return t().ampTitle(b.name, piece.level, value, b.radius)
  return t().refinerTitle(b.name, piece.level, value, detail.factor, fmt(detail.energy), detail.active)
}

// Dòng dưới bàn cờ: thông tin của ô đang chọn, chưa chọn ô nào thì ghi cách xem.
function PickedInfo({ layout }: { layout: Layout }) {
  const cell = picked.value
  const here = (c: { x: number; y: number }) => cell !== null && c.x === cell.x && c.y === cell.y
  const center = layout.centers.find(here)
  const piece = layout.pieces.find(here)
  if (center !== undefined) return <p class="picked-info">{CENTER_NAMES[center.type]}</p>
  if (piece !== undefined) return <p class="picked-info">{pieceText(piece, evaluateLayout(layout).details.find(here))}</p>
  return <p class="picked-info muted">{t().pickHint}</p>
}

// Bảng vẽ đúng lưới GRID_WIDTH x GRID_HEIGHT; bản nháp đang dời có ô ra ngoài lưới thì bảng nở thêm hàng, cột tới đó.
function Board({ layout, level }: { layout: Layout | null; level: number }) {
  const text = t()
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
  const pickedAt = picked.value === null ? null : at(picked.value.x, picked.value.y)
  const pickedPiece = pickedAt === null ? undefined : pieces.get(pickedAt)
  const pickedBuilding = pickedPiece && BUILDING_BY_ID.get(pickedPiece.id)!
  // Amp đang rê chuột vào được ưu tiên hơn amp đã bấm chọn.
  const h =
    hover.value ??
    (pickedPiece && pickedBuilding?.kind === 'amp'
      ? { x: pickedPiece.x, y: pickedPiece.y, radius: pickedBuilding.radius, color: fill(pickedBuilding) }
      : null)
  const cells = []
  // Đỉnh của đa giác cắt lớp gạch chéo, tính theo % của lưới. Mỗi ô blocked là một hình vuông, nối với góc 0 0 bằng một
  // đoạn đi rồi về trùng nhau nên đoạn nối không có diện tích.
  const hatchClip: string[] = []
  for (let y = minY; y <= maxY; y++) {
    for (let x = minX; x <= maxX; x++) {
      const index = at(x, y)
      const open = isOpen(board, x, y)
      const lit = open && h !== null && Math.abs(x - h.x) + Math.abs(y - h.y) <= h.radius
      const center = centers.get(index)
      const piece = pieces.get(index)
      // Công trình đè lên ô không đặt được hay nằm ngoài lưới chỉ có ở bản nháp đang dời: viền đỏ thay cho gạch chéo.
      const empty = inGrid(x, y) ? 'blocked' : 'outside'
      const classes = ['cell', open ? '' : center || piece ? 'bad' : empty, lit ? 'hl' : '', index === pickedAt && (center || piece) ? 'picked' : '']
      const pick = () => (picked.value = { x, y })
      if (center) {
        cells.push(
          <div class={[...classes, 'center'].join(' ')} title={CENTER_NAMES[center.type]} onClick={pick}>
            <CenterShape type={center.type} />
          </div>,
        )
      } else if (piece) {
        const b = BUILDING_BY_ID.get(piece.id)!
        const title = pieceText(piece, details.get(index))
        if (b.kind === 'amp') {
          cells.push(
            <div
              class={[...classes, 'piece', 'amp'].join(' ')}
              title={title}
              onClick={pick}
              onMouseEnter={() => (hover.value = { x, y, radius: b.radius, color: fill(b) })}
              onMouseLeave={() => (hover.value = null)}
            >
              <Shape b={b} level={piece.level} />
            </div>,
          )
        } else {
          cells.push(
            <div class={[...classes, 'piece'].join(' ')} title={title} onClick={pick}>
              <Shape b={b} level={piece.level} />
            </div>,
          )
        }
      } else if (!inGrid(x, y)) {
        cells.push(<div class={classes.join(' ')} title={text.outsideMap} />)
      } else {
        if (!open) {
          const corner = (dx: number, dy: number) => `${((x + dx) * 100) / GRID_WIDTH}% ${((y + dy) * 100) / GRID_HEIGHT}%`
          hatchClip.push('0 0', corner(0, 0), corner(1, 0), corner(1, 1), corner(0, 1), corner(0, 0), '0 0')
        }
        cells.push(<div class={classes.join(' ')} title={open ? undefined : text.blockedCell} />)
      }
    }
  }
  return (
    <div
      class="board"
      style={{ '--cols': maxX - minX + 1, '--rows': maxY - minY + 1, '--left': -minX, '--top': -minY, '--zone': h?.color }}
      onClick={(e) => {
        // Bấm vào ô trống thì bỏ chọn.
        if (e.target instanceof Element && e.target.closest('.piece, .center') === null) picked.value = null
      }}
    >
      <div class="hatch" style={{ clipPath: `polygon(${hatchClip.join(', ')})` }} />
      {cells}
    </div>
  )
}

function Legend() {
  const text = t()
  return (
    <div class="legend">
      <span class="legend-label">Center</span>
      <div class="legend-items">
        {text.centerShort.map((name, type) => (
          <span>
            <span class="swatch">
              <CenterShape type={type} />
            </span>
            {name}
          </span>
        ))}
      </div>
      <span class="legend-label">Refiner</span>
      <div class="legend-items">
        {BUILDINGS.filter((b) => b.kind === 'refiner').map((b) => (
          <span>
            <span class="swatch">
              <Shape b={b} />
            </span>
            {b.needs.length === CENTER_NAMES.length ? text.efficientShort : b.needs.map((type) => text.centerShort[type]).join('-')}
          </span>
        ))}
      </div>
      <span class="legend-label">Amp</span>
      <div class="legend-items">
        {BUILDINGS.filter((b) => b.kind === 'amp').map((b) => (
          <span>
            <span class="swatch">
              <Shape b={b} />
            </span>
            {text.legendAmp(b.name, b.radius)}
          </span>
        ))}
      </div>
      <span />
      <div class="legend-items">
        <span>
          <span class="lv-sample">II</span>
          {text.legendLevel}
        </span>
        <span>
          <span class="swatch blocked" />
          {text.legendBlocked}
        </span>
      </div>
    </div>
  )
}

function centersText(centers: number, lowerBound: number, proven: boolean): ComponentChildren {
  return proven ? (
    <>
      {centers} <span class="badge ok">{t().minimum}</span>
    </>
  ) : (
    <>
      {centers} <span class="muted">{t().lowerBound(lowerBound)}</span>
    </>
  )
}

function phaseText(run: RunState, num: (key: string) => number | undefined): string {
  const text = t()
  switch (run.phase) {
    case 'pack':
      return text.phasePack
    case 'seed':
      return text.phaseSeed(num('run') ?? 0, num('runs') ?? '?')
    case 'bound':
      return text.phaseBound
    case 'reduce':
      return text.phaseReduce
    case 'centers':
      return (num('candidates') ?? 0) < 0
        ? text.phaseListAmps(num('limit'), num('centers'))
        : text.phaseTryAmps(num('limit'), num('tried'), num('candidates'), num('centers'), num('lowerBound'))
    default:
      return text.phaseSearch
  }
}

function RunStats({ run }: { run: RunState }) {
  const text = t()
  const p = run.progress ?? {}
  const num = (key: string) => (typeof p[key] === 'number' ? (p[key] as number) : undefined)
  const progressBest = num('best') ?? 0
  const bestEnergy = run.best?.energy ?? (progressBest > 0 ? progressBest : null)
  const proven = run.proven && run.status === 'done'
  const searched = (key: string) => (typeof run.searchProgress?.[key] === 'number' ? (run.searchProgress[key] as number) : undefined)
  const nodes = searched('nodes')
  const rate = num('rate')
  const totalLog = searched('totalLog')
  return (
    <div class="stats">
      <div>
        <span>{text.statusLabel}</span>
        {text.status[run.status]}
        {run.error && <pre>{run.error}</pre>}
      </div>
      <div>
        <span>{text.phase}</span>
        {run.progress === null ? '-' : phaseText(run, num)}
      </div>
      <div>
        <span>{text.bestEnergy}</span>
        {bestEnergy !== null ? fmt(bestEnergy) : '-'} <span class="muted">{text.withoutAmps(fmt(run.baseEnergy))}</span>
      </div>
      <div>
        <span>{text.upperBound(text.boundSource[run.upperBoundSource] ?? text.boundSource.ceiling)}</span>
        {fmt(run.upperBound)}
        {bestEnergy !== null && <span class="muted"> {text.toGo(fmt(run.upperBound - bestEnergy))}</span>}
        {run.boundTimedOut && <span class="muted">{text.boundTimedOut}</span>}
      </div>
      <div>
        <span>{text.ceiling}</span>
        {fmt(run.ceiling)}
      </div>
      <div>
        <span>{text.provenOptimal}</span>
        {proven ? <span class="badge ok">{text.yes(text.provenBy[run.provenBy ?? ''] ?? run.provenBy ?? '')}</span> : <span class="badge warn">{text.no}</span>}
      </div>
      <div>
        <span>{text.processCenters}</span>
        {run.best ? run.best.layout.centers.length : '-'}
      </div>
      <div>
        <span>{text.nodes}</span>
        {nodes !== undefined ? nodes.toLocaleString(locale()) : '-'}
        {rate ? (
          <span class="muted">
            {' '}
            ({Math.round(rate).toLocaleString(locale())}
            {text.perSecond})
          </span>
        ) : null}
      </div>
      <div>
        <span>{text.layoutKofN}</span>
        {totalLog !== undefined ? (
          <>
            {fmtLog(searched('doneLog'))} / {fmtLog(totalLog)}
          </>
        ) : (
          '-'
        )}
      </div>
      <div>
        <span>{text.treeDone}</span>
        {totalLog !== undefined ? fmtPercent(searched('doneLog'), totalLog) : '-'}
      </div>
    </div>
  )
}

function SavedStats({ r }: { r: SavedResult }) {
  const text = t()
  return (
    <div class="stats">
      <div>
        <span>{text.energy}</span>
        {fmt(r.energy)}
      </div>
      <div>
        <span>{text.upperBound(text.boundSource[r.upperBoundSource] ?? text.boundSource.ceiling)}</span>
        {fmt(r.upperBound)} ({text.toGo(fmt(r.gap))})
      </div>
      <div>
        <span>{text.statusLabel}</span>
        {r.proven ? (
          <span class="badge ok">{text.provenOptimalBy(text.provenBy[r.provenBy ?? ''] ?? r.provenBy ?? '')}</span>
        ) : (
          <span class="badge warn">{text.notProven}</span>
        )}
      </div>
      <div>
        <span>{text.processCenters}</span>
        {centersText(r.centers, r.centersLowerBound, r.centersProven)}
      </div>
      <div class="wide">
        <span>{text.key}</span>
        <code>{r.key}</code>
      </div>
    </div>
  )
}

// Năng lượng và số center của bố cục chia sẻ do trang tính lại, kèm so sánh với kết quả đã lưu của cùng cấu hình.
function SharedStats({ input, layout, previous }: { input: Input; layout: Layout; previous: SavedResult | null }) {
  const text = t()
  const evaluation = evaluateLayout(layout)
  const centers = layout.centers.length
  const lowerBound = centerLowerBoundAt(input, evaluation.energy)
  const verdict = sharedVerdict(previous, evaluation.energy, centers)
  const compare =
    verdict === 'new'
      ? text.sharedNew
      : verdict === 'better'
        ? text.sharedBetter(fmt(previous!.energy), previous!.centers)
        : verdict === 'same'
          ? text.sharedSame
          : text.sharedWorse(fmt(previous!.energy), previous!.centers)
  return (
    <>
      <p class="muted">{text.sharedNote}</p>
      <div class="stats">
        <div>
          <span>{text.energy}</span>
          {fmt(evaluation.energy)}
        </div>
        <div>
          <span>{text.processCenters}</span>
          {centersText(centers, lowerBound, evaluation.inactive === 0 && centers === lowerBound)}
        </div>
        <div class="wide">
          <span>{text.sharedCompare}</span>
          {compare}
        </div>
      </div>
    </>
  )
}

// Nút lật qua bố cục mẫu và nút dời, xoay, lật cả bố cục đang xem. Mỗi lần bấm chỉ đổi bản nháp; "Lưu" gọi onSave, khoá
// khi canSave là false hay còn ô đè lên ô không đặt được.
function TransformBar(props: {
  layout: Layout
  level: number
  samples: { layouts: Layout[]; ids: string[] } | null
  canSave: boolean
  canCancel: boolean
  onSave: () => Promise<SavedResult>
  onCancel: () => void
}) {
  const text = t()
  const { layout, samples } = props
  const board = boardFor(props.level)
  const bad = [...layout.pieces, ...layout.centers].filter((c) => !isOpen(board, c.x, c.y)).length
  const step = (icon: ComponentChildren, title: string, next: Layout | null) => (
    <button
      class="icon-button"
      title={title}
      aria-label={title}
      disabled={next === null}
      onClick={() => {
        draft.value = next
        draftNotice.value = null
      }}
    >
      {icon}
    </button>
  )
  const save = async () => {
    try {
      showSaved(await props.onSave())
      draftNotice.value = { saved: true }
    } catch (error) {
      draftNotice.value = { error }
    }
  }
  const shown = samples === null ? -1 : (sampleIndex.value ?? samples.ids.indexOf(layoutId(layout)))
  const pick = (index: number) => {
    const n = samples!.layouts.length
    const i = (index + n) % n
    sampleIndex.value = i
    draft.value = samples!.layouts[i]
    draftNotice.value = null
  }
  const notice = draftNotice.value
  return (
    <>
      <div class="toolbar">
        {samples !== null && (
          <div class="tool-group">
            <span class="muted" title={text.samplesTitle}>
              {text.samples}
            </span>
            <button
              class="icon-button"
              title={text.previousSample}
              aria-label={text.previousSample}
              onClick={() => pick(shown < 0 ? samples.layouts.length - 1 : shown - 1)}
            >
              <IconChevronLeft class="icon" aria-hidden="true" />
            </button>
            <span>
              {shown < 0 ? '-' : shown + 1}/{samples.layouts.length}
            </span>
            <button class="icon-button" title={text.nextSample} aria-label={text.nextSample} onClick={() => pick(shown + 1)}>
              <IconChevronRight class="icon" aria-hidden="true" />
            </button>
          </div>
        )}
        <div class="tool-group">
          <span class="muted">{text.move}</span>
          {step(<IconArrowUp class="icon" aria-hidden="true" />, text.upTitle, translate(layout, 0, -1))}
          {step(<IconArrowDown class="icon" aria-hidden="true" />, text.downTitle, translate(layout, 0, 1))}
          {step(<IconArrowLeft class="icon" aria-hidden="true" />, text.leftTitle, translate(layout, -1, 0))}
          {step(<IconArrowRight class="icon" aria-hidden="true" />, text.rightTitle, translate(layout, 1, 0))}
        </div>
        <div class="tool-group">
          <span class="muted">{text.rotateFlip}</span>
          {step(<IconRotate class="icon" aria-hidden="true" />, text.rotateLeftTitle, rotateLeft(layout))}
          {step(<IconRotateClockwise class="icon" aria-hidden="true" />, text.rotateRightTitle, rotateRight(layout))}
          {step(<IconFlipHorizontal class="icon" aria-hidden="true" />, text.flipHTitle, flipHorizontal(layout))}
          {step(<IconFlipVertical class="icon" aria-hidden="true" />, text.flipVTitle, flipVertical(layout))}
        </div>
        <div class="tool-group end">
          <button class="primary" disabled={!props.canSave || bad > 0} onClick={save}>
            {text.save}
          </button>
          <button disabled={!props.canCancel} onClick={props.onCancel}>
            {text.cancel}
          </button>
        </div>
      </div>
      {bad > 0 && <p class="error">{text.badCells(bad)}</p>}
      {notice !== null && ('saved' in notice ? <p class="muted">{text.layoutSaved}</p> : <p class="error">{errorText(notice.error)}</p>)}
    </>
  )
}

// Khung bàn cờ nhỏ hơn bản đồ thì cuộn sao cho các công trình và center nằm giữa khung.
function centerOnLayout(wrap: HTMLElement) {
  const items = wrap.querySelectorAll('.piece, .center')
  if (items.length === 0) return
  let left = Infinity
  let right = -Infinity
  let top = Infinity
  let bottom = -Infinity
  for (const item of items) {
    const r = item.getBoundingClientRect()
    left = Math.min(left, r.left)
    right = Math.max(right, r.right)
    top = Math.min(top, r.top)
    bottom = Math.max(bottom, r.bottom)
  }
  const frame = wrap.getBoundingClientRect()
  wrap.scrollLeft += (left + right) / 2 - (frame.left + frame.width / 2)
  wrap.scrollTop += (top + bottom) / 2 - (frame.top + frame.height / 2)
}

function BoardPanel() {
  const text = t()
  const v = view.value
  const run = planner.run.value
  const wrapRef = useRef<HTMLDivElement>(null)
  const back = run && (
    <button
      onClick={() => {
        shareLinkError.value = null
        view.value = { kind: 'run' }
      }}
    >
      {text.backToRun}
    </button>
  )
  let title: ComponentChildren
  let stats: ComponentChildren
  let tools: ComponentChildren = null
  let layout: Layout | null = null
  let level: number
  // Khoá của cấu hình trong bảng khi bàn cờ đang hiện bố cục mẫu của nó.
  let sampleKey: string | null = null
  // Đọc kết quả mới nhất theo khoá, nên lần ghi nào tới sau khi bấm vào dòng cũng hiện ra; kết quả đã bị xoá thì hiện bố
  // cục mẫu của cấu hình trong bảng, không có bố cục mẫu thì hiện bản đồ trống.
  const saved = v.kind === 'saved' ? planner.results.value.find((r) => r.key === v.key) : undefined
  if (saved !== undefined) {
    title = text.savedTitle(saved.baseLevel)
    stats = <SavedStats r={saved} />
    layout = draft.value ?? saved.layout
    level = saved.baseLevel
    // Lưu chỉ bật khi user đã dời, xoay hay lật bố cục gốc; dời đi rồi dời về đúng chỗ cũ thì không còn gì để lưu. Huỷ bật
    // khi bàn cờ đang hiện thứ khác bố cục đã lưu, kể cả khi chỉ chuyển sang bố cục mẫu khác, và luôn quay về bố cục đã lưu.
    tools = (
      <TransformBar
        layout={layout}
        level={level}
        samples={samplesFor(saved)}
        canSave={draftChanged(viewingLayout(v))}
        canCancel={draftChanged(saved.layout)}
        onSave={() => planner.saveLayout(saved.key, draft.value!)}
        onCancel={resetDraft}
      />
    )
  } else if (v.kind === 'shared') {
    // Cùng quy tắc với saveShared: kết quả đã lưu chồng ô thì coi như chưa có.
    const previous = trusted(planner.results.value.find((r) => r.key === resultKey(v.input)))
    const shown = draft.value ?? v.layout
    title = text.sharedTitle(v.input.baseLevel)
    stats = <SharedStats input={v.input} layout={shown} previous={previous} />
    layout = shown
    level = v.input.baseLevel
    tools = (
      <TransformBar
        layout={shown}
        level={level}
        samples={null}
        canSave={sharedVerdict(previous, evaluateLayout(shown).energy, shown.centers.length) !== 'worse'}
        canCancel={true}
        onSave={() => planner.saveShared(v.input, shown)}
        onCancel={() => (draftChanged(v.layout) ? resetDraft() : leaveShared())}
      />
    )
  } else if (v.kind !== 'run' || run === null) {
    level = baseLevel.value
    // Cấu hình hợp lệ có bố cục mẫu thì hiện luôn bố cục đó, không thì hiện bản đồ trống.
    const key = resultKey(input.value)
    const samples = samplesOf(key)
    if (inputErrors.value.length === 0 && samples.layouts.length > 0) {
      sampleKey = key
      layout = samples.layouts[0]
      title = text.sampleTitle(level)
      const lowerBound = centerLowerBoundAt(input.value, samples.energy)
      stats = (
        <>
          <p class="muted">{text.sampleNote}</p>
          <div class="stats">
            <div>
              <span>{text.energy}</span>
              {fmt(samples.energy)}
            </div>
            <div>
              <span>{text.processCenters}</span>
              {centersText(samples.centers, lowerBound, samples.centers === lowerBound)}
            </div>
          </div>
        </>
      )
    } else {
      const open = boardFor(level).open.reduce((sum, x) => sum + x, 0)
      title = text.mapTitle(level)
      stats = (
        <div class="stats">
          <div>
            <span>{text.openCells}</span>
            {open} / {GRID_WIDTH * GRID_HEIGHT}
          </div>
          {run === null && <div class="muted">{text.noRuns}</div>}
        </div>
      )
    }
  } else {
    title = text.currentRun
    stats = <RunStats run={run} />
    layout = run.best?.layout ?? null
    level = run.input.baseLevel
  }
  const shareLevel = level
  const shareable = layout !== null && fits(layout, boardFor(level)) ? layout : null
  const layoutUrl = () => homeUrl() + shareHash(shareLevel, shareable!)
  // Thông báo chỉ hiện khi link trong đó vẫn là link của bố cục đang xem: đổi view, đổi bản nháp hay lượt chạy ra bố cục
  // mới thì thông báo cũ ẩn đi.
  const notice = shareNotice.value
  const showNotice = notice?.where === 'layout' && shareable !== null && notice.url === layoutUrl()
  // Chỉ cuộn khi chuyển sang xem thứ khác: đổi view, chọn bố cục mẫu khác, đổi cấu hình khi đang hiện bố cục mẫu, hay
  // lượt chạy vừa có bố cục đầu tiên. Dời, xoay, lật bản nháp hay lượt chạy ra bố cục tốt hơn thì giữ chỗ user đang cuộn
  // tới.
  useLayoutEffect(() => {
    if (wrapRef.current !== null) centerOnLayout(wrapRef.current)
  }, [v, sampleIndex.value, layout === null, level, sampleKey])
  // Ô đang chọn chỉ ghi toạ độ, nên chuyển sang xem thứ khác hay bàn cờ hiện bố cục khác thì bỏ chọn.
  useLayoutEffect(() => {
    picked.value = null
  }, [v, layout === null ? null : layoutId(layout)])
  useHiddenEdges(wrapRef)
  return (
    <section
      class="panel board-panel"
      ref={(el) => {
        boardPanel = el
      }}
    >
      {shareLinkError.value !== null && <p class="error">{errorText(shareLinkError.value)}</p>}
      <div class="panel-title">
        <h2>{title}</h2>
        {v.kind !== 'run' && back}
        {shareable !== null && (
          <button class="with-icon" title={text.shareLayoutTitle} onClick={() => void shareUrl(layoutUrl(), 'layout')}>
            <ShareIcon />
            {text.shareLayout}
          </button>
        )}
      </div>
      {showNotice && (
        <div class="row" style="margin-bottom:6px">
          <ShareNotice where="layout" />
        </div>
      )}
      {stats}
      {tools}
      <div class="board-wrap" ref={wrapRef}>
        <Board layout={layout} level={level} />
      </div>
      {layout !== null && <PickedInfo layout={layout} />}
      <Legend />
    </section>
  )
}

// ---------- Dữ liệu đã lưu ----------
const manageOpen = signal(false)
const selected = signal<string[]>([])
const persisted = signal<boolean | null>(null)
// Thông báo của bảng kết quả; giữ số liệu và object lỗi để câu đổi theo ngôn ngữ.
const resultsNotice = signal<
  | { kind: 'imported'; imported: number; skipped: number; badFiles: number }
  | { kind: 'importFailed'; error: unknown }
  | { kind: 'loadFailed'; error: unknown }
  | null
>(null)

// Tách khỏi StoragePanel vì useHiddenEdges cần khung bảng có sẵn lúc component hiện ra, mà StoragePanel đóng thì không vẽ gì.
function StorageTable() {
  const text = t()
  const tableRef = useRef<HTMLDivElement>(null)
  useHiddenEdges(tableRef)
  const items = [...storage.items.value].sort((a, b) => b.usedAt - a.usedAt)
  const toggle = (id: string) => (selected.value = selected.value.includes(id) ? selected.value.filter((x) => x !== id) : [...selected.value, id])
  return (
    <div class="table-wrap" ref={tableRef}>
      <table>
        <thead>
          <tr>
            <th />
            <th>{text.type}</th>
            <th>{text.size}</th>
            <th>{text.lastWritten}</th>
            <th>{text.key}</th>
          </tr>
        </thead>
        <tbody>
          {items.map((i) => (
            <tr>
              <td>
                <input type="checkbox" checked={selected.value.includes(i.id)} onChange={() => toggle(i.id)} />
              </td>
              <td>{i.kind === 'result' ? text.kindResult : text.kindSweep}</td>
              <td>{formatBytes(i.bytes)}</td>
              <td>{new Date(i.usedAt).toLocaleString(locale())}</td>
              <td>
                <code>{i.key}</code>
              </td>
            </tr>
          ))}
          {items.length === 0 && (
            <tr>
              <td colSpan={5} class="muted">
                {text.nothingStored}
              </td>
            </tr>
          )}
        </tbody>
      </table>
    </div>
  )
}

function StoragePanel() {
  const text = t()
  const need = planner.storageFull.value
  if (!manageOpen.value && need === null) return null
  const removeSelected = async () => {
    await planner.removeItems(selected.value)
    selected.value = []
  }
  return (
    <section class="panel storage-panel">
      <h2>{text.storedData}</h2>
      {need !== null && <p class="error">{text.storageFull(formatBytes(STORAGE_LIMIT_BYTES), formatBytes(need))}</p>}
      <p class="muted">{text.storageHelp}</p>
      <StorageTable />
      <div class="row" style="margin-top:10px">
        <button disabled={selected.value.length === 0} onClick={removeSelected}>
          {text.deleteSelected}
        </button>
        <button disabled={need !== null} onClick={() => (manageOpen.value = false)}>
          {text.close}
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
  try {
    resultsNotice.value = { kind: 'imported', ...(await planner.importFiles([...(files ?? [])])) }
  } catch (error) {
    resultsNotice.value = { kind: 'importFailed', error }
  }
}

function resultsNoticeText(): string | null {
  const text = t()
  const notice = resultsNotice.value
  if (notice === null) return null
  if (notice.kind === 'imported') return text.imported(notice.imported, notice.skipped, notice.badFiles)
  return notice.kind === 'importFailed' ? text.importFailed(errorText(notice.error)) : text.loadFailed(errorText(notice.error))
}

function ResultsPanel() {
  const text = t()
  const results = planner.results.value
  const usage = storage.usage.value
  const notice = resultsNoticeText()
  const tableRef = useRef<HTMLDivElement>(null)
  useHiddenEdges(tableRef)
  return (
    <section class="panel results-panel">
      <h2>{text.savedResults}</h2>
      <p class="muted">{text.savedResultsHelp}</p>
      <div class="row" style="margin-bottom:10px">
        <button onClick={exportResults} disabled={results.length === 0}>
          {text.exportFile}
        </button>
        <button onClick={() => document.getElementById('importFile')!.click()}>{text.importFile}</button>
        <input
          id="importFile"
          type="file"
          accept=".json,application/json"
          multiple
          hidden
          onChange={(e) => {
            // Xử lý xong sự kiện thì currentTarget thành null, nên giữ lại ô chọn file để xoá sau khi nhập.
            const picker = e.currentTarget
            void importFiles(picker.files).then(() => (picker.value = ''))
          }}
        />
        <button onClick={() => (manageOpen.value = true)}>{text.manageData}</button>
        <span class="muted">
          {text.used(usage === null ? '?' : formatBytes(usage), formatBytes(STORAGE_LIMIT_BYTES))}
          {persisted.value === false && text.notPersisted}
        </span>
      </div>
      {notice !== null && <p class="muted">{notice}</p>}
      <div class="table-wrap" ref={tableRef}>
        <table>
          <thead>
            <tr>
              <th>{text.levelColumn}</th>
              <th>{text.energy}</th>
              <th>{text.upperBoundColumn}</th>
              <th>{text.statusLabel}</th>
              <th>{text.processCenters}</th>
              <th>{text.updated}</th>
              <th>{text.key}</th>
            </tr>
          </thead>
          <tbody>
            {results.map((r) => (
              <tr class="clickable" onClick={() => showSaved(r)}>
                <td>{r.baseLevel}</td>
                <td>{fmt(r.energy)}</td>
                <td>{fmt(r.upperBound)}</td>
                <td>{r.proven ? <span class="badge ok">{text.optimal}</span> : <span class="badge warn">{text.notProven}</span>}</td>
                <td>{centersText(r.centers, r.centersLowerBound, r.centersProven)}</td>
                <td>{new Date(r.updatedAt).toLocaleString(locale())}</td>
                <td>
                  <code>{r.key}</code>
                </td>
              </tr>
            ))}
            {results.length === 0 && (
              <tr>
                <td colSpan={7} class="muted">
                  {text.noResults}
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
      {/* Màn hẹp xếp theo thứ tự này; màn rộng chia hai cột theo grid-area trong index.html. */}
      <div class="layout">
        <Header />
        <p class="sub">{t().subtitle(WORKERS)}</p>
        <ConfigPanel />
        <BoardPanel />
        <StoragePanel />
        <ResultsPanel />
        <footer class="footer">{t().footer}</footer>
      </div>
    </>
  )
}

void navigator.storage?.persist?.().then((granted) => (persisted.value = granted))
openShareLink()
window.addEventListener('hashchange', openShareLink)
render(<App />, document.getElementById('app')!)
planner.load().catch((error) => (resultsNotice.value = { kind: 'loadFailed', error }))
