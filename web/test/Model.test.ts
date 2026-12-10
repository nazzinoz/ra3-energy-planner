// Fixture dùng chung với src/test/kotlin/ra3/FixtureTest.kt: hai bản mô hình phải cho cùng kết quả.
import { describe, expect, it } from 'vitest'
import fixture from '../../fixtures/model.json' with { type: 'json' }
import { parseInput, parseLayout } from '../src/JsonCodec.ts'
import { BOARDS, GRID_WIDTH, boardFor, evaluateLayout, fitToBoard, fits, inputKey, layoutToText, resultKey, validateInput, type Layout } from '../src/Model.ts'
import { defaultInput } from './helpers.ts'

const savedLayouts = import.meta.glob<{ default: Record<string, any> }>('../../layouts/*.json', { eager: true })

describe('fixture dùng chung', () => {
  it('bản đồ', () => {
    for (const [name, count] of Object.entries(fixture.boards.openCounts)) {
      expect(BOARDS.find((b) => b.name === name)!.open.reduce((sum, v) => sum + v, 0), name).toBe(count)
    }
    for (const [level, name] of Object.entries(fixture.boards.boardFor)) expect(boardFor(Number(level)).name).toBe(name)
  })

  it.each(fixture.inputs)('đầu vào: $note', (c) => {
    const input = parseInput(c.raw as Record<string, unknown>)
    expect(input.stage).toBe(c.stage)
    expect(inputKey(input)).toBe(c.inputKey)
    expect(resultKey(input)).toBe(c.resultKey)
    expect(validateInput(input)).toEqual(c.errors)
  })

  it.each(fixture.evaluations)('đánh giá bố cục: $note', (c) => {
    const evaluation = evaluateLayout(parseLayout(c.layout))
    expect(evaluation.energy).toBeCloseTo(c.energy, 9)
    expect(evaluation.inactive).toBe(c.inactive)
    expect(evaluation.uncovered).toBe(c.uncovered)
    expect(evaluation.details).toHaveLength(c.details.length)
    c.details.forEach((d, i) => {
      const got = evaluation.details[i]
      expect([got.x, got.y, got.active]).toEqual([d.x, d.y, d.active])
      expect(got.factor).toBeCloseTo(d.factor, 9)
      expect(got.energy).toBeCloseTo(d.energy, 9)
    })
  })

  it('bản vẽ chữ', () => {
    for (const c of fixture.layoutText) expect(layoutToText(parseLayout(c.layout))).toEqual(c.text)
  })

  it.each(fixture.fitToBoard)('fitToBoard: $note', (c) => {
    const layout: Layout =
      'layout' in c
        ? parseLayout(c.layout)
        : {
            pieces: Array.from({ length: GRID_WIDTH * c.fullRows! }, (_, i) => ({ x: i % GRID_WIDTH, y: Math.floor(i / GRID_WIDTH), id: 'wood', level: 1 })),
            centers: [],
          }
    const fitted = fitToBoard(layout, boardFor(c.baseLevel))
    expect(fitted).toEqual(c.fitted === null ? null : parseLayout(c.fitted))
  })
})

// Mỗi file trong layouts/ là danh sách bố cục của cấu hình mặc định ở màn RA stage của file (không có stage thì là màn
// RA cấp căn cứ yêu cầu); cùng kiểm tra như savedLayouts trong FixtureTest.kt.
describe('layouts/', () => {
  const defaultBuildings = (level: number, stage: number | undefined) => defaultInput(level, stage).buildings

  it('có file', () => expect(Object.keys(savedLayouts).length).toBeGreaterThan(0))

  it.each(Object.entries(savedLayouts))('%s', (_, { default: saved }) => {
    const layouts = (saved.layouts as unknown[]).map(parseLayout)
    expect(layouts.length).toBeGreaterThan(0)
    const distinct = new Set(
      layouts.map((l) =>
        JSON.stringify([l.pieces.map((p) => `${p.x}:${p.y}:${p.id}:${p.level}`).sort(), l.centers.map((c) => `${c.x}:${c.y}:${c.type}`).sort()]),
      ),
    )
    expect(distinct.size).toBe(layouts.length)
    for (const level of saved.levels as number[]) {
      expect(saved.buildings.map((b: any) => ({ id: b.id, count: b.count, level: b.level }))).toEqual(defaultBuildings(level, saved.stage))
      expect(boardFor(level).name).toBe(saved.board)
      layouts.forEach((layout, index) => expect(fits(layout, boardFor(level)), `#${index}`).toBe(true))
    }
    layouts.forEach((layout, index) => {
      const evaluation = evaluateLayout(layout)
      expect(evaluation.energy, `#${index}`).toBeCloseTo(saved.energy, 9)
      expect(evaluation.inactive, `#${index}`).toBe(0)
      expect(layout.centers, `#${index}`).toHaveLength(saved.centers)
    })
  })
})
