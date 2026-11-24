// Trang đo tốc độ chạy song song trên trình duyệt (bench.html): chạy các lượt anneal của cấp 10 mặc định, mỗi lượt 1 triệu
// vòng lặp, với số worker tăng dần, rồi in số lượt mỗi giây và hệ số nhanh lên so với 1 worker. Không có bản Kotlin, và
// không vào bản build: mở bằng npm run dev.
import workerpool from 'workerpool'
import { poolExec } from './Jobs.ts'
import { BUILDINGS, boardFor, defaultStage, deployLimit, isUnlocked, maxBuildingLevel, toPieces } from './Model.ts'
import workerUrl from './worker.ts?worker&url'

const ITERATIONS = 1_000_000
const out = document.getElementById('out')!
const log = (line: string) => (out.textContent += `${line}\n`)

async function measure(workers: number, pieces: ReturnType<typeof toPieces>): Promise<number> {
  const pool = workerpool.pool(workerUrl, { maxWorkers: workers, workerOpts: { type: 'module' } })
  const exec = poolExec(pool)
  const board = boardFor(10)
  try {
    // Lượt khởi động: nạp worker và cho JIT chạy nóng, không tính giờ.
    await Promise.all(Array.from({ length: workers }, (_, i) => exec('annealRun', [pieces, board, i, ITERATIONS / 10]).promise))
    const runs = Math.max(4, 2 * workers)
    const started = performance.now()
    await Promise.all(Array.from({ length: runs }, (_, i) => exec('annealRun', [pieces, board, i, ITERATIONS]).promise))
    return runs / ((performance.now() - started) / 1000)
  } finally {
    await pool.terminate()
  }
}

document.getElementById('start')!.addEventListener('click', async (event) => {
  ;(event.currentTarget as HTMLButtonElement).disabled = true
  const stage = defaultStage(10)
  const pieces = toPieces({
    baseLevel: 10,
    stage,
    buildings: BUILDINGS.filter((b) => isUnlocked(b, 10, stage)).map((b) => ({ id: b.id, count: deployLimit(b, 10), level: maxBuildingLevel(b, 10) })),
  })
  const max = navigator.hardwareConcurrency || 4
  const counts = [...new Set([1, 2, 4, 8, 12, 16, 24, 32].filter((n) => n < max).concat(max))]
  log(`${navigator.userAgent}`)
  log(`hardwareConcurrency = ${max}, mỗi lượt ${ITERATIONS.toLocaleString('vi-VN')} vòng lặp`)
  let single = 0
  for (const workers of counts) {
    const rate = await measure(workers, pieces)
    if (workers === 1) single = rate
    log(`${String(workers).padStart(2)} worker: ${rate.toFixed(2)} lượt/giây, nhanh gấp ${(rate / single).toFixed(2)} lần 1 worker`)
  }
  log('Xong.')
})
