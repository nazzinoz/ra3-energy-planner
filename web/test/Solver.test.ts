// Các ca của mục Kiểm tra sau khi sửa solver trong CLAUDE.md, cho bản TS. Phần cận và packZones lấy từ
// fixtures/solver.json, dùng chung với src/test/kotlin/ra3/FixtureTest.kt.
import { describe, expect, it } from 'vitest'
import fixture from '../../fixtures/solver.json' with { type: 'json' }
import { AmpConfigEnumerator, canonicalKey } from '../src/AmpConfigs.ts'
import { AmpFilter } from '../src/AmpFilter.ts'
import { annealLayout } from '../src/Anneal.ts'
import { centerLowerBound, centerLowerBoundAt, minimizeCenters } from '../src/Centers.ts'
import { FullZoneFilter } from '../src/FullZoneFilter.ts'
import { parseInput, parseLayout } from '../src/JsonCodec.ts'
import { baseEnergyOf, boardFor, ceilingOf, evaluateLayout, fits, toPieces, type Input, type Piece } from '../src/Model.ts'
import { Search } from '../src/Search.ts'
import { zoneSplitBound } from '../src/ZoneBound.ts'
import { coveredAtBound, packZones, zoneCapacity, zoneCapacityBound } from '../src/ZonePack.ts'
import { defaultInput } from './helpers.ts'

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
  const anneal = (level: number) => {
    const pieces = toPieces(defaultInput(level))
    const layout = annealLayout(pieces, boardFor(level), 8, 1_000_000)
    expect(fits(layout, boardFor(level))).toBe(true)
    return { pieces, evaluation: evaluateLayout(layout) }
  }

  it('cấp 6: anneal ra 1672 và cận chia kho theo vùng cũng ra 1672', { timeout: 300_000 }, () => {
    const { pieces, evaluation } = anneal(6)
    expect(evaluation.energy).toBeCloseTo(1672, 9)
    const amp = pieces.find((p) => p.kind === 'amp')!
    const bound = zoneSplitBound(pieces, Math.round((evaluation.energy - baseEnergyOf(pieces)) / (amp.value - 1)))!
    expect(bound.upperBound).toBeCloseTo(1672, 9)
  })

  it('cấp 10: anneal chạm mức trần 6690', { timeout: 300_000 }, () => {
    const { pieces, evaluation } = anneal(10)
    expect(ceilingOf(pieces)).toBeCloseTo(6690, 9)
    expect(evaluation.energy).toBeCloseTo(6690, 9)
  })
})
