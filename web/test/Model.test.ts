// Fixture dùng chung với src/test/kotlin/ra3/FixtureTest.kt: hai bản mô hình phải cho cùng kết quả.
import { describe, expect, it } from 'vitest'
import fixture from '../../fixtures/model.json'
import { parseInput, parseLayout } from '../src/JsonCodec'
import {
  BOARDS,
  BUILDINGS,
  GRID_WIDTH,
  boardFor,
  defaultStage,
  deployLimit,
  evaluateLayout,
  fitToBoard,
  fits,
  inputKey,
  isUnlocked,
  layoutToText,
  maxBuildingLevel,
  resultKey,
  validateInput,
  type Layout,
} from '../src/Model'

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

// Mỗi file trong layouts/ là bố cục của cấu hình mặc định; cùng kiểm tra như savedLayouts trong FixtureTest.kt.
describe('layouts/', () => {
  const defaultBuildings = (level: number) => {
    const stage = defaultStage(level)
    return BUILDINGS.filter((b) => isUnlocked(b, level, stage)).map((b) => ({ id: b.id, count: deployLimit(b, level), level: maxBuildingLevel(b, level) }))
  }

  it('có file', () => expect(Object.keys(savedLayouts).length).toBeGreaterThan(0))

  it.each(Object.entries(savedLayouts))('%s', (_, { default: saved }) => {
    const layout = parseLayout(saved.layout)
    for (const level of saved.levels as number[]) {
      expect(saved.buildings.map((b: any) => ({ id: b.id, count: b.count, level: b.level }))).toEqual(defaultBuildings(level))
      expect(boardFor(level).name).toBe(saved.board)
      expect(fits(layout, boardFor(level))).toBe(true)
    }
    const evaluation = evaluateLayout(layout)
    expect(evaluation.energy).toBeCloseTo(saved.energy, 9)
    expect(evaluation.inactive).toBe(0)
    expect(layout.centers).toHaveLength(saved.centers)
  })
})
