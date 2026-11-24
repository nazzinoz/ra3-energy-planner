import { BUILDINGS, defaultStage, deployLimit, isUnlocked, maxBuildingLevel, type Input } from '../src/Model.ts'

// Cấu hình mặc định của một cấp căn cứ: mọi công trình đã mở bán, đủ số lượng tối đa, cấp tối đa.
export function defaultInput(level: number): Input {
  const stage = defaultStage(level)
  return {
    baseLevel: level,
    stage,
    buildings: BUILDINGS.filter((b) => isUnlocked(b, level, stage)).map((b) => ({ id: b.id, count: deployLimit(b, level), level: maxBuildingLevel(b, level) })),
  }
}
