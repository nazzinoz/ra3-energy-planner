// Các ca trong docs/testing.md, cho bản TS. Phần cận và packZones lấy từ
// fixtures/solver.json, dùng chung với src/test/kotlin/ra3/FixtureTest.kt.
import { afterAll, describe, expect, it } from 'vitest'
import fixture from '../../fixtures/solver.json' with { type: 'json' }
import { AmpConfigEnumerator, canonicalKey } from '../src/AmpConfigs.ts'
import { AmpFilter } from '../src/AmpFilter.ts'
import { annealLayout } from '../src/Anneal.ts'
import { centerLowerBound, centerLowerBoundAt, minimizeCenters } from '../src/Centers.ts'
import { FullZoneFilter } from '../src/FullZoneFilter.ts'
import { parseInput, parseLayout } from '../src/JsonCodec.ts'
import { baseEnergyOf, boardFor, ceilingOf, evaluateLayout, fits, resultKey, toPieces, type Input, type Piece } from '../src/Model.ts'
import { sampleLayout } from '../src/Planner.ts'
import { Search } from '../src/Search.ts'
import { Expired, poolExec, type Exec } from '../src/Jobs.ts'
import { Cancelled, runSolver, SolverControl, type SolverMessage, type SolverOptions } from '../src/Solver.ts'
import { zoneSplitBound } from '../src/ZoneBound.ts'
import { coveredAtBound, packZones, zoneCapacity, zoneCapacityBound } from '../src/ZonePack.ts'
import { defaultInput, partlyCovered, withExtraCenter } from './helpers.ts'
import { controlFor, createPool, WORKERS } from './pool.ts'

interface FixtureCase {
  note: string
  defaultLevel?: number
  input?: Record<string, unknown>
}

const caseInput = (c: FixtureCase): Input => (c.defaultLevel !== undefined ? defaultInput(c.defaultLevel) : parseInput(c.input!))
const casePieces = (c: FixtureCase): Piece[] => toPieces(caseInput(c))
const countBy = (pieces: Piece[]) => {
  const counts: Record<string, number> = {}
  for (const p of pieces) counts[`${p.id}@${p.level}`] = (counts[`${p.id}@${p.level}`] ?? 0) + 1
  return counts
}

describe('fixture dùng chung', () => {
  it('sức chứa vùng', () => {
    for (const [radius, capacity] of Object.entries(fixture.zoneCapacity)) expect(zoneCapacity(Number(radius))).toBe(capacity)
  })

  it.each(fixture.bounds)('cận zone-capacity: $note', (c) => {
    expect(zoneCapacityBound(casePieces(c))).toBeCloseTo(c.zoneCapacity, 9)
  })

  it.each(fixture.bounds)('packZones: $note', (c) => {
    const pieces = casePieces(c)
    const board = boardFor(caseInput(c).baseLevel)
    const layout = packZones(pieces, board)!
    expect(layout).not.toBeNull()
    const evaluation = evaluateLayout(layout)
    expect(layout.pieces).toHaveLength(pieces.length)
    const cells = [...layout.pieces, ...layout.centers].map((p) => `${p.x},${p.y}`)
    expect(new Set(cells).size).toBe(cells.length)
    expect(fits(layout, board)).toBe(true)
    expect(evaluation.inactive).toBe(0)
    expect(evaluation.energy).toBeCloseTo(c.pack, 9)
  })

  it.each(fixture.covered as (FixtureCase & Record<string, any>)[])('coveredAtBound: $note', (c) => {
    const pieces = casePieces(c)
    const cover = coveredAtBound(pieces)!
    expect(cover).not.toBeNull()
    if (c.energy !== undefined) expect(cover.energy).toBeCloseTo(c.energy, 9)
    expect(cover.energy).toBeCloseTo(zoneCapacityBound(pieces)!, 9)
    if (c.ampCount !== undefined) expect(cover.amps).toHaveLength(c.ampCount)
    if (c.ampLevels !== undefined) expect(cover.amps.map((a) => a.level)).toEqual(c.ampLevels)
    if (c.fullZones !== undefined) expect(cover.fullZones).toBe(c.fullZones)
    if (c.fullAmpCount !== undefined) expect(cover.fullAmps).toHaveLength(c.fullAmpCount)
    if (c.fullAmpIds !== undefined) expect(cover.fullAmps.map((a) => a.id)).toEqual(c.fullAmpIds)
    if (c.fullTwo !== undefined) expect(cover.fullTwo).toBe(c.fullTwo)
    if (c.fullThree !== undefined) expect(cover.fullThree).toBe(c.fullThree)
    if (c.refinerCounts !== undefined) expect(countBy(cover.refiners)).toEqual(c.refinerCounts)
  })

  it.each(fixture.centerLowerBound as (FixtureCase & Record<string, any>)[])('centerLowerBound: $note', (c) => {
    expect(centerLowerBound(casePieces(c))).toBe(c.simple)
    for (const [energy, bound] of c.atEnergy ?? []) expect(centerLowerBoundAt(caseInput(c), energy)).toBe(bound)
  })

  it.each(fixture.minimizeCenters)('minimizeCenters: $note', (c) => {
    const layout = parseLayout(c.layout)
    const minimized = minimizeCenters(layout, boardFor(c.baseLevel))
    expect(minimized.centers).toEqual(c.centers)
    expect(evaluateLayout(minimized).energy).toBeCloseTo(evaluateLayout(layout).energy, 9)
  })

  it.each(fixture.ampConfigs as Record<string, any>[])('AmpConfigEnumerator: $note', (c) => {
    let configs = 0
    const keys = new Set<string>()
    new AmpConfigEnumerator(c.radii, c.counts).forEach((spots) => {
      configs++
      if (c.canonical !== undefined) keys.add(canonicalKey(spots))
    })
    expect(configs).toBe(c.configs)
    if (c.canonical !== undefined) expect(keys.size).toBe(c.canonical)
  }, 60_000)

  it('canonicalKey', () => {
    for (const c of fixture.canonicalKey) expect(canonicalKey(c.spots)).toBe(c.key)
  })

  it.each(fixture.ampFilter)('AmpFilter: $note', (c) => {
    expect(new AmpFilter(c.radii, c.refiners, c.limit, c.demand).passes(c.spots)).toBe(c.passes)
  })

  it.each(fixture.fullZoneFilter as Record<string, any>[])('FullZoneFilter: $note', (c) => {
    const capacity = new Map(Object.entries(c.capacity as Record<string, number>).map(([r, cap]) => [Number(r), cap]))
    expect(new FullZoneFilter(c.radii, capacity, c.needTwo, c.needThree, c.wasteBudget, c.full ?? null).passes(c.spots)).toBe(c.passes)
  })
})

describe('bộ duyệt', () => {
  // Không có mốc thì bộ duyệt phải duyệt hết cây (k/N = 1) và ra đúng năng lượng.
  const assertExhausted = (buildings: { id: string; count: number; level: number }[], expected: number) => {
    const pieces = toPieces({ baseLevel: 6, stage: 10, buildings })
    let bestLayout = null as Parameters<typeof evaluateLayout>[0] | null
    const result = new Search(pieces, boardFor(6), { onBest: (_, layout) => (bestLayout = layout) }).run()
    expect(result.completed).toBe(true)
    expect(result.doneLog).toBeCloseTo(result.totalLog, 9)
    expect(result.best).toBeCloseTo(expected, 9)
    expect(evaluateLayout(bestLayout!).energy).toBeCloseTo(expected, 9)
  }

  it('ca nhỏ: 3 Wood Refiner cấp 1 và 1 Energy Amp cấp 1 ra 54', () => {
    assertExhausted([{ id: 'wood', count: 3, level: 1 }, { id: 'amp', count: 1, level: 1 }], 54)
  })

  it('ca vừa: 6 Wood-Stone Refiner cấp 1 và 1 Energy Amp cấp 1 ra 273,6', () => {
    assertExhausted([{ id: 'woodStone', count: 6, level: 1 }, { id: 'amp', count: 1, level: 1 }], 273.6)
  })

  it('lỗi ném ra từ onTick tới được nơi gọi run()', () => {
    class Stop extends Error {}
    const pieces = toPieces({ baseLevel: 6, stage: 10, buildings: [{ id: 'wood', count: 11, level: 1 }, { id: 'amp', count: 1, level: 1 }] })
    const search = new Search(pieces, boardFor(6), {
      onTick: (p) => {
        if (p.nodes > 100_000) throw new Stop()
      },
    })
    expect(() => search.run()).toThrow(Stop)
  })
})

describe('anneal và cận chia kho theo vùng', () => {
  const pool = createPool()
  afterAll(() => pool.terminate())

  const anneal = async (level: number) => {
    const pieces = toPieces(defaultInput(level))
    const layout = await annealLayout(controlFor(pool), pieces, boardFor(level), 8, 1_000_000)
    expect(fits(layout, boardFor(level))).toBe(true)
    return { pieces, evaluation: evaluateLayout(layout) }
  }

  it('cấp 6: anneal ra 1672 và cận chia kho theo vùng cũng ra 1672', { timeout: 300_000 }, async () => {
    const { pieces, evaluation } = await anneal(6)
    expect(evaluation.energy).toBeCloseTo(1672, 9)
    const amp = pieces.find((p) => p.kind === 'amp')!
    const bound = zoneSplitBound(pieces, Math.round((evaluation.energy - baseEnergyOf(pieces)) / (amp.value - 1)))!
    expect(bound.upperBound).toBeCloseTo(1672, 9)
  })

  it('cấp 10: anneal chạm mức trần 6690', { timeout: 300_000 }, async () => {
    const { pieces, evaluation } = await anneal(10)
    expect(ceilingOf(pieces)).toBeCloseTo(6690, 9)
    expect(evaluation.energy).toBeCloseTo(6690, 9)
  })
})

describe('runSolver', () => {
  const pool = createPool()
  afterAll(() => pool.terminate())

  const until = async (condition: () => boolean, timeoutMs = 60_000) => {
    const end = Date.now() + timeoutMs
    while (!condition()) {
      if (Date.now() > end) throw new Error('Hết giờ chờ')
      await new Promise((resolve) => setTimeout(resolve, 50))
    }
  }

  // Ở ca này mức trần đã là 54 (amp phủ cả 3 refiner), nên cận zone-capacity không thấp hơn được.
  it('ca nhỏ chạm mức trần 54', { timeout: 120_000 }, async () => {
    const messages: SolverMessage[] = []
    const input = { baseLevel: 6, stage: 10, buildings: [{ id: 'wood', count: 3, level: 1 }, { id: 'amp', count: 1, level: 1 }] }
    await runSolver(input, null, controlFor(pool), {}, (m) => messages.push(m))
    const bests = messages.filter((m) => m.type === 'best')
    expect(bests.at(-1)!.energy).toBeCloseTo(54, 9)
    expect(messages.at(-1)).toMatchObject({ type: 'done', proven: true, provenBy: 'ceiling' })
    expect(messages.some((m) => m.type === 'error')).toBe(false)
  })

  it.each([
    { level: 6, energy: 1672, centers: 14, provenBy: 'zone-capacity' },
    { level: 8, energy: 4212, centers: 27, provenBy: 'zone-capacity' },
    { level: 10, energy: 6690, centers: 24, provenBy: 'ceiling' },
  ])('cấp $level: bố cục mồi đã chạm cả hai cận thì nhận luôn, không giảm center', { timeout: 60_000 }, async ({ level, energy, centers, provenBy }) => {
    const input = defaultInput(level)
    const messages: SolverMessage[] = []
    await runSolver(input, null, controlFor(pool), { seedLayout: sampleLayout(resultKey(input)), centerSweep: true }, (m) => messages.push(m))
    const bests = messages.filter((m) => m.type === 'best')
    expect(bests).toHaveLength(1)
    expect(bests[0].source).toBe('seed')
    expect(bests[0].energy).toBeCloseTo(energy, 9)
    expect(bests[0].layout.centers).toHaveLength(centers)
    expect(messages.some((m) => m.type === 'progress')).toBe(false)
    expect(messages.at(-1)).toMatchObject({ type: 'done', proven: true, provenBy })
  })

  it('bố cục mồi chạm cận năng lượng mà còn dư center thì vẫn giảm center', { timeout: 60_000 }, async () => {
    const input = defaultInput(6)
    const control = controlFor(pool)
    const messages: SolverMessage[] = []
    const running = runSolver(input, null, control, { seedLayout: withExtraCenter(sampleLayout(resultKey(input))!) }, (m) => {
      messages.push(m)
      if (m.type === 'progress' && m.phase === 'reduce') control.cancel()
    })
    await expect(running).rejects.toBeInstanceOf(Cancelled)
    expect(messages.some((m) => m.type === 'best')).toBe(false)
  })

  // Bỏ cận zone-capacity để cận lượt tự tính còn là mức trần; cận đã biết 1672 thấp hơn, và packZones chạm nó trước khi
  // tới bước tính cận chia kho theo vùng.
  it('cận đã biết thấp hơn cận tự tính thì dừng khi chạm nó', { timeout: 120_000 }, async () => {
    const exec = poolExec(pool)
    const noCapacity: Exec = (name, args, onEvent) =>
      name === 'zoneCapacityBound' ? { promise: Promise.resolve(null as never), cancel: () => {} } : exec(name, args, onEvent)
    const messages: SolverMessage[] = []
    await runSolver(defaultInput(6), null, new SolverControl(noCapacity, WORKERS), { knownBound: { upperBound: 1672, source: 'zone-split' } }, (m) =>
      messages.push(m),
    )
    expect(messages.at(-1)).toMatchObject({ type: 'done', proven: true, provenBy: 'zone-split', upperBound: 1672 })
    expect(messages.some((m) => m.type === 'progress' && m.phase === 'bound')).toBe(false)
  })

  // Bỏ cận zone-capacity, packZones và cận chia kho theo vùng, cho anneal chạy 0 vòng, để chỉ bộ duyệt chạm được mức
  // trần; có bật bước thử cách đặt amp mà lượt chỉ được báo done một lần.
  it('bộ duyệt chạm cận thì lượt chỉ báo done một lần', { timeout: 120_000 }, async () => {
    const exec = poolExec(pool)
    const onlySearch: Exec = (name, args, onEvent) => {
      if (name === 'zoneCapacityBound' || name === 'packZones') return { promise: Promise.resolve(null as never), cancel: () => {} }
      if (name === 'zoneSplitBound') return { promise: Promise.resolve({ result: null, timedOut: false } as never), cancel: () => {} }
      if (name === 'annealRun') return exec(name, [args[0], args[1], args[2], 0] as typeof args, onEvent)
      return exec(name, args, onEvent)
    }
    const messages: SolverMessage[] = []
    const input = { baseLevel: 6, stage: 10, buildings: [{ id: 'wood', count: 3, level: 1 }, { id: 'amp', count: 1, level: 1 }] }
    await runSolver(input, null, new SolverControl(onlySearch, WORKERS), { centerSweep: true }, (m) => messages.push(m))
    expect(messages.some((m) => m.type === 'best' && m.source === 'search')).toBe(true)
    expect(messages.filter((m) => m.type === 'done')).toHaveLength(1)
    expect(messages.at(-1)).toMatchObject({ type: 'done', proven: true, provenBy: 'ceiling', upperBound: 54 })
  })

  // Bỏ cận zone-capacity, packZones và cận chia kho theo vùng, cho bộ duyệt báo duyệt hết với năng lượng tốt nhất
  // searchBest; annealRun thay bằng hàm anneal. Bước giảm center trả lại nguyên bố cục, và bước thử cách đặt amp không có
  // cách nào để thử. Lượt chạy ca nhỏ 3 Wood Refiner cấp 1 và 1 Energy Amp cấp 1.
  const runExhausted = async (searchBest: number, anneal: (args: unknown[]) => Promise<unknown>, options: SolverOptions = {}) => {
    const exec = poolExec(pool)
    const stubbed: Exec = (name, args, onEvent) => {
      if (name === 'zoneCapacityBound' || name === 'packZones') return { promise: Promise.resolve(null as never), cancel: () => {} }
      if (name === 'zoneSplitBound') return { promise: Promise.resolve({ result: null, timedOut: false } as never), cancel: () => {} }
      if (name === 'annealRun') return { promise: anneal(args) as Promise<never>, cancel: () => {} }
      if (name === 'minimizeCenters') return { promise: Promise.resolve(args[0] as never), cancel: () => {} }
      if (name === 'reduceCentersRun') return { promise: Promise.resolve(null as never), cancel: () => {} }
      if (name === 'enumerateAmpJob') return { promise: Promise.resolve([] as never), cancel: () => {} }
      if (name === 'search') {
        const progress = { nodes: 0, doneLog: 0, totalLog: 0, best: searchBest, ceiling: 54, completed: true }
        return { promise: Promise.resolve({ progress, reached: false } as never), cancel: () => {} }
      }
      return exec(name, args, onEvent)
    }
    const messages: SolverMessage[] = []
    const input = { baseLevel: 6, stage: 10, buildings: [{ id: 'wood', count: 3, level: 1 }, { id: 'amp', count: 1, level: 1 }] }
    await runSolver(input, null, new SolverControl(stubbed, WORKERS), options, (m) => messages.push(m))
    return messages
  }
  const annealZero = (args: unknown[]) => poolExec(pool)('annealRun', [args[0], args[1], args[2], 0] as never).promise
  const partlyCoveredEnergy = evaluateLayout(partlyCovered).energy
  const annealPartlyCovered = async () => ({ layout: partlyCovered, score: 0 })

  it('duyệt hết mà năng lượng của bộ duyệt chỉ lệch ở phần làm tròn thì vẫn báo done', { timeout: 120_000 }, async () => {
    const messages = await runExhausted(partlyCoveredEnergy + 1e-7, annealPartlyCovered)
    expect(partlyCoveredEnergy).toBeLessThan(54)
    expect(messages.some((m) => m.type === 'error')).toBe(false)
    expect(messages.at(-1)).toMatchObject({ type: 'done', proven: true, provenBy: 'exhaustive', upperBound: partlyCoveredEnergy })
  })

  it('duyệt hết mà số center còn trên cận dưới thì chạy bước thử cách đặt amp rồi mới báo done', { timeout: 120_000 }, async () => {
    const messages = await runExhausted(partlyCoveredEnergy, annealPartlyCovered, { centerSweep: true })
    const bound = messages.findIndex((m) => m.type === 'bound' && m.source === 'exhaustive')
    const sweep = messages.findIndex((m) => m.type === 'progress' && m.phase === 'centers')
    expect(bound).toBeGreaterThanOrEqual(0)
    expect(sweep).toBeGreaterThan(bound)
    expect(messages.filter((m) => m.type === 'done')).toHaveLength(1)
    expect(messages.at(-1)).toMatchObject({ type: 'done', proven: true, provenBy: 'exhaustive', upperBound: partlyCoveredEnergy })
  })

  it('duyệt hết mà bộ duyệt gặp bố cục tốt hơn bố cục lượt đã nhận thì báo lỗi', { timeout: 120_000 }, async () => {
    const messages = await runExhausted(54, annealZero)
    expect(messages.filter((m) => m.type === 'best').at(-1)!.energy).toBeLessThan(54)
    expect(messages.some((m) => m.type === 'done')).toBe(false)
    expect(messages.at(-1)).toMatchObject({ type: 'error' })
  })

  it('duyệt hết mà lượt chưa nhận bố cục nào thì báo lỗi', { timeout: 120_000 }, async () => {
    // Bố cục không có center nên mọi refiner đều tắt, lượt không nhận.
    const noCenters = async (args: unknown[]) => ({
      layout: { pieces: (args[0] as Piece[]).map((p, i) => ({ x: 10 + 2 * i, y: 10, id: p.id, level: p.level })), centers: [] },
      score: 0,
    })
    const messages = await runExhausted(-1, noCenters)
    expect(messages.some((m) => m.type === 'best')).toBe(false)
    expect(messages.some((m) => m.type === 'done')).toBe(false)
    expect(messages.at(-1)).toMatchObject({ type: 'error' })
  })

  it('cận đã biết thấp hơn đáp án thì bỏ nó', { timeout: 120_000 }, async () => {
    const messages: SolverMessage[] = []
    const input = { baseLevel: 6, stage: 10, buildings: [{ id: 'wood', count: 3, level: 1 }, { id: 'amp', count: 1, level: 1 }] }
    await runSolver(input, null, controlFor(pool), { knownBound: { upperBound: 50, source: 'zone-split' } }, (m) => messages.push(m))
    expect(messages.filter((m) => m.type === 'best').at(-1)!.energy).toBeCloseTo(54, 9)
    expect(messages.at(-1)).toMatchObject({ type: 'done', proven: true, provenBy: 'ceiling', upperBound: 54 })
  })

  // Tạm dừng huỷ mọi việc đang chạy và không giao việc mới, đồng hồ đứng yên; tiếp tục thì giao lại; dừng thì runSolver
  // ném Cancelled và không còn việc nào chạy.
  it('tạm dừng, tiếp tục và dừng', { timeout: 300_000 }, async () => {
    const messages: SolverMessage[] = []
    const control = controlFor(pool)
    const running = runSolver(defaultInput(6), null, control, {}, (m) => messages.push(m))
    const outcome = running.then(
      () => 'finished',
      (error) => (error instanceof Cancelled ? 'cancelled' : error),
    )
    await until(() => messages.some((m) => m.type === 'progress' && m.phase === 'reduce'))
    await until(() => pool.stats().activeTasks > 0)
    control.pause()
    await until(() => pool.stats().activeTasks === 0, 10_000)
    const clock = control.now()
    const count = messages.length
    await new Promise((resolve) => setTimeout(resolve, 1_000))
    expect(control.now()).toBe(clock)
    expect(messages.length).toBe(count)
    expect(pool.stats().activeTasks).toBe(0)
    control.resume()
    await until(() => pool.stats().activeTasks > 0, 10_000)
    expect(control.now()).toBeGreaterThanOrEqual(clock)
    control.cancel()
    expect(await outcome).toBe('cancelled')
    await until(() => pool.stats().activeTasks === 0, 10_000)
    expect(messages.some((m) => m.type === 'error' || m.type === 'done')).toBe(false)
  })
})

describe('SolverControl', () => {
  // Huỷ signal của một lời gọi run thì việc đó bị huỷ và run ném Expired; signal đã huỷ từ trước thì không giao việc.
  // cancel() trả về chính promise đã bị reject, như workerpool, để test bắt được listener trả giá trị đó cho EventTarget.
  it('huỷ việc theo signal', async () => {
    let started = 0
    let cancelled = 0
    const exec: Exec = () => {
      started++
      let fail = (_: Error) => {}
      const promise = new Promise<never>((_, reject) => (fail = reject))
      promise.catch(() => {})
      const cancel = () => {
        cancelled++
        fail(new Error('cancelled'))
        return promise
      }
      return { promise, cancel }
    }
    const control = new SolverControl(exec, 1)
    const abort = new AbortController()
    const running = control.run('packZones', [[], boardFor(6)], undefined, abort.signal)
    while (started === 0) await new Promise((resolve) => setTimeout(resolve, 0))
    abort.abort()
    await expect(running).rejects.toBeInstanceOf(Expired)
    expect(cancelled).toBe(1)
    await expect(control.run('packZones', [[], boardFor(6)], undefined, abort.signal)).rejects.toBeInstanceOf(Expired)
    expect(started).toBe(1)
  })
})
