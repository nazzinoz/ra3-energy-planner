// Các ca về số center trong docs/testing.md, cho bản TS; giống CentersTest.kt.
import { afterAll, describe, expect, it } from 'vitest'
import { minimizeCenters } from '../src/Centers.ts'
import { denseCenters, reduceCenters, reduceCentersAtAmps } from '../src/CenterReduce.ts'
import { sweepCenters, type SweepState } from '../src/CenterSweep.ts'
import { Expired, localRunner, type Runner } from '../src/Jobs.ts'
import { RECTANGLE, boardFor, evaluateLayout, fits, toPieces, type Layout } from '../src/Model.ts'
import { packZones } from '../src/ZonePack.ts'
import { defaultInput } from './helpers.ts'
import { controlFor, createPool } from './pool.ts'

const distinctCells = (layout: Layout) => {
  const cells = [...layout.pieces, ...layout.centers].map((p) => `${p.x},${p.y}`)
  return new Set(cells).size === cells.length
}

describe('minimizeCenters', () => {
  // Bố cục dựng theo vùng amp: giữ nguyên năng lượng, không thêm center, center không đè lên công trình.
  it.each([6, 8, 10])('bố cục packZones cấp %i giữ năng lượng', (level) => {
    const board = boardFor(level)
    const layout = packZones(toPieces(defaultInput(level)), board)!
    const minimized = minimizeCenters(layout, board)
    const evaluation = evaluateLayout(minimized)
    expect(fits(minimized, board)).toBe(true)
    expect(evaluation.inactive).toBe(0)
    expect(evaluation.energy).toBeCloseTo(evaluateLayout(layout).energy, 9)
    expect(minimized.centers.length).toBeLessThanOrEqual(layout.centers.length)
    expect(distinctCells(minimized)).toBe(true)
  })
})

describe('sweepCenters', () => {
  // Liệt kê xong một mức thì báo ngay số cách đặt amp, trước khi sàng bất kỳ cách nào. Lượt sàng trả về null để test chỉ chạy
  // phần liệt kê; cận dưới 0 để có mức nào cũng xét.
  it('báo tiến độ ngay sau khi liệt kê', async () => {
    const pieces = toPieces({ baseLevel: 6, stage: 10, buildings: [{ id: 'wood', count: 3, level: 1 }, { id: 'amp', count: 1, level: 1 }] })
    const layout = packZones(pieces, RECTANGLE)!
    const log: string[] = []
    const runner: Runner = {
      parallelism: 1,
      now: () => Date.now(),
      run: (name, args, onEvent) => {
        if (name !== 'reduceAtAmpsOnce') return localRunner.run(name, args, onEvent)
        log.push('screen')
        return Promise.resolve(null as never)
      },
    }
    await sweepCenters(runner, pieces, RECTANGLE, layout, 0, 60_000, {
      onProgress: (p) => log.push(`${p.limit}:${p.candidates}:${p.tried}`),
    })
    const starts = log.flatMap((entry, i) => (entry.endsWith(':-1:0') ? [i] : []))
    expect(starts.length).toBeGreaterThan(0)
    for (const i of starts) expect(log[i + 1]).toMatch(new RegExp(`^${log[i].split(':')[0]}:\\d+:0$`))
  })

  // Tới hạn thì việc đang chạy bị huỷ, kể cả khi việc đó không bao giờ tự xong: lúc liệt kê, lúc sàng hay lúc chạy đầy đủ.
  // Việc liệt kê bị huỷ thì lần chạy tiếp làm lại; cách đặt amp đang sàng hay đang chạy đầy đủ thì không tính là đã thử.
  it.each(['enumerate', 'screen', 'full'])('hết giờ lúc %s thì dừng đúng hạn', async (stage) => {
    const pieces = toPieces({ baseLevel: 6, stage: 10, buildings: [{ id: 'wood', count: 3, level: 1 }, { id: 'amp', count: 1, level: 1 }] })
    const layout = packZones(pieces, RECTANGLE)!
    let hung = 0
    const hang = (signal?: AbortSignal) => {
      hung++
      return new Promise<never>((_, reject) => signal?.addEventListener('abort', () => reject(new Expired())))
    }
    const runner: Runner = {
      parallelism: 1,
      now: () => Date.now(),
      run: (name, args, onEvent, signal) => {
        if (name === 'enumerateAmpJob') return stage === 'enumerate' ? hang(signal) : localRunner.run(name, args, onEvent)
        if (name !== 'reduceAtAmpsOnce') return localRunner.run(name, args, onEvent)
        const screening = (args as unknown[])[5] === 1_000_000
        return stage === 'full' && screening ? Promise.resolve(layout as never) : hang(signal)
      },
    }
    const states: SweepState[] = []
    const started = Date.now()
    const result = await sweepCenters(runner, pieces, RECTANGLE, layout, 0, 300, { onState: (s) => states.push(s) })
    expect(Date.now() - started).toBeLessThan(2_000)
    expect(hung).toBeGreaterThan(0)
    expect(result).toBe(layout)
    expect(states.at(-1)!.tried).toEqual([])
    if (stage === 'enumerate') expect(states.at(-1)!.enumeration!.nextJob).toBe(0)
  })

  // Hết giờ giữa lượt chạy đầy đủ, sau khi lượt sàng và 5 trên 16 lượt của vòng đầu đã xong: chạy tiếp từ trạng thái đã
  // lưu thì không giao lại lượt nào đã xong, và tính cả hai lần thì các lượt đã giao khớp đúng với một lần chạy một mạch.
  it('chạy tiếp không làm lại lượt đã xong', async () => {
    const pieces = toPieces({ baseLevel: 6, stage: 10, buildings: [{ id: 'wood', count: 3, level: 1 }, { id: 'amp', count: 1, level: 1 }] })
    const layout = packZones(pieces, RECTANGLE)!
    // Mọi lượt anneal trả về ngay bố cục xuất phát; runOnce(i) trả về false thì lượt chạy đầy đủ thứ i treo tới khi bị huỷ.
    // Đồng hồ của runner đứng yên cho tới lượt treo đầu tiên rồi nhảy qua hạn, nên kết quả không phụ thuộc tốc độ máy.
    const sweep = async (resume: SweepState | undefined, runOnce: (fullIndex: number) => boolean) => {
      const done: string[] = []
      const states: SweepState[] = []
      let fullIndex = 0
      let clock = 0
      const runner: Runner = {
        parallelism: 1,
        now: () => clock,
        run: (name, args, onEvent, signal) => {
          if (name !== 'reduceAtAmpsOnce') return localRunner.run(name, args, onEvent)
          const a = args as unknown[]
          const call = `${a[5]}:${a[7]}:${JSON.stringify(a[2])}:${JSON.stringify(a[3])}`
          if (a[5] !== 1_000_000 && !runOnce(fullIndex++)) {
            clock = Number.MAX_SAFE_INTEGER
            return new Promise<never>((_, reject) => signal?.addEventListener('abort', () => reject(new Expired())))
          }
          done.push(call)
          return Promise.resolve(layout as never)
        },
      }
      const result = await sweepCenters(runner, pieces, RECTANGLE, layout, 0, 300, { resume, onState: (s) => states.push(s) })
      return { result, done, states }
    }

    const whole = await sweep(undefined, () => true)
    const first = await sweep(undefined, (i) => i < 5)
    const saved = first.states.at(-1)!
    expect(first.done).toHaveLength(2 + 5)
    expect(saved.tried).toEqual([])
    expect(saved.trial!.full!.progress.round).toBe(0)
    expect(saved.trial!.full!.progress.done).toHaveLength(5)
    expect(saved.trial!.screened[saved.trial!.full!.key]).toHaveLength(2)
    const second = await sweep(saved, () => true)
    expect(second.done.filter((call) => first.done.includes(call))).toEqual([])
    expect([...first.done, ...second.done].sort()).toEqual([...whole.done].sort())
    expect(second.result).toBe(layout)
    expect(second.states.at(-1)!.tried).toEqual(whole.states.at(-1)!.tried)
  })
})

describe('reduceCentersAtAmps', () => {
  // Một lượt lỗi thật thì các lượt còn lại bị huỷ và lỗi tới chỗ gọi ngay, không chờ chúng tự xong.
  it('lỗi thật thì huỷ các lượt còn lại', async () => {
    const pieces = toPieces({ baseLevel: 6, stage: 10, buildings: [{ id: 'wood', count: 3, level: 1 }, { id: 'amp', count: 1, level: 1 }] })
    const layout = packZones(pieces, RECTANGLE)!
    const amps = layout.pieces.filter((p) => p.id === 'amp')
    let calls = 0
    let aborted = 0
    const runner: Runner = {
      parallelism: 1,
      now: () => Date.now(),
      run: (_name, _args, _onEvent, signal) => {
        if (calls++ === 0) return Promise.reject(new Error('worker hỏng'))
        return new Promise<never>((_, reject) =>
          signal?.addEventListener('abort', () => {
            aborted++
            reject(new Expired())
          }),
        )
      },
    }
    await expect(reduceCentersAtAmps(runner, pieces, RECTANGLE, amps, layout.centers, 0, 16, 3)).rejects.toThrow('worker hỏng')
    expect(aborted).toBe(15)
  })
})

// Các lượt chạy song song trên nhóm worker_threads; chạy tuần tự trên một luồng thì cả nhóm mất cỡ 1 tiếng rưỡi.
describe('reduceCenters', () => {
  const pool = createPool()
  afterAll(() => pool.terminate())

  // Cấp 6 và cấp 7 xuống đúng 14 và 20 center (bằng cận đã chứng minh), cấp 10 không quá 34 center.
  it.each([6, 7, 8, 10])('bố cục packZones cấp %i', { timeout: 1_800_000 }, async (level) => {
    const board = boardFor(level)
    const layout = packZones(toPieces(defaultInput(level)), board)!
    const started = Date.now()
    const minimized = minimizeCenters(layout, board)
    const reduced = await reduceCenters(controlFor(pool), layout, board)
    const evaluation = evaluateLayout(reduced)
    console.log(`cấp ${level}: ${minimized.centers.length} -> ${reduced.centers.length} center, ${Date.now() - started} ms`)
    expect(fits(reduced, board)).toBe(true)
    expect(evaluation.inactive).toBe(0)
    expect(evaluation.energy).toBeGreaterThanOrEqual(evaluateLayout(layout).energy - 1e-9)
    expect(reduced.centers.length).toBeLessThanOrEqual(minimized.centers.length)
    expect(reduced.pieces).toHaveLength(layout.pieces.length)
    expect(distinctCells(reduced)).toBe(true)
    if (level === 6) expect(reduced.centers).toHaveLength(14)
    if (level === 7) expect(reduced.centers).toHaveLength(20)
    if (level === 10) expect(reduced.centers.length).toBeLessThanOrEqual(34)
  })

  // Amp đứng yên ở một cách đặt amp của cấp 10 mà CP-SAT đã cho biết đạt được 24 center trên lưới chữ nhật.
  it('amp đứng yên ở cách đặt 24 center của cấp 10', { timeout: 3_600_000 }, async () => {
    const pieces = toPieces(defaultInput(10))
    const amp = (id: string, x: number, y: number) => ({ x: x + 8, y: y + 4, id, level: pieces.find((p) => p.id === id)!.level })
    const amps = [amp('effAmp', 0, 0), amp('amp', 4, 2), amp('amp', 1, 5), amp('amp', -2, 8), amp('effAmp', -4, 4)]
    const started = Date.now()
    const layout = (await reduceCentersAtAmps(controlFor(pool), pieces, RECTANGLE, amps, denseCenters(amps, RECTANGLE), 6690, 16, 3, 3_000_000, 600_000))!
    console.log(`amp đứng yên: ${layout?.centers.length} center, ${Date.now() - started} ms`)
    const evaluation = evaluateLayout(layout)
    expect(evaluation.inactive).toBe(0)
    expect(evaluation.energy).toBeCloseTo(6690, 6)
    expect(layout.centers).toHaveLength(24)
    expect(amps.every((a) => layout.pieces.some((p) => p.id === a.id && p.x === a.x && p.y === a.y))).toBe(true)
  })
})
