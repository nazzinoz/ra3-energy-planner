// Transform.ts: dời, xoay, lật cả bố cục giữ năng lượng và số center, xoay quanh tâm khối.
import { describe, expect, it } from 'vitest'
import { GRID_HEIGHT, GRID_WIDTH, evaluateLayout, resultKey, type Layout } from '../src/Model.ts'
import { sampleLayout } from '../src/Planner.ts'
import { bounds, flipHorizontal, flipVertical, rotateLeft, rotateRight, translate } from '../src/Transform.ts'
import { defaultInput } from './helpers.ts'

// Bố cục nhỏ giữa lưới: 3 Wood Refiner cấp 1 quanh một Wood Process Center, một Energy Amp cấp 1 bên dưới.
const small: Layout = {
  pieces: [
    { x: 10, y: 8, id: 'wood', level: 1 },
    { x: 11, y: 7, id: 'wood', level: 1 },
    { x: 12, y: 8, id: 'wood', level: 1 },
    { x: 11, y: 10, id: 'amp', level: 1 },
  ],
  centers: [{ x: 11, y: 8, type: 0 }],
}

const cells = (layout: Layout) =>
  [...layout.pieces.map((p) => `${p.id}@${p.level}:${p.x},${p.y}`), ...layout.centers.map((c) => `c${c.type}:${c.x},${c.y}`)].sort()

const transforms = { rotateLeft, rotateRight, flipHorizontal, flipVertical }

describe('Transform', () => {
  const level8 = sampleLayout(resultKey(defaultInput(8)))!

  it('mọi phép giữ năng lượng và số center', () => {
    for (const layout of [small, level8]) {
      const before = evaluateLayout(layout)
      for (const [name, f] of Object.entries(transforms)) {
        const after = f(layout)
        expect(after, name).not.toBeNull()
        const evaluation = evaluateLayout(after!)
        expect(evaluation.energy, name).toBeCloseTo(before.energy, 6)
        expect(evaluation.inactive, name).toBe(before.inactive)
        expect(after!.centers.length, name).toBe(layout.centers.length)
      }
    }
  })

  // small có khung bao 3 cột x 4 hàng, nên tâm khung lệch chẵn lẻ giữa hai chiều; level8 thì tuỳ bố cục.
  it('xoay phải rồi xoay trái, xoay bốn lần, lật hai lần thì về đúng bố cục cũ', () => {
    for (const layout of [small, level8, translate(small, 1, 0)!, translate(small, 0, 1)!]) {
      expect(cells(rotateLeft(rotateRight(layout)!)!)).toEqual(cells(layout))
      expect(cells(rotateRight(rotateLeft(layout)!)!)).toEqual(cells(layout))
      expect(cells(flipHorizontal(flipHorizontal(layout)!)!)).toEqual(cells(layout))
      expect(cells(flipVertical(flipVertical(layout)!)!)).toEqual(cells(layout))
      let turned = layout
      for (let i = 0; i < 4; i++) turned = rotateRight(turned)!
      expect(cells(turned)).toEqual(cells(layout))
    }
  })

  it('xoay và lật giữ tâm khung bao, lệch tối đa nửa ô', () => {
    const center = (l: Layout) => {
      const b = bounds(l)
      return [(b.minX + b.maxX) / 2, (b.minY + b.maxY) / 2]
    }
    for (const layout of [small, level8]) {
      const [cx, cy] = center(layout)
      for (const [name, f] of Object.entries(transforms)) {
        const [x, y] = center(f(layout)!)
        expect(Math.abs(x - cx), name).toBeLessThanOrEqual(0.5)
        expect(Math.abs(y - cy), name).toBeLessThanOrEqual(0.5)
      }
    }
  })

  it('dời hay xoay được ra ngoài lưới, chỉ trả về null khi không còn ô nào trong lưới', () => {
    expect(translate(small, -12, 0)).not.toBeNull()
    expect(translate(small, -13, 0)).toBeNull()
    expect(translate(small, 0, GRID_HEIGHT - 7)).toBeNull()
    const edge = translate(small, GRID_WIDTH - 13, 0)!
    const rotated = rotateRight(edge)!
    expect(rotated).not.toBeNull()
    expect(Math.max(...[...rotated.pieces, ...rotated.centers].map((c) => c.x))).toBeGreaterThanOrEqual(GRID_WIDTH)
  })
})
