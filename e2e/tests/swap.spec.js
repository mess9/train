// Перестановка между упражнениями: плашка в отдыхе, гантельбилдер «сейчас → надо», «Завершить» в конце списка.
import { test, expect } from '@playwright/test';
import { randomUUID } from 'node:crypto';
import { Phone, key, today, url } from '../lib.js';

test('плашка перестановки: собрать, прокрутить, смахнуть; таймер с главной', async ({ page, request }, info) => {
  const created = await request.post(`${url()}/api/admin/users`, {
    headers: { 'X-Api-Key': key() }, data: { email: `swap-${randomUUID()}@e2e.local` },
  });
  expect(created.ok()).toBeTruthy();
  const ownKey = (await created.json()).key.key;
  const send = async (method, path, data) => {
    const r = await request.fetch(`${url()}/api${path}`, { method, headers: { 'X-Api-Key': ownKey }, data });
    expect(r.ok(), await r.text()).toBeTruthy();
    return r.json();
  };
  // Блинов по 5 — четыре: на 29 кг нужны и те, что на второй гантели
  await send('PUT', '/profile', { gear: {
    handles: [{ name: 'металлический гриф', material: 'металл', weight: 1.55, count: 2, sleeveMm: 112, quick: true }],
    plates: [
      { label: '5', material: 'металл', weight: 5, thicknessMm: 32, count: 4 },
      { label: '2,5', material: 'металл', weight: 2.5, thicknessMm: 25, count: 4 },
      { label: '2', material: 'пластик', weight: 1.95, thicknessMm: 36, count: 4 },
      { label: '1,25', material: 'металл', weight: 1.25, thicknessMm: 20, count: 4 },
    ],
  } });
  const squat = await send('POST', '/exercises', { nameRu: 'Присед с парой', recordType: 'WEIGHT_REPS', implements: 2 });
  const bridge = await send('POST', '/exercises', { nameRu: 'Мост с гантелью', recordType: 'REPS' });
  const cool = await send('POST', '/exercises', { nameRu: 'Растяжка', recordType: 'TIME' });
  await send('PUT', `/plans/${randomUUID()}`, { date: today(), title: 'E2E перестановка', body: { blocks: [
    { role: 'WARMUP', items: [{ exerciseId: cool.id, sets: [{ seconds: 30 }] }] },
    { role: 'MAIN', items: [{ exerciseId: squat.id, restSec: 300, sets: [{ weight: 18, repsMax: 10 }] }] },
    { role: 'MAIN', items: [{ exerciseId: bridge.id, restSec: 60, sets: [{ extraWeight: 29, repsMax: 10 }, { extraWeight: 29, repsMax: 10 }] }] },
    { role: 'COOLDOWN', items: [{ exerciseId: cool.id, sets: [{ seconds: 30 }] }] },
  ] } });

  const shot = (name) => page.screenshot({ path: info.outputPath(`${name}.png`) });
  const phone = new Phone(page);
  await phone.open();
  await phone.fill(page.getByRole('textbox').first(), ownKey, 0);
  await phone.press('Подключить');

  // Таймер — и без тренировки
  await phone.press('Таймер и секундомер');
  await phone.see('Секундомер');
  await shot('home-timer');
  await phone.tapAt(100, 60);
  await expect(page.getByText('Секундомер')).toHaveCount(0);
  await shot('home');

  await phone.tap(phone.button(/^E2E перестановка/));
  await shot('plan');
  await phone.press('Начать тренировку');
  await phone.rate('Присед с парой', 'Норм');
  await phone.see('Собери для «Мост с гантелью · 1-й проход»');
  await expect(phone.text('29 кг')).toBeVisible();
  await shot('swap');

  // «Собрать» — полный гантельбилдер на этом весе: надеть на то, что на грифе, а не разобрать всё
  await phone.press('Собрать');
  await phone.see('Сейчас на грифе: 18 кг');
  await expect(page.getByLabel('Надеть на каждую сторону: 5+2,5', { exact: true })).toBeAttached();
  await phone.see('Взять 5 ×2 — с другой гантели, 18 кг');
  await shot('builder');
  await phone.press('Назад');

  // Плашка не держит список: до «Завершить» в самом низу можно домотать
  await expect(phone.text('29 кг')).toBeVisible();
  const finish = await phone.reveal(phone.button('Завершить'));
  const swap = await phone.text('29 кг').boundingBox();
  expect(finish.y + finish.height).toBeLessThan(swap.y);
  await shot('bottom');

  // Смахнуть вниз — плашки нет, отдых идёт
  const x = swap.x + swap.width / 2;
  await page.mouse.move(x, swap.y + 4);
  await page.mouse.down();
  for (let i = 1; i <= 8; i++) await page.mouse.move(x, swap.y + 4 + i * 10);
  await page.mouse.up();
  await expect(phone.text('29 кг')).toHaveCount(0);
  await expect(phone.button('+15')).toBeVisible();
});
