// Настройки: ключ под раскрытием; экономия батареи — экран, анимации, вибрация.
import { test, expect } from '@playwright/test';
import { randomUUID } from 'node:crypto';
import { Phone, key, url } from '../lib.js';

test('настройки: ключ спрятан, экран и анимации выключаются и помнятся', async ({ page, request }, info) => {
  const created = await request.post(`${url()}/api/admin/users`, {
    headers: { 'X-Api-Key': key() }, data: { email: `settings-${randomUUID()}@e2e.local` },
  });
  expect(created.ok()).toBeTruthy();
  const ownKey = (await created.json()).key.key;
  // Headless сам держит экран как хочет — считаем, что просит приложение
  await page.addInitScript(() => {
    window.held = 0;
    Object.defineProperty(navigator, 'wakeLock', { configurable: true, value: { request: async () => {
      window.held++;
      const lock = new EventTarget();
      lock.release = async () => { window.held--; lock.dispatchEvent(new Event('release')); };
      return lock;
    } } });
  });
  const held = () => page.evaluate(() => window.held);
  const stored = (name) => page.evaluate((k) => localStorage.getItem(k), name);
  const shot = (name) => page.screenshot({ path: info.outputPath(`${name}.png`) });
  const phone = new Phone(page);
  await phone.open();
  await phone.fill(page.getByRole('textbox').first(), ownKey, 0);
  await phone.press('Подключить');

  // Таймер с главной держит экран
  await phone.press('Таймер и секундомер');
  await phone.press('Старт');
  await expect.poll(held).toBe(1);
  await phone.tapAt(100, 60);

  await phone.press('Настройки');
  await phone.see('Экономия батареи');
  await page.waitForTimeout(400);
  await shot('settings');
  await expect(page.getByRole('textbox')).toHaveCount(0);

  // Выключили посреди таймера — экран отпущен сразу, включили — снова держит
  const screen = phone.button(/^Не гасить экран/);
  await phone.tap(screen);
  await expect.poll(held).toBe(0);
  await phone.see('Экран гаснет сам');
  await phone.tap(screen);
  await expect.poll(held).toBe(1);
  await phone.tap(screen);
  await expect.poll(held).toBe(0);
  await phone.tap(phone.button(/^Анимации/));
  await phone.tap(phone.button(/^Вибрация в конце отдыха/));
  await page.waitForTimeout(400);
  await shot('battery');
  const profile = async () => (await (await request.get(`${url()}/api/profile`, { headers: { 'X-Api-Key': ownKey } })).json()).vibration;
  await expect.poll(profile).toBe(true);

  await phone.press('Ключ');
  await phone.reveal(phone.button(/^Пауза отправки/));
  await expect(page.getByRole('textbox')).toHaveCount(1);
  await page.waitForTimeout(400);
  await shot('key');
  await phone.press('Ключ');
  await expect(page.getByRole('textbox')).toHaveCount(0);

  // После перезапуска — так же: таймер идёт, а экран не держим
  await page.reload();
  await phone.press('Таймер и секундомер');
  expect(await stored('screen')).toBe('off');
  expect(await stored('motion')).toBe('off');
  expect(await held()).toBe(0);
  // Без анимаций секундомер всё равно идёт
  await phone.press('Секундомер');
  await phone.press('Старт');
  await phone.see(/0:0[2-9]/);
  await shot('stopwatch');
  await phone.press('Стоп');
  await phone.press('Сброс');
  await phone.see('0:00');
});
