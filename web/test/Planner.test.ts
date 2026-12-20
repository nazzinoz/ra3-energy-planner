// Planner.ts và Storage.ts: quy tắc ghi kết quả, giới hạn dung lượng, nhập kết quả, và các
// lượt chạy thật trên nhóm worker. IndexedDB thay bằng một kho trong bộ nhớ cùng interface.
import { afterAll, describe, expect, it } from 'vitest'
import { localExec, poolExec, type Exec } from '../src/Jobs.ts'
import { boardFor, evaluateLayout, fits, resultKey, type Layout } from '../src/Model.ts'
import { mergeResult, newRunState, Planner, sampleLayout, sampleLayouts, sharedVerdict, trusted, type SavedResult } from '../src/Planner.ts'
import { pickEvictions, sizeOf, Storage, STORAGE_LIMIT_BYTES, StorageFull, type KeyValueStore } from '../src/Storage.ts'
import { translate } from '../src/Transform.ts'
import { defaultInput, partlyCovered, withExtraCenter } from './helpers.ts'
import { createPool, WORKERS } from './pool.ts'

// Kho trong bộ nhớ; usage là offset cộng dung lượng ước tính của mọi giá trị, null nếu offset là null.
function memoryStore(offset: number | null = null): KeyValueStore {
  const data = new Map<string, unknown>()
  return {
    keys: async () => [...data.keys()],
    getMany: async (keys) => keys.map((k) => structuredClone(data.get(k))),
    setMany: async (entries) => {
      for (const [k, v] of entries) data.set(k, structuredClone(v))
    },
    delMany: async (keys) => {
      for (const k of keys) data.delete(k)
    },
    usage: async () =>
      offset === null ? null : offset + [...data.entries()].filter(([k]) => k.startsWith('data:')).reduce((sum, [, v]) => sum + sizeOf(v), 0),
  }
}

function counter() {
  let t = 0
  return () => ++t
}

const level6 = defaultInput(6)
const level6Layout = sampleLayout(resultKey(level6))!

// Bố cục level6Layout có công trình thứ hai dời lên ô của công trình đầu: cùng bộ công trình, vẫn nằm gọn trên bản đồ.
const overlapping: Layout = {
  ...level6Layout,
  pieces: level6Layout.pieces.map((p, i) => (i === 1 ? { ...p, x: level6Layout.pieces[0].x, y: level6Layout.pieces[0].y } : p)),
}

function runWith(layout: Layout, proven = false) {
  const evaluation = evaluateLayout(layout)
  return { ...newRunState(level6, null), proven, provenBy: proven ? 'zone-capacity' : null, best: { energy: evaluation.energy, layout, source: 'test', evaluation } }
}

describe('mergeResult', () => {
  const saved = mergeResult(null, runWith(level6Layout, true))!

  it('ghi kết quả đầu tiên kèm số center và cận dưới', () => {
    expect(saved.energy).toBeCloseTo(1672, 6)
    expect(saved.centers).toBe(14)
    expect(saved.centersLowerBound).toBe(14)
    expect(saved.centersProven).toBe(true)
    expect(saved.provenBy).toBe('zone-capacity')
  })

  it('không ghi đè kết quả có năng lượng cao hơn', () => {
    expect(mergeResult({ ...saved, energy: 2000 }, runWith(level6Layout))).toBeNull()
  })

  it('cùng năng lượng thì giữ bố cục ít center hơn và giữ cờ proven', () => {
    const merged = mergeResult(saved, runWith(withExtraCenter(level6Layout)))!
    expect(merged.centers).toBe(14)
    expect(merged.layout).toEqual(level6Layout)
    expect(merged.proven).toBe(true)
    expect(merged.provenBy).toBe('zone-capacity')
  })

  it('giữ cận trên thấp hơn của kết quả đã lưu, trừ khi bố cục mới vượt cận đó', () => {
    const kept = mergeResult({ ...saved, upperBound: 1672, upperBoundSource: 'zone-capacity' }, runWith(level6Layout))!
    expect(kept.upperBound).toBeCloseTo(1672, 6)
    expect(kept.upperBoundSource).toBe('zone-capacity')
    expect(kept.gap).toBeCloseTo(0, 6)
    const wrong = mergeResult({ ...saved, energy: 1600, upperBound: 1600, upperBoundSource: 'zone-capacity' }, runWith(level6Layout))!
    expect(wrong.upperBound).toBeCloseTo(saved.ceiling, 6)
    expect(wrong.upperBoundSource).toBe('ceiling')
  })

  it('bố cục mới vượt kết quả đã ghi proven thì không giữ cờ proven của kết quả đó', () => {
    const wrong: SavedResult = { ...saved, energy: 1600, upperBound: 1600, upperBoundSource: 'zone-split', provenBy: 'zone-split' }
    const best = runWith(level6Layout).best
    const merged = mergeResult(wrong, { ...newRunState(level6, wrong), best })!
    expect(merged).toMatchObject({ proven: false, provenBy: null, upperBoundSource: 'ceiling' })
    expect(merged.upperBound).toBeCloseTo(saved.ceiling, 6)
  })

  it('lượt chưa proven mà chạm cận trên đã lưu thì ghi proven, provenBy là nguồn của cận', () => {
    const unproven = { ...saved, proven: false, provenBy: null, upperBound: 1672, upperBoundSource: 'zone-capacity' }
    const merged = mergeResult(unproven, runWith(level6Layout))!
    expect(merged.proven).toBe(true)
    expect(merged.provenBy).toBe('zone-capacity')
  })

  it('lượt chưa báo done mà bố cục chạm cận của chính lượt thì vẫn ghi proven', () => {
    const merged = mergeResult(null, { ...runWith(level6Layout), upperBound: 1672, upperBoundSource: 'zone-split' })!
    expect(merged.proven).toBe(true)
    expect(merged.provenBy).toBe('zone-split')
  })
})

describe('newRunState và trusted', () => {
  const saved = mergeResult(null, runWith(level6Layout))!

  it('lượt mới lấy cận của kết quả đã lưu chưa proven, trừ khi cận đó thấp hơn năng lượng đã lưu', () => {
    const run = newRunState(level6, { ...saved, upperBound: 1672, upperBoundSource: 'zone-split' })
    expect(run.proven).toBe(false)
    expect(run.upperBound).toBeCloseTo(1672, 6)
    expect(run.upperBoundSource).toBe('zone-split')
    const wrong = newRunState(level6, { ...saved, upperBound: 1600, upperBoundSource: 'zone-split' })
    expect(wrong.upperBound).toBeCloseTo(saved.ceiling, 6)
    expect(wrong.upperBoundSource).toBe('ceiling')
  })

  it('kết quả đã lưu có bố cục không đọc được thì coi như chưa có', () => {
    expect(trusted({ ...saved, layout: { pieces: 'x' } as unknown as Layout })).toBeNull()
    expect(trusted(saved)).toBe(saved)
  })
})

describe('Storage', () => {
  it('pickEvictions chỉ chọn lượt chạy dở, ghi lâu nhất trước', () => {
    const items = [
      { id: 'sweep:b', kind: 'sweep' as const, key: 'b', bytes: 10, usedAt: 2 },
      { id: 'result:r', kind: 'result' as const, key: 'r', bytes: 100, usedAt: 0 },
      { id: 'sweep:a', kind: 'sweep' as const, key: 'a', bytes: 10, usedAt: 1 },
    ]
    expect(pickEvictions(items, 5)).toEqual(['sweep:a'])
    expect(pickEvictions(items, 15)).toEqual(['sweep:a', 'sweep:b'])
    expect(pickEvictions(items, 25)).toBeNull()
  })

  it('vượt giới hạn thì xoá lượt chạy dở cũ nhất, không đủ thì ném StorageFull mà không xoá gì', async () => {
    const storage = new Storage(memoryStore(STORAGE_LIMIT_BYTES - 3000), counter())
    await storage.load()
    await storage.write('sweep', 'a', new Uint8Array(1000))
    await storage.write('sweep', 'b', new Uint8Array(1000))
    await storage.write('result', 'r', new Uint8Array(1500))
    expect(storage.items.value.map((i) => i.id).sort()).toEqual(['result:r', 'sweep:b'])
    const error = await storage.write('result', 'q', new Uint8Array(3000)).catch((e: unknown) => e)
    expect(error).toBeInstanceOf(StorageFull)
    expect((error as StorageFull).need).toBe(2500)
    expect(storage.items.value.map((i) => i.id).sort()).toEqual(['result:r', 'sweep:b'])
  })

  it('ghi đè một mục không tính dung lượng cũ của nó', async () => {
    const storage = new Storage(memoryStore(STORAGE_LIMIT_BYTES - 1500), counter())
    await storage.write('result', 'r', new Uint8Array(1000))
    await storage.write('result', 'r', new Uint8Array(1400))
    expect(storage.items.value).toHaveLength(1)
    expect(storage.items.value[0].bytes).toBe(1400)
  })
})

describe('Planner.importResults', () => {
  const exported = mergeResult(null, runWith(level6Layout, true))!

  it('tính lại năng lượng, chỉ giữ proven khi năng lượng trong file khớp', async () => {
    const planner = new Planner(new Storage(memoryStore()), localExec, 1)
    await planner.load()
    const tampered: SavedResult = { ...exported, energy: 9999, centers: 1 }
    expect(await planner.importResults(JSON.stringify(tampered))).toEqual({ imported: 1, skipped: 0 })
    const [r] = planner.results.value
    expect(r.energy).toBeCloseTo(1672, 6)
    expect(r.centers).toBe(14)
    expect(r.proven).toBe(false)
    expect(await planner.importResults(JSON.stringify([exported]))).toEqual({ imported: 1, skipped: 0 })
    expect(planner.results.value[0].proven).toBe(true)
  })

  it('bỏ qua bố cục sai bộ công trình hoặc nằm ngoài bản đồ', async () => {
    const planner = new Planner(new Storage(memoryStore()), localExec, 1)
    await planner.load()
    const missing = { ...exported, layout: { ...level6Layout, pieces: level6Layout.pieces.slice(1) } }
    const outside = { ...exported, layout: { ...level6Layout, pieces: level6Layout.pieces.map((p) => ({ ...p, x: p.x + 40 })) } }
    const stacked = { ...exported, layout: overlapping }
    expect(await planner.importResults(JSON.stringify([missing, outside, stacked]))).toEqual({ imported: 0, skipped: 3 })
    expect(planner.results.value).toHaveLength(0)
  })

  it('cùng năng lượng thì giữ cận trên thấp hơn của kết quả đã lưu', async () => {
    const planner = new Planner(new Storage(memoryStore()), localExec, 1)
    await planner.load()
    await planner.importResults(JSON.stringify({ ...exported, upperBound: 1672, upperBoundSource: 'zone-capacity' }))
    await planner.importResults(JSON.stringify({ ...exported, proven: false }))
    expect(planner.results.value[0].upperBound).toBeCloseTo(1672, 6)
    expect(planner.results.value[0].upperBoundSource).toBe('zone-capacity')
  })

  it('file ghi proven mà thiếu provenBy, hay có cận trên nằm ngoài khoảng năng lượng tới mức trần, thì không giữ proven và cận đó', async () => {
    const planner = new Planner(new Storage(memoryStore()), localExec, 1)
    await planner.load()
    await planner.importResults(JSON.stringify({ ...exported, provenBy: undefined }))
    expect(planner.results.value[0].proven).toBe(false)
    for (const upperBound of [1600, exported.ceiling + 1]) {
      const other = new Planner(new Storage(memoryStore()), localExec, 1)
      await other.load()
      await other.importResults(JSON.stringify({ ...exported, upperBound, upperBoundSource: 'zone-split' }))
      const [r] = other.results.value
      expect(r.proven).toBe(false)
      expect(r.upperBound).toBeCloseTo(exported.ceiling, 6)
      expect(r.upperBoundSource).toBe('ceiling')
    }
  })

  it('file không phải JSON thì ném import-not-json', async () => {
    const planner = new Planner(new Storage(memoryStore()), localExec, 1)
    await planner.load()
    await expect(planner.importResults('{ hỏng')).rejects.toMatchObject({ code: 'import-not-json' })
  })

  it('importFiles: nhiều file thì bỏ qua file hỏng và nhập tiếp, một file hỏng thì ném import-not-json', async () => {
    const file = (content: string) => ({ text: async () => content })
    const unreadable = { text: () => Promise.reject(new Error('không đọc được')) }
    const good = file(JSON.stringify(exported))
    const empty = async () => {
      const planner = new Planner(new Storage(memoryStore()), localExec, 1)
      await planner.load()
      return planner
    }
    const planner = await empty()
    expect(await planner.importFiles([file('{ hỏng'), unreadable, good])).toEqual({ imported: 1, skipped: 0, badFiles: 2 })
    expect(planner.results.value).toHaveLength(1)
    const single = await empty()
    await expect(single.importFiles([file('{ hỏng')])).rejects.toMatchObject({ code: 'import-not-json' })
    expect(await single.importFiles([good])).toEqual({ imported: 1, skipped: 0, badFiles: 0 })
  })

  it('bố cục có mã công trình lạ thì chỉ bỏ qua kết quả đó, vẫn nhập các kết quả và các file sau', async () => {
    const unknown = { ...exported, layout: { ...level6Layout, pieces: level6Layout.pieces.map((p, i) => (i === 0 ? { ...p, id: 'foo' } : p)) } }
    const planner = new Planner(new Storage(memoryStore()), localExec, 1)
    await planner.load()
    expect(await planner.importResults(JSON.stringify([unknown, exported]))).toEqual({ imported: 1, skipped: 1 })
    const file = (content: unknown) => ({ text: async () => JSON.stringify(content) })
    expect(await planner.importFiles([file(unknown), file(exported)])).toEqual({ imported: 1, skipped: 1, badFiles: 0 })
  })

  it('cận trên trong file thấp hơn năng lượng tính lại do làm tròn thì vẫn giữ proven, gap bằng 0', async () => {
    const planner = new Planner(new Storage(memoryStore()), localExec, 1)
    await planner.load()
    await planner.importResults(JSON.stringify({ ...exported, upperBound: 1672 - 5e-7, upperBoundSource: 'zone-capacity' }))
    expect(planner.results.value[0]).toMatchObject({ proven: true, provenBy: 'zone-capacity', upperBound: 1672, upperBoundSource: 'zone-capacity', gap: 0 })
  })

  it('importFiles: lỗi khi ghi kết quả thì vẫn ném ra, không tính là file hỏng', async () => {
    const planner = new Planner(new Storage(memoryStore(STORAGE_LIMIT_BYTES)), localExec, 1)
    await planner.load()
    const good = { text: async () => JSON.stringify(exported) }
    await expect(planner.importFiles([good, good])).rejects.toBeInstanceOf(StorageFull)
  })

  it('nhập được kết quả cấp 6 đã qua RA-15, dù file không ghi màn RA', async () => {
    const input = defaultInput(6, 15)
    const layout = sampleLayout(resultKey(input))!
    const evaluation = evaluateLayout(layout)
    const result = mergeResult(null, { ...newRunState(input, null), best: { energy: evaluation.energy, layout, source: 'test', evaluation } })!
    const planner = new Planner(new Storage(memoryStore()), localExec, 1)
    await planner.load()
    expect(await planner.importResults(JSON.stringify(result))).toEqual({ imported: 1, skipped: 0 })
    expect(planner.results.value[0].key).toBe(resultKey(input))
  })

  it('Planner.start từ chối bố cục mồi có hai thứ chung một ô', async () => {
    const planner = new Planner(new Storage(memoryStore()), localExec, 1)
    await planner.load()
    await expect(planner.start(level6, 60_000, overlapping)).rejects.toThrow('layout-overlap')
    expect(planner.run.value).toBeNull()
  })
})

describe('sampleLayouts', () => {
  it('cấu hình mặc định của mọi cấp căn cứ đều có bố cục mẫu để trang hiện lúc mới mở', () => {
    for (let level = 2; level <= 12; level++) {
      const samples = sampleLayouts(resultKey(defaultInput(level)))
      expect(samples.length, `cấp ${level}`).toBeGreaterThan(0)
      expect(fits(samples[0], boardFor(level)), `cấp ${level}`).toBe(true)
    }
  })
})

describe('Planner.saveLayout', () => {
  const exported = mergeResult(null, runWith(level6Layout, true))!
  const board = boardFor(6)
  // Một phép dời của level6Layout vẫn nằm gọn trên bản đồ cấp 6, và một phép dời đè lên ô không đặt được.
  const shifts = [-3, -2, -1, 1, 2, 3].flatMap((dx) => [-3, -2, -1, 0, 1, 2, 3].map((dy) => translate(level6Layout, dx, dy))).filter((l) => l !== null)
  const moved = shifts.find((l) => fits(l, board))!
  const off = shifts.find((l) => !fits(l, board))!

  it('ghi bố cục đã dời, giữ năng lượng, số center và cờ proven; lượt sau cùng số center không thay mất', async () => {
    expect(moved).toBeDefined()
    const planner = new Planner(new Storage(memoryStore()), localExec, 1)
    await planner.load()
    await planner.importResults(JSON.stringify(exported))
    const saved = await planner.saveLayout(exported.key, moved)
    expect(saved.layout).toEqual(moved)
    expect(planner.results.value[0].layout).toEqual(moved)
    expect(saved.energy).toBeCloseTo(1672, 6)
    expect(saved.centers).toBe(14)
    expect(saved.proven).toBe(true)
    expect(mergeResult(saved, runWith(level6Layout, true))!.layout).toEqual(moved)
  })

  it('nhận bố cục mẫu khác trong layouts/ của cùng cấu hình', async () => {
    const samples = sampleLayouts(exported.key)
    expect(samples.length).toBeGreaterThan(1)
    expect(samples[0]).toEqual(level6Layout)
    const planner = new Planner(new Storage(memoryStore()), localExec, 1)
    await planner.load()
    await planner.importResults(JSON.stringify(exported))
    const saved = await planner.saveLayout(exported.key, samples[samples.length - 1])
    expect(saved.layout).toEqual(samples[samples.length - 1])
    expect(saved.centers).toBe(14)
    expect(saved.proven).toBe(true)
  })

  it('từ chối bố cục đè lên ô không đặt được hoặc khác số center, không ghi gì', async () => {
    const planner = new Planner(new Storage(memoryStore()), localExec, 1)
    await planner.load()
    await planner.importResults(JSON.stringify(exported))
    await expect(planner.saveLayout(exported.key, off)).rejects.toThrow('layout-outside-board')
    await expect(planner.saveLayout(exported.key, withExtraCenter(level6Layout))).rejects.toThrow('layout-changed')
    expect(planner.results.value[0].layout).toEqual(level6Layout)
  })
})

describe('Planner.saveShared', () => {
  const exported = mergeResult(null, runWith(level6Layout, true))!
  const moved = [-3, -2, -1, 1, 2, 3]
    .flatMap((dx) => [-3, -2, -1, 0, 1, 2, 3].map((dy) => translate(level6Layout, dx, dy)))
    .find((l) => l !== null && fits(l, boardFor(6)))!

  async function plannerWith(result: SavedResult | null) {
    const planner = new Planner(new Storage(memoryStore()), localExec, 1)
    await planner.load()
    if (result !== null) await planner.importResults(JSON.stringify(result))
    return planner
  }

  it('chưa có kết quả thì ghi thành kết quả mới, tính lại năng lượng và không mang cờ proven', async () => {
    const planner = await plannerWith(null)
    const saved = await planner.saveShared(level6, level6Layout)
    expect(saved.energy).toBeCloseTo(1672, 6)
    expect(saved.centers).toBe(14)
    expect(saved.proven).toBe(false)
    expect(planner.results.value).toHaveLength(1)
  })

  it('cùng năng lượng mà ít center hơn thì thay kết quả, giữ cờ proven và cận trên của kết quả đã lưu', async () => {
    const planner = await plannerWith({ ...exported, layout: withExtraCenter(level6Layout), upperBound: 1672, upperBoundSource: 'zone-capacity' })
    expect(planner.results.value[0].centers).toBe(15)
    const saved = await planner.saveShared(level6, level6Layout)
    expect(saved.layout).toEqual(level6Layout)
    expect(saved.centers).toBe(14)
    expect(saved.proven).toBe(true)
    expect(saved.upperBound).toBeCloseTo(1672, 6)
    expect(saved.upperBoundSource).toBe('zone-capacity')
    expect(saved.gap).toBeCloseTo(0, 6)
  })

  it('từ chối bố cục có hai thứ chung một ô', async () => {
    const planner = await plannerWith(null)
    await expect(planner.saveShared(level6, overlapping)).rejects.toThrow('layout-overlap')
    expect(planner.results.value).toHaveLength(0)
  })

  it('cùng năng lượng và cùng số center thì thay bố cục, giữ các trường khác', async () => {
    const planner = await plannerWith(exported)
    const saved = await planner.saveShared(level6, moved)
    expect(saved.layout).toEqual(moved)
    expect(saved.centers).toBe(14)
    expect(saved.proven).toBe(true)
  })

  // Ghi thẳng vào kho, không qua importResults, để giữ nguyên các trường như đã ghi.
  async function plannerStoring(result: SavedResult) {
    const storage = new Storage(memoryStore())
    await storage.write('result', result.key, result)
    const planner = new Planner(storage, localExec, 1)
    await planner.load()
    return planner
  }

  it('bố cục chạm cận trên đã lưu thì ghi proven, provenBy là nguồn của cận', async () => {
    const planner = await plannerStoring({
      ...exported,
      layout: withExtraCenter(level6Layout),
      centers: 15,
      proven: false,
      provenBy: null,
      upperBound: 1672,
      upperBoundSource: 'zone-capacity',
    })
    const saved = await planner.saveShared(level6, level6Layout)
    expect(saved.centers).toBe(14)
    expect(saved.proven).toBe(true)
    expect(saved.provenBy).toBe('zone-capacity')
  })

  it('kết quả đã lưu có hai thứ chung một ô thì coi như chưa có; saveLayout từ chối bố cục như vậy', async () => {
    const planner = await plannerStoring({ ...exported, layout: overlapping, energy: 9999 })
    await expect(planner.saveLayout(exported.key, overlapping)).rejects.toThrow('layout-overlap')
    const saved = await planner.saveShared(level6, level6Layout)
    expect(saved.energy).toBeCloseTo(1672, 6)
    expect(saved.layout).toEqual(level6Layout)
  })

  it('kết quả đã lưu tốt hơn thì từ chối, không ghi gì', async () => {
    const planner = await plannerWith(exported)
    await expect(planner.saveShared(level6, withExtraCenter(level6Layout))).rejects.toThrow('share-saved-better')
    expect(planner.results.value[0].layout).toEqual(level6Layout)
  })

  it('sharedVerdict so năng lượng trước rồi tới số center', () => {
    expect(sharedVerdict(null, 1, 1)).toBe('new')
    expect(sharedVerdict(exported, 1673, 20)).toBe('better')
    expect(sharedVerdict(exported, 1671, 1)).toBe('worse')
    expect(sharedVerdict(exported, 1672, 13)).toBe('better')
    expect(sharedVerdict(exported, 1672, 14)).toBe('same')
    expect(sharedVerdict(exported, 1672, 15)).toBe('worse')
  })
})

describe('Planner chạy trên nhóm worker', () => {
  const pool = createPool()
  afterAll(() => pool.terminate())

  const waitFor = async (check: () => boolean, timeoutMs: number) => {
    const deadline = Date.now() + timeoutMs
    while (!check()) {
      if (Date.now() > deadline) throw new Error('Hết giờ chờ')
      await new Promise((resolve) => setTimeout(resolve, 50))
    }
  }

  it('cấp 10 mặc định không có kết quả đã lưu thì lấy bố cục trong layouts/ và ghi 24 center ở 6690', async () => {
    const planner = new Planner(new Storage(memoryStore()), poolExec(pool), WORKERS)
    await planner.load()
    await planner.start(defaultInput(10), 60_000)
    await waitFor(() => planner.run.value?.status === 'done', 120_000)
    await planner.flush()
    const [r] = planner.results.value
    expect(r.energy).toBeCloseTo(6690, 6)
    expect(r.centers).toBe(24)
    expect(r.centersProven).toBe(true)
    expect(r.proven).toBe(true)
  }, 180_000)

  // Bỏ cận zone-capacity, packZones và cận chia kho theo vùng, cho anneal chạy 0 vòng, và cho bộ duyệt báo duyệt hết mà
  // không ra bố cục nào: năng lượng tốt nhất còn dưới mức trần 54, nên lượt xong nhờ duyệt hết.
  it('duyệt hết thì cận trên bằng năng lượng tốt nhất, nguồn cận là exhaustive', async () => {
    const exec = poolExec(pool)
    const exhausted: Exec = (name, args, onEvent) => {
      if (name === 'zoneCapacityBound' || name === 'packZones') return { promise: Promise.resolve(null as never), cancel: () => {} }
      if (name === 'zoneSplitBound') return { promise: Promise.resolve({ result: null, timedOut: false } as never), cancel: () => {} }
      if (name === 'annealRun') return exec(name, [args[0], args[1], args[2], 0] as typeof args, onEvent)
      if (name === 'search') {
        const progress = { nodes: 0, doneLog: 0, totalLog: 0, best: 0, ceiling: 54, completed: true }
        return { promise: Promise.resolve({ progress, reached: false } as never), cancel: () => {} }
      }
      return exec(name, args, onEvent)
    }
    const planner = new Planner(new Storage(memoryStore()), exhausted, WORKERS)
    await planner.load()
    await planner.start({ baseLevel: 6, stage: 10, buildings: [{ id: 'wood', count: 3, level: 1 }, { id: 'amp', count: 1, level: 1 }] }, 60_000)
    await waitFor(() => planner.run.value?.status === 'done', 120_000)
    await planner.flush()
    const [r] = planner.results.value
    expect(r.energy).toBeLessThan(54)
    expect(r).toMatchObject({ proven: true, provenBy: 'exhaustive', upperBoundSource: 'exhaustive', gap: 0 })
    expect(r.upperBound).toBeCloseTo(r.energy, 6)
    expect(planner.run.value?.upperBoundSource).toBe('exhaustive')
  }, 180_000)

  // Bộ duyệt báo duyệt hết với bố cục partlyCovered, rồi việc liệt kê cách đặt amp treo tới khi bị huỷ, nên lượt không
  // bao giờ báo done.
  it('duyệt hết thì ghi là đã chứng minh, kèm số node, ngay khi bước thử cách đặt amp còn đang chạy', async () => {
    const energy = evaluateLayout(partlyCovered).energy
    const stubbed: Exec = (name, args) => {
      const resolved = (value: unknown) => ({ promise: Promise.resolve(value as never), cancel: () => {} })
      switch (name) {
        case 'annealRun':
          return resolved({ layout: partlyCovered, score: 0 })
        case 'minimizeCenters':
          return resolved(args[0])
        case 'zoneSplitBound':
          return resolved({ result: null, timedOut: false })
        case 'search':
          return resolved({ progress: { nodes: 123, doneLog: 2, totalLog: 2, best: energy, ceiling: 54, completed: true }, reached: false })
        case 'enumerateAmpJob': {
          let fail = (_: Error) => {}
          const promise = new Promise<never>((_, reject) => (fail = reject))
          return { promise, cancel: () => fail(new Error('cancelled')) }
        }
        default:
          return resolved(null)
      }
    }
    const planner = new Planner(new Storage(memoryStore()), stubbed, 1)
    await planner.load()
    await planner.start({ baseLevel: 6, stage: 10, buildings: [{ id: 'wood', count: 3, level: 1 }, { id: 'amp', count: 1, level: 1 }] }, 60_000)
    await waitFor(() => planner.run.value?.phase === 'centers', 10_000)
    await planner.flush()
    expect(planner.run.value?.status).toBe('running')
    const proof = { proven: true, provenBy: 'exhaustive', upperBoundSource: 'exhaustive', gap: 0, search: { nodes: 123, doneLog10: 2, totalLog10: 2 } }
    expect(planner.results.value[0]).toMatchObject(proof)
    await planner.stop()
    expect(planner.results.value[0]).toMatchObject(proof)
  })

  // Kết quả đã lưu ghi proven ở 45 với cận 45, thấp hơn đáp án. Bố cục mồi partlyCovered ra 48, còn dưới mức trần 54, rồi
  // bộ duyệt treo tới khi bị huỷ, nên lượt không chứng minh được gì.
  it('lượt vượt cận sai của kết quả đã lưu thì kết quả ghi ra không còn proven', async () => {
    const small = { baseLevel: 6, stage: 10, buildings: [{ id: 'wood', count: 3, level: 1 }, { id: 'amp', count: 1, level: 1 }] }
    const uncovered: Layout = { ...partlyCovered, pieces: partlyCovered.pieces.map((p) => (p.id === 'amp' ? { ...p, y: 5 } : p)) }
    const evaluation = evaluateLayout(uncovered)
    expect(evaluation.energy).toBeCloseTo(45, 6)
    const saved = mergeResult(null, {
      ...newRunState(small, null),
      proven: true,
      provenBy: 'exhaustive',
      upperBound: 45,
      upperBoundSource: 'exhaustive',
      best: { energy: evaluation.energy, layout: uncovered, source: 'test', evaluation },
    })!
    expect(saved.proven).toBe(true)
    const storage = new Storage(memoryStore())
    await storage.write('result', saved.key, saved)

    const stubbed: Exec = (name, args) => {
      const resolved = (value: unknown) => ({ promise: Promise.resolve(value as never), cancel: () => {} })
      switch (name) {
        case 'annealRun':
          return resolved({ layout: partlyCovered, score: 0 })
        case 'minimizeCenters':
          return resolved(args[0])
        case 'zoneSplitBound':
          return resolved({ result: null, timedOut: false })
        case 'search': {
          let fail = (_: Error) => {}
          const promise = new Promise<never>((_, reject) => (fail = reject))
          return { promise, cancel: () => fail(new Error('cancelled')) }
        }
        default:
          return resolved(null)
      }
    }
    const planner = new Planner(storage, stubbed, 1)
    await planner.load()
    await planner.start(small, 60_000, partlyCovered)
    await waitFor(() => planner.run.value?.phase === 'bound', 10_000)
    await planner.stop()
    const [r] = planner.results.value
    expect(r.energy).toBeCloseTo(48, 6)
    expect(r).toMatchObject({ proven: false, provenBy: null, upperBound: 54, upperBoundSource: 'ceiling' })
  })

  it('tạm dừng thì ghi bố cục tốt nhất, dừng xong ngay cả khi đang tạm dừng, lượt khác cấu hình sai thì không chạy', async () => {
    const planner = new Planner(new Storage(memoryStore()), poolExec(pool), WORKERS)
    await planner.load()
    // Tạm dừng ngay khi có bố cục tốt nhất đầu tiên, trước khi lượt kịp chạm cận và xong.
    const unsubscribe = planner.run.subscribe((run) => {
      if (run?.best != null && run.status === 'running') planner.pause()
    })
    await planner.start(level6, 60_000)
    await waitFor(() => planner.run.value?.status === 'paused', 120_000)
    unsubscribe()
    await planner.flush()
    expect(planner.run.value?.status).toBe('paused')
    expect(planner.results.value).toHaveLength(1)
    await expect(planner.start({ ...level6, stage: 0 }, 60_000)).rejects.toMatchObject({
      code: 'input-invalid',
      params: { errors: [{ code: 'stage-required', baseLevel: 6, requiredStage: 10 }] },
    })
    expect(planner.run.value?.status).toBe('paused')
    await planner.stop()
    expect(planner.run.value?.status).toBe('stopped')
  }, 180_000)
})
