// Worker chạy một lượt tìm kiếm cho một cấu hình, theo ba giai đoạn:
// 1. seed: lấy mốc ban đầu từ kết quả đã lưu và từ simulated annealing;
// 2. bound: tính cận chia kho theo vùng (chỉ khi mọi amp giống nhau), có giới hạn thời gian;
// 3. search: duyệt theo phương pháp sinh.
// Dừng sớm và đánh dấu đã chứng minh khi bố cục tốt nhất chạm cận trên.
// Gửi về server các message: { type: 'progress' | 'best' | 'bound' | 'done' | 'error', ... }.
// Tạm dừng: server đặt control[0] = 1, worker đứng chờ ở lần kiểm tra kế tiếp.
import { parentPort, workerData } from 'node:worker_threads';
import { toPieces, ceilingOf, baseEnergyOf, evaluateLayout } from '../public/model.js';
import { annealLayout } from './anneal.js';
import { createSearch } from './search.js';
import { zoneSplitBound, BoundTimeout } from './zone-bound.js';

const EPS = 1e-9;
const BOUND_TIME_LIMIT_MS = 120000;
const { input, savedLayout } = workerData;
const control = new Int32Array(workerData.control);

// Trả về số mili giây đã đứng chờ, để giai đoạn có giới hạn thời gian không tính thời gian tạm dừng.
function waitIfPaused() {
  const started = Date.now();
  while (Atomics.load(control, 0) === 1) Atomics.wait(control, 0, 1, 1000);
  return Date.now() - started;
}

const pieces = toPieces(input);
const ceiling = ceilingOf(pieces);
const baseEnergy = baseEnergyOf(pieces);
const amps = pieces.filter(p => p.kind === 'amp');
let bestEnergy = -1;
let upperBound = ceiling, upperBoundSource = 'ceiling';

class ReachedBound extends Error {}

function offerBest(layout, source) {
  const evaluation = evaluateLayout(layout);
  if (evaluation.inactive > 0 || evaluation.energy <= bestEnergy + EPS) return false;
  bestEnergy = evaluation.energy;
  parentPort.postMessage({ type: 'best', energy: evaluation.energy, layout, source });
  return true;
}
function finishIfReached() {
  if (bestEnergy < upperBound - EPS) return false;
  parentPort.postMessage({ type: 'done', proven: true, provenBy: upperBoundSource, best: bestEnergy, ceiling, upperBound });
  return true;
}

try {
  // Giai đoạn 1: mốc ban đầu.
  if (savedLayout) offerBest(savedLayout, 'saved');
  parentPort.postMessage({ type: 'progress', phase: 'seed', run: 0, runs: 8, best: bestEnergy, ceiling, baseEnergy });
  const seeded = annealLayout(pieces, {
    restarts: 8,
    iterations: 1000000,
    onRun(run, runs) {
      parentPort.postMessage({ type: 'progress', phase: 'seed', run, runs, best: bestEnergy, ceiling, baseEnergy });
      waitIfPaused();
    },
  });
  offerBest(seeded, 'anneal');

  if (!finishIfReached()) {
    // Giai đoạn 2: cận chia kho theo vùng.
    if (amps.length && amps.every(a => a.id === amps[0].id && a.level === amps[0].level)) {
      parentPort.postMessage({ type: 'progress', phase: 'bound', best: bestEnergy, ceiling, baseEnergy });
      let deadline = Date.now() + BOUND_TIME_LIMIT_MS;
      try {
        const covered = Math.round((bestEnergy - baseEnergy) / (amps[0].value - 1));
        const result = zoneSplitBound(pieces, covered, {
          isExpired: () => Date.now() > deadline,
          onTick: () => { deadline += waitIfPaused(); },
        });
        if (result && result.upperBound < upperBound) {
          upperBound = result.upperBound;
          upperBoundSource = 'zone-split';
        }
        parentPort.postMessage({ type: 'bound', upperBound, source: upperBoundSource });
      } catch (error) {
        if (!(error instanceof BoundTimeout)) throw error;
        parentPort.postMessage({ type: 'bound', upperBound, source: upperBoundSource, timedOut: true });
      }
    }

    if (!finishIfReached()) {
      // Giai đoạn 3: duyệt theo phương pháp sinh.
      let lastPost = 0, lastNodes = 0;
      const search = createSearch(pieces, {
        bestEnergy,
        upperBound,
        onBest({ layout }) {
          offerBest(layout, 'search');
          if (bestEnergy >= upperBound - EPS) throw new ReachedBound();
        },
        onTick(progress) {
          const now = Date.now();
          if (now - lastPost >= 300) {
            const rate = lastPost ? (progress.nodes - lastNodes) / ((now - lastPost) / 1000) : 0;
            parentPort.postMessage({ type: 'progress', phase: 'search', ...progress, best: bestEnergy, baseEnergy, upperBound, rate });
            lastPost = now; lastNodes = progress.nodes;
          }
          waitIfPaused();
        },
      });
      try {
        const result = search.run();
        parentPort.postMessage({ type: 'progress', phase: 'search', ...result, best: bestEnergy, baseEnergy, upperBound, rate: 0 });
        if (!finishIfReached()) {
          parentPort.postMessage({ type: 'done', proven: true, provenBy: 'exhaustive', best: bestEnergy, ceiling, upperBound });
        }
      } catch (error) {
        if (!(error instanceof ReachedBound)) throw error;
        finishIfReached();
      }
    }
  }
} catch (error) {
  parentPort.postMessage({ type: 'error', message: String(error?.stack || error) });
}
