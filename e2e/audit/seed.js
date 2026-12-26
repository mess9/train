import { randomUUID as id } from 'node:crypto';
import { testPng } from '../back-fixture.js';
import { today } from '../lib.js';

// Все данные создаются в одноразовом Postgres. Никаких пользовательских профилей.
export async function seed(mode) {
  const base = process.env.E2E_URL + '/api';
  let key = process.env.E2E_KEY;
  async function send(path, data, method = 'PUT') {
    const binary = Buffer.isBuffer(data);
    const r = await fetch(base + path, { method, headers: {
      'X-Api-Key': key, 'Content-Type': binary ? 'image/png' : 'application/json',
    }, body: binary ? data : JSON.stringify(data) });
    if (!r.ok) throw new Error(path + ' ' + r.status + ' ' + await r.text());
    return r.status === 204 ? null : r.json();
  }
  key = (await send('/admin/users', { email: id() + '@e2e.local' }, 'POST')).key.key;
  if (mode === 'empty') return key;
  if (mode === 'gear') {
    await send('/profile', { gear: {
      handles: ['пластик','металл'].map(material => ({ name: material, material, weight: 2, sleeveMm: 110, count: 2, quick: material === 'металл' })),
      plates: [1, 2, 2.5].map(weight => ({ label: String(weight), weight, thicknessMm: 21, count: 8 })),
    } });
    return key;
  }
  const bench = await send('/exercises', { nameRu: 'Жим гантелей', recordType: 'WEIGHT_REPS', musclesPrimary: ['pectorals'], implements: 2 }, 'POST');
  const row = await send('/exercises', { nameRu: 'Тяга в наклоне', recordType: 'WEIGHT_REPS', musclesPrimary: ['lats'] }, 'POST');
  const put = (path, data) => send(path + '/' + data.id, { data, baseRev: 0, opId: id() });
  const ago = days => new Date(Date.now() - days * 86400000).toISOString();
  if (mode === 'history') {
    for (let i = 100; i > 0; --i) {
      const workoutId = id(), blockId = id(), itemId = id(), finishedAt = ago(i);
      const meta = { exerciseId: bench.id, recordType: 'WEIGHT_REPS', perSide: false };
      await put('/workouts', { id: workoutId, startedAt: ago(i + 0.025), finishedAt,
        layout: { blocks: [{ id: blockId, role: 'MAIN', items: [{ id: itemId, ...meta, sets: [] }] }] } });
      await put('/workouts/' + workoutId + '/sets', { id: id(), workoutId, blockId, itemId, ...meta, setNo: 1,
        done: true, doneAt: finishedAt, weight: 14 - Math.floor(i / 20), reps: 8 + i % 5, rating: ['NORMAL','EASY','HARD'][i%3] });
      if (i % 5 === 0) await put('/measurements', { id: id(), type: 'weight', value: 75 + i / 50, unit: 'kg', measuredAt: finishedAt });
    }
    for (const days of [3, 36]) await send('/photos/' + id() + '?takenAt=' + encodeURIComponent(ago(days)) + '&pose=front', testPng());
  }
  const item = (ex, n, restSec) => ({ exerciseId: ex.id, restSec, sets: Array.from({ length:n }, () => ({ weight:12, repsMax:10 })) });
  const items = mode === 'long' ? [item(bench, 50)] : [item(bench, 3, 60), item(row, 3)];
  await send('/plans/' + id(), { date: today(), title: 'Верх тела', body: { blocks: [{ role: 'MAIN', items }] } });
  return key;
}
