// Bản TS của src/experiments/kotlin/ra3/JsonCodec.kt. Kiểu của Model.ts đã là object dữ liệu cùng hình dạng với JSON, và
// JSON.stringify tự in số nguyên không có phần ".0", số vô hạn thành null, nên bên này không cần các hàm toJson; chỉ
// còn đọc JSON từ ngoài vào. Bố cục thiếu trường thì ném UserError để trang báo lỗi theo ngôn ngữ đang chọn.
import { UserError } from './Errors.ts'
import { normalizeInput, type Input, type Layout, type RawBuilding } from './Model.ts'

type JsonObject = Record<string, unknown>

const isObject = (x: unknown): x is JsonObject => typeof x === 'object' && x !== null && !Array.isArray(x)

// Số hoặc chuỗi chứa số; giá trị khác, kể cả chuỗi rỗng, là null như JsonObject.double trong Kotlin.
function double(obj: JsonObject, key: string): number | null {
  const x = obj[key]
  if (typeof x === 'number') return x
  if (typeof x !== 'string' || x.trim() === '') return null
  return Number(x.trim())
}

function string(obj: JsonObject, key: string): string | null {
  const x = obj[key]
  return typeof x === 'string' ? x : null
}

export function parseInput(raw: JsonObject): Input {
  const list = Array.isArray(raw.buildings) ? raw.buildings : []
  const buildings: RawBuilding[] = list.filter(isObject).map((b) => ({ id: string(b, 'id'), count: double(b, 'count'), level: double(b, 'level') }))
  return normalizeInput(double(raw, 'baseLevel'), double(raw, 'stage'), buildings)
}

function int(obj: unknown, key: string): number {
  const x = isObject(obj) ? obj[key] : undefined
  if (typeof x !== 'number' || !Number.isInteger(x)) throw new UserError('layout-missing-int', { key })
  return x
}

function array(obj: unknown, key: string): unknown[] {
  const x = isObject(obj) ? obj[key] : undefined
  if (!Array.isArray(x)) throw new UserError('layout-missing-array', { key })
  return x
}

export function parseLayout(element: unknown): Layout {
  return {
    pieces: array(element, 'pieces').map((p) => {
      const id = isObject(p) ? string(p, 'id') : null
      if (id === null) throw new UserError('layout-missing-id')
      return { x: int(p, 'x'), y: int(p, 'y'), id, level: int(p, 'level') }
    }),
    centers: array(element, 'centers').map((c) => ({ x: int(c, 'x'), y: int(c, 'y'), type: int(c, 'type') })),
  }
}
