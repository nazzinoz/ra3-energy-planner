// Điểm vào của mỗi worker trong nhóm: đăng ký các việc ở Jobs.ts với workerpool. Chạy được cả trong Web Worker (Vite
// đóng gói qua import './worker.ts?worker&url') lẫn trong worker_threads của Node (test nạp thẳng file này).
import workerpool from 'workerpool'
import { workerMethods } from './Jobs.ts'

workerpool.worker(workerMethods(workerpool.workerEmit))
