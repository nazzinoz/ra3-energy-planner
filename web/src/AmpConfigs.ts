// Bản TS của src/experiments/kotlin/ra3/AmpConfigs.kt: liệt kê mọi cách đặt tương đối của các amp mà vùng amp liên thông với
// nhau, mỗi cách đúng một lần (thuật toán Redelmeier, gốc là amp nhỏ nhất theo thứ tự (y, x, loại)). Hai amp "chạm
// nhau" khi khoảng cách hai amp không quá r1 + r2 + 2. Lập luận ghi ở AmpConfigs.kt.
//
// Bản Kotlin chia việc liệt kê cho nhiều luồng theo đỉnh thứ hai; ở đây mỗi việc như vậy là một AmpConfigJob gửi được
// qua postMessage, để nhóm Web Worker chia việc cho nhau.

export interface AmpSpot {
  type: number
  x: number
  y: number
}

// Khoá chuẩn theo 8 phép xoay, lật và phép tịnh tiến.
export function canonicalKey(spots: AmpSpot[]): string {
  let best: string | null = null
  for (let s = 0; s < 8; s++) {
    const moved = spots.map((p) => {
      let x = p.x
      let y = p.y
      if (s & 1) x = -x
      if (s & 2) y = -y
      if (s & 4) [x, y] = [y, x]
      return [p.type, x, y]
    })
    const minX = Math.min(...moved.map((m) => m[1]))
    const minY = Math.min(...moved.map((m) => m[2]))
    const key = moved
      .map(([t, x, y]) => [t, x - minX, y - minY])
      .sort((a, b) => a[0] - b[0] || a[2] - b[2] || a[1] - b[1])
      .map((m) => m.join(','))
      .join(';')
    if (best === null || key < best) best = key
  }
  return best!
}

// Đỉnh mã hoá thành số nguyên: loại * SPAN^2 + (x + OFF) * SPAN + (y + OFF).
const SPAN = 256
const OFF = 128
const LIST_CAPACITY = 8192

const encode = (type: number, x: number, y: number) => (type * SPAN + x + OFF) * SPAN + y + OFF
const typeOf = (v: number) => Math.floor(v / (SPAN * SPAN))
const xOf = (v: number) => (Math.floor(v / SPAN) % SPAN) - OFF
const yOf = (v: number) => (v % SPAN) - OFF

// Một việc liệt kê độc lập: gốc loại rootType, đỉnh thứ hai là phần tử thứ second trong danh sách đỉnh kề gốc (các
// phần tử sau nó coi như đã loại); second = -1 khi chỉ có một amp.
export interface AmpConfigJob {
  rootType: number
  second: number
}

export class AmpConfigEnumerator {
  readonly total: number
  // offsets[a][b]: các độ lệch (dx, dy) để amp loại b chạm amp loại a.
  readonly offsets: Int32Array[][]

  // Đặt thành true (từ visitor) thì dừng liệt kê sớm.
  stopped = false
  readonly radii: number[]
  readonly counts: number[]

  constructor(radii: number[], counts: number[]) {
    this.radii = radii
    this.counts = counts
    this.total = counts.reduce((a, b) => a + b, 0)
    this.offsets = radii.map((ra) =>
      radii.map((rb) => {
        const d = ra + rb + 2
        const list: number[] = []
        for (let dx = -d; dx <= d; dx++) {
          for (let dy = -d; dy <= d; dy++) {
            const dist = Math.abs(dx) + Math.abs(dy)
            if (dist >= 1 && dist <= d) list.push(dx, dy)
          }
        }
        return Int32Array.from(list)
      }),
    )
  }

  // Các việc theo đúng thứ tự bản Kotlin nộp vào pool.
  jobs(): AmpConfigJob[] {
    const jobs: AmpConfigJob[] = []
    for (let rootType = 0; rootType < this.radii.length; rootType++) {
      if (this.counts[rootType] === 0) continue
      if (this.total === 1) {
        jobs.push({ rootType, second: -1 })
        continue
      }
      const { length0 } = this.firstLevel(rootType)
      for (let j = length0 - 1; j >= 0; j--) jobs.push({ rootType, second: j })
    }
    return jobs
  }

  // Gọi visit với mọi tập liên thông có đúng counts[t] amp loại t của mọi việc, lần lượt trên luồng đang gọi.
  forEach(visit: (spots: AmpSpot[]) => void) {
    for (const job of this.jobs()) {
      if (this.stopped) return
      this.runJob(job, visit)
    }
  }

  // Mảng truyền vào visit và các object trong đó dùng lại giữa các lần gọi; visit muốn giữ thì phải chép.
  runJob(job: AmpConfigJob, visit: (spots: AmpSpot[]) => void) {
    const { rootType, second: j } = job
    if (j < 0) {
      visit([{ type: rootType, x: 0, y: 0 }])
      return
    }
    const root = encode(rootType, 0, 0)
    const { untried0, length0 } = this.firstLevel(rootType)
    const state = new State(this, rootType)
    state.seen[root] = 1
    for (let i = 0; i < length0; i++) state.seen[untried0[i]] = 1
    state.chosen[0] = root
    state.used[rootType]++
    const second = untried0[j]
    if (state.used[typeOf(second)] < this.counts[typeOf(second)] && second % (SPAN * SPAN) !== root % (SPAN * SPAN)) {
      state.chosen[1] = second
      state.used[typeOf(second)]++
      const list = state.lists[1]
      list.set(untried0.subarray(0, j))
      const length = state.addNeighbors(second, list, j, null)
      state.recurse(2, length, visit)
    }
  }

  private firstLevel(rootType: number) {
    const root = encode(rootType, 0, 0)
    const seed = new State(this, rootType)
    seed.seen[root] = 1
    const untried0 = new Int32Array(LIST_CAPACITY)
    const length0 = seed.addNeighbors(root, untried0, 0, null)
    return { untried0, length0 }
  }
}

const allowed = (type: number, x: number, y: number, rootType: number) => y > 0 || (y === 0 && x > 0) || (y === 0 && x === 0 && type > rootType)

class State {
  readonly seen: Uint8Array
  readonly chosen: Int32Array
  readonly used: Int32Array
  readonly spots: AmpSpot[]
  readonly lists: Int32Array[]
  readonly added: Int32Array[]
  lastLogged = 0
  private readonly radii: number[]
  private readonly counts: number[]
  private readonly total: number
  private readonly offsets: Int32Array[][]
  private readonly owner: AmpConfigEnumerator
  private readonly rootType: number

  constructor(owner: AmpConfigEnumerator, rootType: number) {
    this.owner = owner
    this.rootType = rootType
    this.radii = owner.radii
    this.counts = owner.counts
    this.total = owner.total
    this.offsets = owner.offsets
    this.seen = new Uint8Array(this.radii.length * SPAN * SPAN)
    this.chosen = new Int32Array(this.total)
    this.used = new Int32Array(this.radii.length)
    this.spots = Array.from({ length: this.total }, () => ({ type: 0, x: 0, y: 0 }))
    this.lists = Array.from({ length: this.total + 1 }, () => new Int32Array(LIST_CAPACITY))
    this.added = Array.from({ length: this.total + 1 }, () => new Int32Array(LIST_CAPACITY))
  }

  // Thêm các đỉnh kề v chưa thấy vào into từ vị trí length; ghi lại các đỉnh đã thêm vào log nếu có. Trả về độ dài mới.
  addNeighbors(v: number, into: Int32Array, length: number, log: Int32Array | null): number {
    const t = typeOf(v)
    const x = xOf(v)
    const y = yOf(v)
    let n = length
    let logged = 0
    for (let b = 0; b < this.radii.length; b++) {
      if (this.counts[b] === 0) continue
      const o = this.offsets[t][b]
      for (let i = 0; i < o.length; i += 2) {
        const nx = x + o[i]
        const ny = y + o[i + 1]
        if (!allowed(b, nx, ny, this.rootType)) continue
        const w = encode(b, nx, ny)
        if (!this.seen[w]) {
          this.seen[w] = 1
          into[n++] = w
          if (log !== null) log[logged++] = w
        }
      }
    }
    this.lastLogged = logged
    return n
  }

  recurse(size: number, length: number, visit: (spots: AmpSpot[]) => void) {
    if (this.owner.stopped) return
    if (size === this.total) {
      for (let i = 0; i < this.total; i++) {
        const s = this.spots[i]
        s.type = typeOf(this.chosen[i])
        s.x = xOf(this.chosen[i])
        s.y = yOf(this.chosen[i])
      }
      visit(this.spots)
      return
    }
    const untried = this.lists[size - 1]
    let end = length
    while (end > 0) {
      const v = untried[--end]
      const t = typeOf(v)
      if (this.used[t] >= this.counts[t]) continue
      const cell = v % (SPAN * SPAN)
      let clash = false
      for (let i = 0; i < size; i++) {
        if (this.chosen[i] % (SPAN * SPAN) === cell) {
          clash = true
          break
        }
      }
      if (clash) continue
      this.chosen[size] = v
      this.used[t]++
      const next = this.lists[size]
      next.set(untried.subarray(0, end))
      const log = this.added[size]
      const nextLength = this.addNeighbors(v, next, end, log)
      const logged = this.lastLogged
      this.recurse(size + 1, nextLength, visit)
      for (let i = 0; i < logged; i++) this.seen[log[i]] = 0
      this.used[t]--
    }
  }
}
