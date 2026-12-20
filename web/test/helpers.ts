import {
  BUILDINGS,
  GRID_HEIGHT,
  GRID_WIDTH,
  boardFor,
  defaultStage,
  deployLimit,
  isOpen,
  isUnlocked,
  maxBuildingLevel,
  type Input,
  type Layout,
} from '../src/Model.ts'

// Cấu hình mặc định của một cấp căn cứ ở màn RA stage: mọi công trình đã mở bán, đủ số lượng tối đa, cấp tối đa.
export function defaultInput(level: number, stage: number = defaultStage(level)): Input {
  return {
    baseLevel: level,
    stage,
    buildings: BUILDINGS.filter((b) => isUnlocked(b, level, stage)).map((b) => ({ id: b.id, count: deployLimit(b, level), level: maxBuildingLevel(b, level) })),
  }
}

// Bố cục của ca nhỏ 3 Wood Refiner cấp 1 và 1 Energy Amp cấp 1: chỉ một refiner nằm trong vùng amp, và dùng 2 center
// trong khi cận dưới là 1.
export const partlyCovered: Layout = {
  pieces: [
    { x: 10, y: 14, id: 'amp', level: 1 },
    { x: 10, y: 16, id: 'wood', level: 1 },
    { x: 12, y: 16, id: 'wood', level: 1 },
    { x: 20, y: 16, id: 'wood', level: 1 },
  ],
  centers: [
    { x: 11, y: 16, type: 0 },
    { x: 21, y: 16, type: 0 },
  ],
}

// Bố cục cấp 6 thêm một center ở ô trống đầu tiên: cùng năng lượng, nhiều center hơn.
export function withExtraCenter(layout: Layout): Layout {
  const board = boardFor(6)
  const used = new Set([...layout.pieces, ...layout.centers].map((c) => `${c.x},${c.y}`))
  for (let y = 0; y < GRID_HEIGHT; y++) {
    for (let x = 0; x < GRID_WIDTH; x++) {
      if (isOpen(board, x, y) && !used.has(`${x},${y}`)) return { ...layout, centers: [...layout.centers, { x, y, type: 0 }] }
    }
  }
  throw new Error('Không còn ô trống')
}
