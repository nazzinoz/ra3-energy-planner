// Chữ trên trang theo hai ngôn ngữ, tiếng Việt và tiếng Anh. Không có bản Kotlin. Lần đầu mở trang thì lấy ngôn ngữ theo
// trình duyệt (bắt đầu bằng "vi" thì tiếng Việt, còn lại tiếng Anh); user chọn lại thì lưu vào localStorage. Component
// đọc t() lúc render nên tự vẽ lại khi đổi ngôn ngữ.
import { effect, signal } from '@preact/signals'
import { UserError } from './Errors.ts'
import { BUILDING_BY_ID, type InputError } from './Model.ts'
import { STORAGE_LIMIT_BYTES, StorageFull } from './Storage.ts'
import type { Theme } from './Theme.ts'

export type Lang = 'vi' | 'en'

const LANG_KEY = 'ra3-lang'

function initialLang(): Lang {
  try {
    const saved = localStorage.getItem(LANG_KEY)
    if (saved === 'vi' || saved === 'en') return saved
  } catch {
    // Trình duyệt chặn localStorage thì lấy theo ngôn ngữ trình duyệt.
  }
  return navigator.language.toLowerCase().startsWith('vi') ? 'vi' : 'en'
}

export const lang = signal<Lang>(initialLang())

export function setLang(value: Lang) {
  lang.value = value
  try {
    localStorage.setItem(LANG_KEY, value)
  } catch {
    // Không lưu được thì lần sau lại lấy theo ngôn ngữ trình duyệt.
  }
}

// Test chạy file này trên Node, nơi không có document.
effect(() => {
  if (typeof document !== 'undefined') document.documentElement.lang = lang.value
})

export const locale = () => (lang.value === 'vi' ? 'vi-VN' : 'en-US')

const name = (id: string) => BUILDING_BY_ID.get(id)?.name ?? id

const vi = {
  langMenuTitle: 'Ngôn ngữ',
  themeMenuTitle: 'Giao diện',
  themeName: { system: 'Theo hệ thống', light: 'Sáng', dark: 'Tối' } satisfies Record<Theme, string>,
  sharePageTitle: 'Chia sẻ link trang chủ',
  shareLayout: 'Chia sẻ bố cục',
  shareLayoutTitle: 'Chia sẻ link mở ra bố cục đang xem, dưới dạng bản nháp chưa lưu',
  githubTitle: 'Mã nguồn trên GitHub',
  linkCopied: 'Đã copy link.',
  copyFailed: 'Không copy được, link:',
  subtitle: (workers: number) =>
    `Tìm bố cục process center, refiner và amp cho nhiều năng lượng nhất trong New R.I, trên bản đồ căn cứ của từng cấp. Mọi tính toán chạy ngay trong trình duyệt này, trên ${workers} worker.`,

  status: { running: 'Đang chạy', paused: 'Tạm dừng', done: 'Xong', stopped: 'Đã dừng', error: 'Lỗi' } as Record<string, string>,
  provenBy: {
    ceiling: 'chạm mức trần',
    'zone-capacity': 'chạm cận theo sức chứa vùng',
    'zone-split': 'chạm cận chia kho theo vùng',
    exhaustive: 'duyệt hết',
  } as Record<string, string>,
  boundSource: {
    ceiling: 'mức trần',
    'zone-capacity': 'sức chứa vùng',
    'zone-split': 'chia kho theo vùng',
    exhaustive: 'duyệt hết',
  } as Record<string, string>,

  config: 'Cấu hình',
  baseLevel: 'Cấp New R.I',
  stage: 'Màn RA cao nhất đã qua',
  timeLimit: 'Thời gian tối đa tìm số center ít nhất (phút)',
  timeLimitTitle: 'Giới hạn cho bước thử cách đặt amp cần ít process center hơn, tính riêng cho mỗi lần bấm chạy',
  continueTitle: 'Cấu hình này có lượt tìm số center ít nhất đang dở, lần chạy này làm tiếp từ chỗ đã dừng',
  run: 'Chạy',
  continueRun: 'Chạy tiếp',
  pause: 'Tạm dừng',
  resume: 'Tiếp tục',
  stop: 'Dừng',
  building: 'Công trình',
  unlock: 'Mở bán',
  limit: 'Giới hạn',
  countByLevel: 'Số lượng theo cấp',
  level: (level: number) => `Cấp ${level}`,
  unlockAtBase: (level: number) => `Căn cứ cấp ${level}`,
  unlockAtStage: (stage: number) => `Qua RA-${stage}`,
  ampStat: (value: number, radius: number) => `x${value}, bán kính ${radius}`,
  refinerStat: (value: number) => `${value} năng lượng`,
  levelStat: (level: number, stat: string) => `Cấp ${level}: ${stat}`,
  seed: 'Bố cục mồi',
  seedHelp: (example: string) =>
    `Dán JSON của một bố cục tìm được ngoài trang này (dạng ${example}, hoặc một kết quả có trường layout). Bố cục phải có đúng bộ công trình của cấu hình, ở toạ độ nào cũng được: lần chạy tới tự dời nó lên bản đồ và dùng làm mốc.`,

  ampTitle: (building: string, level: number, value: number, radius: number) => `${building} cấp ${level}: x${value}, bán kính ${radius}`,
  refinerTitle: (building: string, level: number, value: number, factor: number, energy: string, active: boolean) =>
    `${building} cấp ${level}: ${value} x ${factor} = ${energy}${active ? '' : ' (chưa hoạt động)'}`,
  outsideMap: 'Ngoài bản đồ',
  blockedCell: 'Không đặt được công trình',
  centerShort: ['Gỗ', 'Đá', 'Sắt'],
  efficientShort: 'Efficient',
  legendAmp: (name: string, radius: number) => `${name} (bán kính ${radius})`,
  legendLevel: 'cấp công trình',
  pickHint: 'Bấm vào refiner để xem năng lượng, vào amp để xem vùng.',
  legendBlocked: 'không đặt được công trình',
  minimum: 'Ít nhất',
  lowerBound: (n: number) => `(cận dưới ${n})`,

  phasePack: 'Dựng bố cục theo vùng amp',
  phaseSeed: (run: number, runs: number | string) => `Tìm mốc ban đầu bằng simulated annealing (${run}/${runs})`,
  phaseBound: 'Tính cận chia kho theo vùng',
  phaseReduce: 'Dời refiner để bớt process center',
  phaseListAmps: (limit: number | undefined, centers: number | undefined) =>
    `Liệt kê cách đặt amp có thể chỉ cần ${limit} process center (đang ${centers})`,
  phaseTryAmps: (limit?: number, tried?: number, candidates?: number, centers?: number, lowerBound?: number) =>
    `Thử cách đặt amp có thể chỉ cần ${limit} process center: ${tried}/${candidates} (đang ${centers}, cận dưới ${lowerBound})`,
  phaseSearch: 'Duyệt theo phương pháp sinh',

  statusLabel: 'Trạng thái',
  phase: 'Giai đoạn',
  bestEnergy: 'Năng lượng tốt nhất',
  withoutAmps: (energy: string) => `(chưa tính amp: ${energy})`,
  upperBound: (source: string) => `Cận trên (${source})`,
  toGo: (gap: string) => `còn cách ${gap}`,
  boundTimedOut: ' (tính cận chia kho bị hết giờ)',
  ceiling: 'Mức trần',
  provenOptimal: 'Đã chứng minh tối ưu',
  yes: (by: string) => `Có (${by})`,
  no: 'Chưa',
  processCenters: 'Process center',
  nodes: 'Số nút đã duyệt',
  perSecond: '/giây',
  layoutKofN: 'Bố cục thứ k / N',
  treeDone: 'Phần cây đã xong',
  energy: 'Năng lượng',
  provenOptimalBy: (by: string) => `Đã chứng minh tối ưu (${by})`,
  notProven: 'Chưa chứng minh',
  key: 'Khoá',

  layoutSaved: 'Đã lưu bố cục.',
  samples: 'Bố cục mẫu:',
  samplesTitle: 'Các bố cục cùng năng lượng và cùng số center trong layouts/, để xem. Bố cục mẫu nào đã dời, xoay hay lật thì lưu được.',
  previousSample: 'Bố cục mẫu trước',
  nextSample: 'Bố cục mẫu sau',
  move: 'Dời:',
  upTitle: 'Dời cả bố cục lên một ô',
  downTitle: 'Dời cả bố cục xuống một ô',
  leftTitle: 'Dời cả bố cục sang trái một ô',
  rightTitle: 'Dời cả bố cục sang phải một ô',
  rotateFlip: 'Xoay, lật:',
  rotateLeftTitle: 'Xoay cả bố cục 90 độ ngược chiều kim đồng hồ',
  rotateRightTitle: 'Xoay cả bố cục 90 độ theo chiều kim đồng hồ',
  flipHTitle: 'Lật cả bố cục trái sang phải',
  flipVTitle: 'Lật cả bố cục trên xuống dưới',
  save: 'Lưu',
  cancel: 'Huỷ',
  badCells: (n: number) =>
    `${n} công trình đè lên ô không đặt được hoặc nằm ngoài bản đồ (viền đỏ). Dời tiếp tới chỗ hợp lệ rồi mới lưu được.`,
  discardDraft: 'Bố cục đang sửa chưa lưu. Mở link mới sẽ bỏ các thay đổi đó, vẫn mở chứ?',

  backToRun: 'Về lượt đang chạy',
  savedTitle: (level: number) => `Kết quả đã lưu: cấp ${level}`,
  sampleTitle: (level: number) => `Bố cục mẫu: cấp ${level}`,
  sampleNote:
    'Bố cục có sẵn cho cấu hình này, đã chứng minh là cho nhiều năng lượng nhất. Căn cứ của bạn khác thì sửa cấu hình rồi bấm "Chạy".',
  mapTitle: (level: number) => `Bản đồ căn cứ cấp ${level}`,
  openCells: 'Ô đặt được công trình',
  noRuns: 'Chưa có lượt nào. Chọn cấu hình rồi bấm "Chạy".',
  currentRun: 'Lượt đang chạy',

  sharedTitle: (level: number) => `Bố cục được chia sẻ: cấp ${level}`,
  sharedNote: 'Bố cục này chưa được lưu. Năng lượng và số center do trang tính lại.',
  sharedCompare: 'So với kết quả đã lưu',
  sharedNew: 'Trình duyệt này chưa có kết quả cho cấu hình này. Bấm "Lưu" để ghi bố cục này thành kết quả.',
  sharedBetter: (energy: string, centers: number) =>
    `Tốt hơn kết quả đã lưu (năng lượng ${energy}, ${centers} center). Bấm "Lưu" để thay kết quả đó.`,
  sharedSame: 'Cùng năng lượng và cùng số center với kết quả đã lưu. Bấm "Lưu" để thay bố cục đã lưu bằng bố cục này.',
  sharedWorse: (energy: string, centers: number) =>
    `Kết quả đã lưu tốt hơn (năng lượng ${energy}, ${centers} center), nên không lưu được bố cục này.`,

  storedData: 'Dữ liệu đã lưu',
  storageFull: (limit: string, need: string) =>
    `Ghi dữ liệu mới sẽ vượt giới hạn ${limit} dù đã xoá hết lượt chạy dở. Chọn mục cần xoá, cần giải phóng thêm khoảng ${need}.`,
  storageHelp: 'Khi đầy, trang tự xoá lượt chạy dở ghi lâu nhất trước; kết quả không bao giờ tự xoá.',
  type: 'Loại',
  size: 'Dung lượng',
  lastWritten: 'Ghi lần cuối',
  kindResult: 'Kết quả',
  kindSweep: 'Lượt chạy dở',
  nothingStored: 'Chưa lưu gì.',
  deleteSelected: 'Xoá mục đã chọn',
  close: 'Đóng',

  imported: (imported: number, skipped: number, badFiles: number) =>
    `Đã nhập ${imported} kết quả${skipped > 0 ? `, bỏ qua ${skipped} kết quả không hợp lệ` : ''}${badFiles > 0 ? `, bỏ qua ${badFiles} file không đọc được` : ''}.`,
  importFailed: (error: string) => `Nhập lỗi: ${error}`,
  savedResults: 'Kết quả đã lưu',
  savedResultsHelp:
    'Mỗi cấu hình (số lượng và cấp của từng công trình) có một kết quả, lưu trong trình duyệt này. Bấm một dòng để xem bố cục. Xoá dữ liệu trình duyệt là mất, nên thỉnh thoảng xuất ra file.',
  exportFile: 'Xuất ra file',
  importFile: 'Nhập từ file',
  manageData: 'Quản lý dữ liệu',
  used: (used: string, limit: string) => `Đã dùng ${used} / ${limit}`,
  notPersisted: ' (trình duyệt chưa cho lưu bền, có thể tự xoá dữ liệu khi đĩa đầy)',
  levelColumn: 'Cấp',
  upperBoundColumn: 'Cận trên',
  updated: 'Cập nhật',
  optimal: 'Tối ưu',
  noResults: 'Chưa có kết quả nào.',
  loadFailed: (error: string) => `Không đọc được dữ liệu đã lưu: ${error}`,

  footer: 'Công cụ do fan làm, không liên quan tới Hypergryph hay Yostar. Số liệu khớp với bản EN của game.',

  inputError: (e: InputError): string => {
    switch (e.code) {
      case 'stage-required':
        return `Căn cứ cấp ${e.baseLevel} cần đã qua RA-${e.requiredStage}`
      case 'locked':
        return `${name(e.building)} chưa mở bán (cần ${e.requiredBaseLevel !== undefined ? `căn cứ cấp ${e.requiredBaseLevel}` : `qua RA-${e.requiredStage}`})`
      case 'over-limit':
        return `${name(e.building)}: ${e.total} cái, vượt giới hạn ${e.limit} của căn cứ cấp ${e.baseLevel}`
      case 'over-max-level':
        return `${name(e.building)}: căn cứ cấp ${e.baseLevel} chỉ nâng được tới cấp ${e.maxLevel}`
    }
  },
  userError: {
    'input-invalid': '',
    'layout-not-json': 'Bố cục mồi không phải JSON hợp lệ',
    'import-not-json': 'File không phải JSON hợp lệ',
    'layout-missing-int': 'Bố cục thiếu số nguyên {key}',
    'layout-missing-array': 'Bố cục thiếu mảng {key}',
    'layout-missing-id': 'Bố cục thiếu id',
    'seed-pieces-mismatch': 'Bố cục mồi không có đúng bộ công trình của cấu hình',
    'saved-result-missing': 'Không còn kết quả đã lưu cho cấu hình này',
    'layout-outside-board': 'Bố cục có ô nằm ngoài chỗ đặt được',
    'layout-changed': 'Bố cục không còn cùng năng lượng và số center với kết quả đã lưu',
    'layout-inactive': 'Bố cục có refiner chưa hoạt động',
    'layout-overlap': 'Bố cục có hai công trình hoặc center nằm chung một ô',
    'share-link-invalid': 'Link chia sẻ bị hỏng hoặc không đúng định dạng',
    'share-saved-better': 'Kết quả đã lưu tốt hơn bố cục này',
  } satisfies Record<UserError['code'], string>,
  storageFullError: (limit: string, need: string) => `Vượt giới hạn ${limit}, cần giải phóng thêm ${need}`,
}

type Strings = typeof vi

const en: Strings = {
  langMenuTitle: 'Language',
  themeMenuTitle: 'Theme',
  themeName: { system: 'System', light: 'Light', dark: 'Dark' },
  sharePageTitle: 'Share a link to the home page',
  shareLayout: 'Share layout',
  shareLayoutTitle: 'Share a link that opens the layout you are viewing as an unsaved draft',
  githubTitle: 'Source code on GitHub',
  linkCopied: 'Link copied.',
  copyFailed: 'Could not copy, link:',
  subtitle: (workers) =>
    `Finds the layout of process centers, refiners and amps that produces the most energy in New R.I, on the base map of each level. All computation runs in this browser, on ${workers} workers.`,

  status: { running: 'Running', paused: 'Paused', done: 'Done', stopped: 'Stopped', error: 'Error' },
  provenBy: {
    ceiling: 'reached the ceiling',
    'zone-capacity': 'reached the zone capacity bound',
    'zone-split': 'reached the zone split bound',
    exhaustive: 'exhaustive search',
  },
  boundSource: { ceiling: 'ceiling', 'zone-capacity': 'zone capacity', 'zone-split': 'zone split', exhaustive: 'exhaustive search' },

  config: 'Configuration',
  baseLevel: 'New R.I level',
  stage: 'Highest RA stage cleared',
  timeLimit: 'Max time to search for the fewest centers (minutes)',
  timeLimitTitle: 'Time limit for trying amp placements that need fewer process centers, counted separately for each run',
  continueTitle: 'This configuration has an unfinished search for the fewest centers; this run continues from where it stopped',
  run: 'Run',
  continueRun: 'Continue',
  pause: 'Pause',
  resume: 'Resume',
  stop: 'Stop',
  building: 'Building',
  unlock: 'Unlocks at',
  limit: 'Limit',
  countByLevel: 'Count by level',
  level: (level) => `Lv ${level}`,
  unlockAtBase: (level) => `Base level ${level}`,
  unlockAtStage: (stage) => `Clear RA-${stage}`,
  ampStat: (value, radius) => `x${value}, radius ${radius}`,
  refinerStat: (value) => `${value} energy`,
  levelStat: (level, stat) => `Lv ${level}: ${stat}`,
  seed: 'Seed layout',
  seedHelp: (example) =>
    `Paste the JSON of a layout found outside this page (in the form ${example}, or a result with a layout field). The layout must have exactly the buildings of the configuration, at any coordinates: the next run moves it onto the map and uses it as a starting point.`,

  ampTitle: (building, level, value, radius) => `${building} Lv ${level}: x${value}, radius ${radius}`,
  refinerTitle: (building, level, value, factor, energy, active) =>
    `${building} Lv ${level}: ${value} x ${factor} = ${energy}${active ? '' : ' (inactive)'}`,
  outsideMap: 'Outside the map',
  blockedCell: 'Buildings cannot be placed here',
  centerShort: ['Wood', 'Stone', 'Iron'],
  efficientShort: 'Efficient',
  legendAmp: (name, radius) => `${name} (radius ${radius})`,
  legendLevel: 'building level',
  pickHint: 'Click a refiner to see its energy, or an amp to see its range.',
  legendBlocked: 'buildings cannot be placed',
  minimum: 'Minimum',
  lowerBound: (n) => `(lower bound ${n})`,

  phasePack: 'Building layouts by amp zone',
  phaseSeed: (run, runs) => `Finding a starting point with simulated annealing (${run}/${runs})`,
  phaseBound: 'Computing the zone split bound',
  phaseReduce: 'Moving refiners to cut process centers',
  phaseListAmps: (limit, centers) => `Listing amp placements that may need only ${limit} process centers (currently ${centers})`,
  phaseTryAmps: (limit, tried, candidates, centers, lowerBound) =>
    `Trying amp placements that may need only ${limit} process centers: ${tried}/${candidates} (currently ${centers}, lower bound ${lowerBound})`,
  phaseSearch: 'Enumerating layouts',

  statusLabel: 'Status',
  phase: 'Phase',
  bestEnergy: 'Best energy',
  withoutAmps: (energy) => `(without amps: ${energy})`,
  upperBound: (source) => `Upper bound (${source})`,
  toGo: (gap) => `${gap} to go`,
  boundTimedOut: ' (zone split bound timed out)',
  ceiling: 'Ceiling',
  provenOptimal: 'Proven optimal',
  yes: (by) => `Yes (${by})`,
  no: 'No',
  processCenters: 'Process centers',
  nodes: 'Nodes searched',
  perSecond: '/s',
  layoutKofN: 'Layout k / N',
  treeDone: 'Search tree done',
  energy: 'Energy',
  provenOptimalBy: (by) => `Proven optimal (${by})`,
  notProven: 'Not proven',
  key: 'Key',

  layoutSaved: 'Layout saved.',
  samples: 'Sample layouts:',
  samplesTitle: 'Layouts in layouts/ with the same energy and number of centers, for viewing. A sample you have moved, rotated or flipped can be saved.',
  previousSample: 'Previous sample layout',
  nextSample: 'Next sample layout',
  move: 'Move:',
  upTitle: 'Move the whole layout up one cell',
  downTitle: 'Move the whole layout down one cell',
  leftTitle: 'Move the whole layout left one cell',
  rightTitle: 'Move the whole layout right one cell',
  rotateFlip: 'Rotate, flip:',
  rotateLeftTitle: 'Rotate the whole layout 90 degrees counterclockwise',
  rotateRightTitle: 'Rotate the whole layout 90 degrees clockwise',
  flipHTitle: 'Flip the whole layout left to right',
  flipVTitle: 'Flip the whole layout top to bottom',
  save: 'Save',
  cancel: 'Cancel',
  badCells: (n) =>
    `${n} buildings sit on cells where nothing can be placed, or outside the map (red outline). Move the layout to a valid spot before saving.`,
  discardDraft: 'The layout you are editing is not saved. Opening the new link discards those changes. Open it anyway?',

  backToRun: 'Back to current run',
  savedTitle: (level) => `Saved result: level ${level}`,
  sampleTitle: (level) => `Sample layout: level ${level}`,
  sampleNote:
    'A ready-made layout for this configuration, proven to produce the most energy. If your base is different, edit the configuration, then click "Run".',
  mapTitle: (level) => `Base map, level ${level}`,
  openCells: 'Buildable cells',
  noRuns: 'No runs yet. Pick a configuration, then click "Run".',
  currentRun: 'Current run',

  sharedTitle: (level) => `Shared layout: level ${level}`,
  sharedNote: 'This layout is not saved yet. Energy and the number of centers are recomputed by the page.',
  sharedCompare: 'Compared with the saved result',
  sharedNew: 'This browser has no result for this configuration yet. Click "Save" to store this layout as the result.',
  sharedBetter: (energy, centers) => `Better than the saved result (energy ${energy}, ${centers} centers). Click "Save" to replace it.`,
  sharedSame: 'Same energy and number of centers as the saved result. Click "Save" to replace the saved layout with this one.',
  sharedWorse: (energy, centers) => `The saved result is better (energy ${energy}, ${centers} centers), so this layout cannot be saved.`,

  storedData: 'Stored data',
  storageFull: (limit, need) =>
    `Writing new data would exceed the ${limit} limit even after deleting every unfinished run. Pick items to delete; about ${need} more must be freed.`,
  storageHelp: 'When storage is full, the page deletes the oldest unfinished runs first; results are never deleted automatically.',
  type: 'Type',
  size: 'Size',
  lastWritten: 'Last written',
  kindResult: 'Result',
  kindSweep: 'Unfinished run',
  nothingStored: 'Nothing stored.',
  deleteSelected: 'Delete selected',
  close: 'Close',

  imported: (imported, skipped, badFiles) =>
    `Imported ${imported} results${skipped > 0 ? `, skipped ${skipped} invalid results` : ''}${badFiles > 0 ? `, skipped ${badFiles} unreadable files` : ''}.`,
  importFailed: (error) => `Import failed: ${error}`,
  savedResults: 'Saved results',
  savedResultsHelp:
    'Each configuration (count and level of every building) has one result, stored in this browser. Click a row to view its layout. Clearing browser data deletes them, so export to a file now and then.',
  exportFile: 'Export to file',
  importFile: 'Import from file',
  manageData: 'Manage data',
  used: (used, limit) => `Used ${used} / ${limit}`,
  notPersisted: ' (the browser has not granted persistent storage, so it may delete the data when the disk is full)',
  levelColumn: 'Level',
  upperBoundColumn: 'Upper bound',
  updated: 'Updated',
  optimal: 'Optimal',
  noResults: 'No results yet.',
  loadFailed: (error) => `Could not read saved data: ${error}`,

  footer: 'Fan-made tool, not affiliated with Hypergryph or Yostar. Data matches the EN version of the game.',

  inputError: (e) => {
    switch (e.code) {
      case 'stage-required':
        return `Base level ${e.baseLevel} requires clearing RA-${e.requiredStage}`
      case 'locked':
        return `${name(e.building)} is not unlocked yet (requires ${e.requiredBaseLevel !== undefined ? `base level ${e.requiredBaseLevel}` : `clearing RA-${e.requiredStage}`})`
      case 'over-limit':
        return `${name(e.building)}: ${e.total} placed, over the limit of ${e.limit} for base level ${e.baseLevel}`
      case 'over-max-level':
        return `${name(e.building)}: base level ${e.baseLevel} only allows upgrades up to level ${e.maxLevel}`
    }
  },
  userError: {
    'input-invalid': '',
    'layout-not-json': 'The seed layout is not valid JSON',
    'import-not-json': 'The file is not valid JSON',
    'layout-missing-int': 'The layout is missing the integer {key}',
    'layout-missing-array': 'The layout is missing the array {key}',
    'layout-missing-id': 'The layout is missing an id',
    'seed-pieces-mismatch': 'The seed layout does not have exactly the buildings of the configuration',
    'saved-result-missing': 'There is no saved result for this configuration anymore',
    'layout-outside-board': 'The layout has cells outside the buildable area',
    'layout-changed': 'The layout no longer has the same energy and number of centers as the saved result',
    'layout-inactive': 'The layout has inactive refiners',
    'layout-overlap': 'The layout has two buildings or centers on the same cell',
    'share-link-invalid': 'The share link is broken or malformed',
    'share-saved-better': 'The saved result is better than this layout',
  },
  storageFullError: (limit, need) => `Over the ${limit} limit, ${need} more must be freed`,
}

export const t = (): Strings => (lang.value === 'vi' ? vi : en)

// Dung lượng dạng "x KB" hay "x,y MB" theo ngôn ngữ đang chọn.
export function formatBytes(bytes: number): string {
  return bytes < 1024 * 1024
    ? `${Math.ceil(bytes / 1024).toLocaleString(locale())} KB`
    : `${(bytes / 1024 / 1024).toLocaleString(locale(), { maximumFractionDigits: 1 })} MB`
}

// Câu báo lỗi theo ngôn ngữ đang chọn. Lỗi không phải UserError hay StorageFull thì in nguyên message.
export function errorText(error: unknown): string {
  const text = t()
  if (error instanceof UserError) {
    if (error.code === 'input-invalid') return (error.params.errors ?? []).map(text.inputError).join('\n')
    return text.userError[error.code].replace('{key}', error.params.key ?? '')
  }
  if (error instanceof StorageFull) return text.storageFullError(formatBytes(STORAGE_LIMIT_BYTES), formatBytes(error.need))
  return error instanceof Error ? error.message : String(error)
}
