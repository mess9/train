import { test, expect } from '@playwright/test';
import { randomUUID } from 'node:crypto';
import { Phone, key, today, url } from '../lib.js';

test('смена блинов и возврат замков на обоих грифах', async ({ page, request }, info) => {
  const created = await request.post(`${url()}/api/admin/users`, {
    headers: { 'X-Api-Key': key() }, data: { email: `gear-${randomUUID()}@e2e.local` },
  });
  expect(created.ok()).toBeTruthy();
  const ownKey = (await created.json()).key.key;
  const gear = {
    handles: ['пластик', 'металл'].map(material => ({
      name: material, material, weight: 2, count: 2, sleeveMm: 100, quick: material === 'металл',
    })),
    plates: [{ label: '1', weight: 1, thicknessMm: 20, count: 8 }],
  };
  const saved = await request.put(`${url()}/api/profile`, { headers: { 'X-Api-Key': ownKey }, data: { gear } });
  expect(saved.ok(), await saved.text()).toBeTruthy();
  const phone = new Phone(page);
  await phone.open();
  await phone.fill(page.getByRole('textbox').first(), ownKey, 0);
  await phone.press('Подключить');
  await phone.press('Гантельбилдер');
  for (const handle of ['Пластик', 'Металл']) {
    await phone.press(handle);
    await expect(page.getByLabel('На каждую сторону: 1+1', { exact: true })).toBeVisible();
    await phone.press('Тяжелее');
    await expect(page.getByLabel('На каждую сторону: 1+1+1', { exact: true })).toBeVisible();
    await phone.press('Легче');
    await expect(page.getByLabel('На каждую сторону: 1+1', { exact: true })).toBeVisible();
    // Сравниваем только рисунок, пока гриф открыт и после затяжки.
    const button = await phone.button('Тяжелее').boundingBox();
    const clip = { x: 20, y: button.y - 191, width: page.viewportSize().width - 40, height: 156 };
    await page.waitForTimeout(370);
    const open = await page.screenshot({ clip });
    await page.waitForTimeout(1900);
    const closed = await page.screenshot({ clip, path: info.outputPath(handle + '.png') });
    expect(open.equals(closed)).toBe(false);
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await phone.press('Тяжелее');
    await phone.press('Легче');
    await expect(page.getByLabel('На каждую сторону: 1+1', { exact: true })).toBeVisible();
    await expect.poll(async () => (await page.screenshot({ clip })).equals(closed)).toBe(true);
    await page.emulateMedia({ reducedMotion: 'no-preference' });
  }
});

test('груз: рисунок набора, только собираемые веса, рядом с гантелями — из остатка', async ({ page, request }, info) => {
  const created = await request.post(`${url()}/api/admin/users`, {
    headers: { 'X-Api-Key': key() }, data: { email: `load-${randomUUID()}@e2e.local` },
  });
  expect(created.ok()).toBeTruthy();
  const ownKey = (await created.json()).key.key;
  const gear = {
    handles: [
      { name: 'пластиковый гриф', material: 'пластик', weight: 0.35, count: 2, sleeveMm: 154, lengthMm: 465 },
      { name: 'металлический гриф', material: 'металл', weight: 1.55, count: 2, sleeveMm: 112, lengthMm: 390, quick: true },
    ],
    plates: [
      { label: '5', material: 'металл', weight: 5, thicknessMm: 32, count: 2 },
      { label: '2,5', material: 'пластик', weight: 2.35, thicknessMm: 37, count: 4 },
      { label: '2', material: 'пластик', weight: 1.95, thicknessMm: 36, count: 4 },
      { label: '1,25', material: 'пластик', weight: 1.15, thicknessMm: 28, count: 4 },
      { label: '1,25', material: 'металл', weight: 1.25, thicknessMm: 20, count: 4 },
    ],
    loose: [{ name: 'бутылка 1,5 л', weight: 1.5, count: 2 }, { name: 'гирька', weight: 3, count: 1 }],
  };
  const saved = await request.put(`${url()}/api/profile`, { headers: { 'X-Api-Key': ownKey }, data: { gear } });
  expect(saved.ok(), await saved.text()).toBeTruthy();
  const send = async (method, path, data) => {
    const r = await request.fetch(`${url()}/api${path}`, { method, headers: { 'X-Api-Key': ownKey }, data });
    expect(r.ok(), await r.text()).toBeTruthy();
    return r.json();
  };
  const pull = await send('POST', '/exercises', { nameRu: 'Подтягивания с рюкзаком', recordType: 'REPS' });
  await send('PUT', `/plans/${randomUUID()}`, { date: today(), title: 'E2E рюкзак', body: { blocks: [
    { role: 'MAIN', items: [{ exerciseId: pull.id, sets: [{ extraWeight: 8.5, repsMax: 5 }, { extraWeight: 6, repsMax: 5 }] }] },
  ] } });
  const phone = new Phone(page);
  await phone.open();
  await phone.fill(page.getByRole('textbox').first(), ownKey, 0);
  await phone.press('Подключить');
  await phone.press('Гантельбилдер');
  await page.waitForTimeout(1500);
  await page.screenshot({ path: info.outputPath('dumbbell.png') });

  await phone.press('Только груз');
  // Пустого груза нет: сразу 5 кг, одним блином
  await expect(page.getByLabel('1× блин 5 металл', { exact: true })).toBeVisible();
  await page.screenshot({ path: info.outputPath('load-5.png') });
  const slider = await page.getByLabel('Вес груза').boundingBox();
  // Набор в один и в два ряда — ползунок стоит на месте
  const at = (part) => phone.tapAt(slider.x + 16 + (slider.width - 32) * part, slider.y + 18);
  for (const [part, name] of [[0.12, 'light'], [0.45, 'half'], [1, 'all']]) {
    await at(part);
    await page.waitForTimeout(400);
    await page.screenshot({ path: info.outputPath(`load-${name}.png`) });
    if (part < 0.5) expect((await page.getByLabel('Вес груза').boundingBox()).y).toBeCloseTo(slider.y, 0);
  }
  // Всё железо, бутылки и гирька — и ни штукой больше
  for (const all of ['2× блин 5 металл', '4× блин 1,25 пластик', '4× блин 1,25 металл', '2× металлический гриф', '2× бутылка 1,5 л', '1× гирька'])
    await expect(page.getByLabel(all, { exact: true })).toBeAttached();

  await phone.press('Гантели');
  await phone.press('Пара');
  await phone.reveal(page.getByLabel('Груз тяжелее'));
  const small = await phone.reveal(page.getByLabel('Вес груза'));
  await phone.tapAt(small.x + 16 + (small.width - 32) * 0.4, small.y + 18);
  await phone.reveal(phone.text('Оборудование'));
  await page.screenshot({ path: info.outputPath('with-dumbbells.png') });

  // В плане груз — тем же рисунком
  await phone.reveal(phone.button('Назад'));
  await phone.press('Назад');
  await phone.tap(phone.button(/^E2E рюкзак/));
  await phone.see('Груз 8,5 кг');
  await phone.see('Груз 6 кг');
  await page.screenshot({ path: info.outputPath('plan-load.png') });
});
