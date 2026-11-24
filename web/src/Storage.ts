// Lưu dữ liệu của trang vào IndexedDB (qua idb-keyval) và giữ dung lượng dưới STORAGE_LIMIT_BYTES. Không có bản
// Kotlin: bản Kotlin ghi file vào .local/results/. Mỗi mục có hai khoá: data:<id> giữ giá trị, meta:<id> giữ loại, dung
// lượng ước tính và lần ghi cuối, để liệt kê và chọn mục cần xoá mà không phải đọc giá trị (trạng thái chạy dở của bước
// thử cách đặt amp có thể lên vài MB).
//
// Dung lượng đã dùng lấy từ navigator.storage.estimate(): số gần đúng của cả origin chứ không riêng database này. Ghi
// mà vượt giới hạn thì xoá lượt chạy dở ghi lâu nhất trước; kết quả không bao giờ tự xoá. Xoá hết lượt chạy dở mà vẫn
// vượt thì ném StorageFull để trang cho user tự chọn mục cần xoá.
import { signal } from '@preact/signals'
import { createStore, delMany, getMany, keys, setMany } from 'idb-keyval'

export const STORAGE_LIMIT_BYTES = 50 * 1024 * 1024

// result: kết quả của một cấu hình. sweep: trạng thái chạy dở của bước thử cách đặt amp.
export type ItemKind = 'result' | 'sweep'

export interface ItemMeta {
  id: string
  kind: ItemKind
  key: string
  bytes: number
  usedAt: number
}

export interface KeyValueStore {
  keys(): Promise<string[]>
  getMany(keys: string[]): Promise<unknown[]>
  setMany(entries: [string, unknown][]): Promise<void>
  delMany(keys: string[]): Promise<void>
  // Dung lượng đã dùng của cả origin; null khi trình duyệt không báo, khi đó không kiểm tra giới hạn.
  usage(): Promise<number | null>
}

export class StorageFull extends Error {
  readonly need: number

  constructor(need: number) {
    super(`Vượt giới hạn ${STORAGE_LIMIT_BYTES / 1024 / 1024} MB, cần giải phóng thêm ${Math.ceil(need / 1024)} KB`)
    this.need = need
  }
}

// Dung lượng ước tính khi lưu: mảng số theo số byte, chuỗi 2 byte mỗi ký tự, số và giá trị khác 8 byte.
export function sizeOf(value: unknown): number {
  if (ArrayBuffer.isView(value)) return value.byteLength
  if (typeof value === 'string') return 2 * value.length
  if (Array.isArray(value)) return value.reduce((sum: number, x) => sum + sizeOf(x), 0)
  if (typeof value === 'object' && value !== null) {
    return Object.entries(value).reduce((sum, [k, v]) => sum + 2 * k.length + sizeOf(v), 0)
  }
  return 8
}

// Lượt chạy dở cần xoá để giải phóng need byte, ghi lâu nhất xoá trước; null nếu xoá hết vẫn không đủ.
export function pickEvictions(items: ItemMeta[], need: number): string[] | null {
  const victims: string[] = []
  let freed = 0
  for (const item of items.filter((i) => i.kind === 'sweep').sort((a, b) => a.usedAt - b.usedAt)) {
    if (freed >= need) break
    victims.push(item.id)
    freed += item.bytes
  }
  return freed >= need ? victims : null
}

export function itemId(kind: ItemKind, key: string): string {
  return `${kind}:${key}`
}

export function browserStore(): KeyValueStore {
  const store = createStore('ra3-energy-planner', 'data')
  return {
    keys: async () => (await keys(store)).map(String),
    getMany: (k) => getMany(k, store),
    setMany: (entries) => setMany(entries, store),
    delMany: (k) => delMany(k, store),
    usage: async () => (await navigator.storage?.estimate?.())?.usage ?? null,
  }
}

export class Storage {
  readonly items = signal<ItemMeta[]>([])
  readonly usage = signal<number | null>(null)
  private readonly store: KeyValueStore
  private readonly clock: () => number

  constructor(store: KeyValueStore, clock: () => number = Date.now) {
    this.store = store
    this.clock = clock
  }

  async load() {
    const metaKeys = (await this.store.keys()).filter((k) => k.startsWith('meta:'))
    this.items.value = ((await this.store.getMany(metaKeys)) as (ItemMeta | undefined)[]).filter((m) => m !== undefined)
    this.usage.value = await this.store.usage()
  }

  async read<T>(kind: ItemKind, key: string): Promise<T | undefined> {
    const [value] = await this.store.getMany([`data:${itemId(kind, key)}`])
    return value as T | undefined
  }

  async readAll<T>(kind: ItemKind): Promise<T[]> {
    const ids = this.items.value.filter((i) => i.kind === kind).map((i) => `data:${i.id}`)
    return ((await this.store.getMany(ids)) as (T | undefined)[]).filter((v) => v !== undefined)
  }

  async write(kind: ItemKind, key: string, value: unknown) {
    const id = itemId(kind, key)
    const bytes = sizeOf(value)
    const usage = await this.store.usage()
    if (usage !== null) {
      const previous = this.items.value.find((i) => i.id === id)?.bytes ?? 0
      const need = usage - previous + bytes - STORAGE_LIMIT_BYTES
      if (need > 0) {
        const victims = pickEvictions(this.items.value.filter((i) => i.id !== id), need)
        if (victims === null) throw new StorageFull(need)
        await this.remove(victims)
      }
    }
    const meta: ItemMeta = { id, kind, key, bytes, usedAt: this.clock() }
    await this.store.setMany([
      [`data:${id}`, value],
      [`meta:${id}`, meta],
    ])
    this.items.value = [...this.items.value.filter((i) => i.id !== id), meta]
    this.usage.value = await this.store.usage()
  }

  async remove(ids: string[]) {
    if (ids.length === 0) return
    await this.store.delMany(ids.flatMap((id) => [`data:${id}`, `meta:${id}`]))
    this.items.value = this.items.value.filter((i) => !ids.includes(i.id))
    this.usage.value = await this.store.usage()
  }
}
