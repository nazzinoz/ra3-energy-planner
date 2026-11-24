// Nhóm worker cho test: workerpool với worker_threads, nạp thẳng src/worker.ts (Node tự xoá type), cỡ bằng số luồng CPU.
// Type của Node chỉ bật ở file này, để code trong src không lỡ dùng API của Node.
/// <reference types="node" />
import { availableParallelism } from 'node:os'
import { fileURLToPath } from 'node:url'
import workerpool from 'workerpool'
import { poolExec } from '../src/Jobs.ts'
import { SolverControl } from '../src/Solver.ts'

export const WORKERS = availableParallelism()

export function createPool() {
  return workerpool.pool(fileURLToPath(new URL('../src/worker.ts', import.meta.url)), { workerType: 'thread', maxWorkers: WORKERS })
}

export function controlFor(pool: ReturnType<typeof createPool>) {
  return new SolverControl(poolExec(pool), WORKERS)
}
