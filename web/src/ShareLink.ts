// Link chia sẻ một bố cục. Không có bản Kotlin. Cấp căn cứ và bố cục được nén thành byte, mã hoá base64url, rồi đặt sau
// "#layout=" của URL. Bộ công trình của cấu hình chính là bộ công trình của bố cục, nên link không ghi riêng cấu hình;
// màn RA lấy màn thấp nhất mà cấp căn cứ và bộ công trình đó cần.
//
// Byte của bản VERSION 1: version, cấp căn cứ, số công trình (2 byte), mỗi công trình 3 byte (chỉ số trong BUILDINGS x 8
// + cấp, x, y), số center (2 byte), mỗi center 3 byte (loại, x, y). Toạ độ phải nằm trong lưới, nên chỉ chia sẻ được bố
// cục nằm gọn trên bản đồ.
import { UserError } from './Errors.ts'
import { BUILDINGS, BUILDING_BY_ID, GRID_HEIGHT, GRID_WIDTH, defaultStage, normalizeInput, type Input, type Layout } from './Model.ts'

const VERSION = 1
const PREFIX = '#layout='
const INDEX_BY_ID = new Map(BUILDINGS.map((b, i) => [b.id, i]))

export interface SharedLayout {
  input: Input
  layout: Layout
}

function toBase64Url(bytes: Uint8Array): string {
  let binary = ''
  for (const b of bytes) binary += String.fromCharCode(b)
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
}

function fromBase64Url(text: string): Uint8Array {
  const binary = atob(text.replace(/-/g, '+').replace(/_/g, '/'))
  return Uint8Array.from(binary, (c) => c.charCodeAt(0))
}

// Phần "#layout=..." của link chia sẻ bố cục.
export function shareHash(baseLevel: number, layout: Layout): string {
  const bytes = [VERSION, baseLevel, layout.pieces.length >> 8, layout.pieces.length & 255]
  for (const p of layout.pieces) bytes.push(INDEX_BY_ID.get(p.id)! * 8 + p.level, p.x, p.y)
  bytes.push(layout.centers.length >> 8, layout.centers.length & 255)
  for (const c of layout.centers) bytes.push(c.type, c.x, c.y)
  return PREFIX + toBase64Url(Uint8Array.from(bytes))
}

// Màn RA thấp nhất mà cấp căn cứ và mọi công trình mở bán theo màn trong bố cục cần.
function requiredStage(baseLevel: number, layout: Layout): number {
  let stage = defaultStage(baseLevel)
  for (const p of layout.pieces) {
    const b = BUILDING_BY_ID.get(p.id)!
    if (b.buy.level === undefined) stage = Math.max(stage, b.buy.stage!)
  }
  return stage
}

// null khi hash không phải link chia sẻ bố cục; hash đúng tiền tố mà hỏng thì ném UserError share-link-invalid. Chưa kiểm
// tra cấu hình có hợp lệ hay bố cục có nằm gọn trên bản đồ không.
export function parseShareHash(hash: string): SharedLayout | null {
  if (!hash.startsWith(PREFIX)) return null
  const invalid = new UserError('share-link-invalid')
  let bytes: Uint8Array
  try {
    bytes = fromBase64Url(hash.slice(PREFIX.length))
  } catch {
    throw invalid
  }
  let at = 0
  const next = () => {
    if (at >= bytes.length) throw invalid
    return bytes[at++]
  }
  const inGrid = (x: number, y: number) => x < GRID_WIDTH && y < GRID_HEIGHT
  if (next() !== VERSION) throw invalid
  const baseLevel = next()
  if (baseLevel < 2 || baseLevel > 12) throw invalid
  const layout: Layout = { pieces: [], centers: [] }
  for (let n = next() * 256 + next(); n > 0; n--) {
    const code = next()
    const building = BUILDINGS[code >> 3]
    const level = code & 7
    const x = next()
    const y = next()
    if (building === undefined || level < 1 || level > 5 || !inGrid(x, y)) throw invalid
    layout.pieces.push({ x, y, id: building.id, level })
  }
  for (let n = next() * 256 + next(); n > 0; n--) {
    const type = next()
    const x = next()
    const y = next()
    if (type > 2 || !inGrid(x, y)) throw invalid
    layout.centers.push({ x, y, type })
  }
  if (at !== bytes.length) throw invalid
  const input = normalizeInput(
    baseLevel,
    requiredStage(baseLevel, layout),
    layout.pieces.map((p) => ({ id: p.id, count: 1, level: p.level })),
  )
  return { input, layout }
}
