// Dời, xoay và lật cả bố cục cho các nút biến hình trên trang. Không có bản Kotlin. Phạm vi amp tính theo khoảng cách
// Manhattan và center chỉ xét 4 ô kề, nên các phép này giữ nguyên năng lượng và số center; bố cục mới chỉ có thể sai ở
// chỗ đè lên ô không đặt được hay ra ngoài lưới. Bản nháp được phép như vậy để user dời tiếp tới chỗ hợp lệ, miễn còn ít
// nhất một ô trong lưới.
import { GRID_HEIGHT, GRID_WIDTH, type Layout } from './Model.ts'

type CellMap = (x: number, y: number) => [number, number]

function mapCells(layout: Layout, f: CellMap): Layout {
  return {
    pieces: layout.pieces.map((p) => {
      const [x, y] = f(p.x, p.y)
      return { ...p, x, y }
    }),
    centers: layout.centers.map((c) => {
      const [x, y] = f(c.x, c.y)
      return { ...c, x, y }
    }),
  }
}

export function bounds(layout: Layout) {
  const cells = [...layout.pieces, ...layout.centers]
  const xs = cells.map((c) => c.x)
  const ys = cells.map((c) => c.y)
  return { minX: Math.min(...xs), minY: Math.min(...ys), maxX: Math.max(...xs), maxY: Math.max(...ys) }
}

const isEmpty = (layout: Layout) => layout.pieces.length === 0 && layout.centers.length === 0
export const inGrid = (x: number, y: number) => x >= 0 && x < GRID_WIDTH && y >= 0 && y < GRID_HEIGHT
const touchesGrid = (layout: Layout) => isEmpty(layout) || [...layout.pieces, ...layout.centers].some((c) => inGrid(c.x, c.y))
const odd = (n: number) => Math.abs(n % 2) === 1

// Kết quả của một phép biến hình; null khi không còn ô nào trong lưới.
const keep = (layout: Layout) => (touchesGrid(layout) ? layout : null)

export function translate(layout: Layout, dx: number, dy: number): Layout | null {
  return keep(mapCells(layout, (x, y) => [x + dx, y + dy]))
}

// Trục xoay, nhân đôi để giữ được nửa ô: tâm khung bao nếu xoay quanh đó ra toạ độ nguyên (hai toạ độ của tâm cùng
// nguyên hoặc cùng lẻ nửa ô). Không thì lấy một trong hai ô kề tâm, ô có tổng toạ độ chẵn: bốn tâm khung bao mà khối
// đi qua khi xoay quanh ô đó đều chọn lại đúng ô đó, nên xoay phải rồi xoay trái, hay xoay bốn lần, về đúng chỗ cũ.
function pivot2(layout: Layout): [number, number] {
  const b = bounds(layout)
  const cx2 = b.minX + b.maxX
  const cy2 = b.minY + b.maxY
  if (odd(cx2) === odd(cy2)) return [cx2, cy2]
  if (odd(cx2)) {
    const px = (cx2 - 1) / 2
    const py = cy2 / 2
    return [odd(px + py) ? cx2 + 1 : cx2 - 1, cy2]
  }
  const px = cx2 / 2
  const py = (cy2 - 1) / 2
  return [cx2, odd(px + py) ? cy2 + 1 : cy2 - 1]
}

// Toạ độ màn hình có y hướng xuống, nên xoay phải quanh (a, b) là (x, y) -> (a + b - y, b - a + x).
export function rotateRight(layout: Layout): Layout | null {
  if (isEmpty(layout)) return layout
  const [a2, b2] = pivot2(layout)
  return keep(mapCells(layout, (x, y) => [(a2 + b2) / 2 - y, (b2 - a2) / 2 + x]))
}

export function rotateLeft(layout: Layout): Layout | null {
  if (isEmpty(layout)) return layout
  const [a2, b2] = pivot2(layout)
  return keep(mapCells(layout, (x, y) => [(a2 - b2) / 2 + y, (a2 + b2) / 2 - x]))
}

export function flipHorizontal(layout: Layout): Layout | null {
  if (isEmpty(layout)) return layout
  const b = bounds(layout)
  return keep(mapCells(layout, (x, y) => [b.minX + b.maxX - x, y]))
}

export function flipVertical(layout: Layout): Layout | null {
  if (isEmpty(layout)) return layout
  const b = bounds(layout)
  return keep(mapCells(layout, (x, y) => [x, b.minY + b.maxY - y]))
}
