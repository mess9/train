import { test, expect } from '@playwright/test';
import { randomUUID } from 'node:crypto';
import { Phone, key, url } from '../lib.js';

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
    await phone.see('1+1 на сторону');
    await phone.press('Тяжелее');
    await phone.see('1+1+1 на сторону');
    await phone.press('Легче');
    await phone.see('1+1 на сторону');
    // Сравниваем только рисунок, пока гриф открыт и после затяжки.
    const button = await phone.button('Тяжелее').boundingBox();
    const clip = { x: 20, y: button.y - 182, width: page.viewportSize().width - 40, height: 156 };
    await page.waitForTimeout(370);
    const open = await page.screenshot({ clip });
    await page.waitForTimeout(1900);
    const closed = await page.screenshot({ clip, path: info.outputPath(handle + '.png') });
    expect(open.equals(closed)).toBe(false);
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await phone.press('Тяжелее');
    await phone.press('Легче');
    await phone.see('1+1 на сторону');
    await expect.poll(async () => (await page.screenshot({ clip })).equals(closed)).toBe(true);
    await page.emulateMedia({ reducedMotion: 'no-preference' });
  }
});
