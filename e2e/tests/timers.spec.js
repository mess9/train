import { test, expect } from '@playwright/test';
import { backFixture } from '../back-fixture.js';
import { Phone, key, url } from '../lib.js';

test('таймер стартует с пресета, секундомер тикает и останавливается при сбросе', async ({ page }) => {
  await page.addInitScript(() => {
    const start = AudioBufferSourceNode.prototype.start;
    const buffers = [];
    window.stopwatchTicks = [];
    AudioBufferSourceNode.prototype.start = function (...args) {
      // Тик и так — разные записи по 0,12 с: номер записи в порядке появления
      const d = this.buffer.duration;
      if (d > 0.1 && d < 0.2) {
        if (!buffers.includes(this.buffer)) buffers.push(this.buffer);
        window.stopwatchTicks.push(buffers.indexOf(this.buffer));
      }
      return start.apply(this, args);
    };
  });
  const data = await backFixture(url(), key());
  const phone = new Phone(page);
  await phone.open();
  await phone.fill(page.getByRole('textbox').first(), data.key, 0);
  await phone.press('Подключить');
  await phone.tap(phone.button(/^E2E системная назад/));
  await phone.press('Начать тренировку');
  await phone.press('Таймер и секундомер');
  await phone.see('Секундомер');

  await page.evaluate(() => {
    const root = [...document.querySelectorAll('div')].find(node => node.shadowRoot)
      .shadowRoot.getElementById('cmp_a11y_root');
    const readings = [];
    const observer = new MutationObserver(() => readings.push(root.textContent));
    observer.observe(root, { subtree: true, childList: true, characterData: true });
    window.timerReadings = readings;
  });
  await phone.press('Старт');
  // Секундную надпись опрос экрана может проскочить (пауза у него до секунды) — ищем в записанном
  const readings = () => page.evaluate(() => window.timerReadings);
  await expect.poll(async () => (await readings()).some(text => /1:2\d/.test(text))).toBe(true);
  expect((await readings()).some(text => text.includes('1:31'))).toBe(false);
  await phone.press('Пауза');

  await phone.press('Секундомер');
  await phone.press('Старт');
  // Лист — один узел «0:02ТаймерСекундомер…»; такое же время в шапке — это время тренировки
  const sheet = page.getByText(/^\d+:\d{2}Таймер/);
  await expect(sheet).toHaveText(/^0:(0[2-9]|[1-5]\d)/);
  const ticks = () => page.evaluate(() => window.stopwatchTicks);
  await expect.poll(async () => (await ticks()).slice(0, 2)).toEqual([0, 1]);
  await phone.press('Сброс');
  await expect(sheet).toHaveText(/^0:00/);
  await expect(phone.button('Старт')).toBeVisible();
  // Сброс мог прийтись уже на третью секунду: важно, что после него щелчков нет
  const before = await ticks();
  await page.waitForTimeout(2100);
  expect(await ticks()).toEqual(before);
});

test('секундомер отмечает 15 и 30 секунд своими звуками вместо тика', async ({ page }) => {
  await page.addInitScript(() => {
    window.sounds = [];
    const start = AudioBufferSourceNode.prototype.start;
    AudioBufferSourceNode.prototype.start = function (...args) {
      // Тик — 0,12 с, зиппо — 0,35, звонок — 0,9; пустой буфер, которым страница разблокирует звук, не в счёт
      const d = this.buffer.duration;
      if (d > 0.1) window.sounds.push(d < 0.2 ? 'тик' : d < 0.5 ? 'зиппо' : d < 1 ? 'звонок' : 'другое');
      return start.apply(this, args);
    };
  });
  const data = await backFixture(url(), key());
  const phone = new Phone(page);
  await phone.open();
  await phone.fill(page.getByRole('textbox').first(), data.key, 0);
  await phone.press('Подключить');
  await phone.tap(phone.button(/^E2E системная назад/));
  await phone.press('Начать тренировку');
  await phone.press('Таймер и секундомер');
  await phone.press('Секундомер');
  await phone.press('Старт');
  await expect.poll(() => page.evaluate(() => window.sounds.includes('звонок')), { timeout: 60_000 }).toBe(true);
  const sounds = await page.evaluate(() => window.sounds);
  expect(sounds.filter(s => s !== 'тик')).toEqual(['зиппо', 'звонок']);
  // Под нагрузкой тики могут склеиться, но отметка не раньше начала и не позже своей секунды
  expect(sounds.indexOf('зиппо')).toBeGreaterThan(5);
  expect(sounds.indexOf('зиппо')).toBeLessThanOrEqual(14);
  expect(sounds.indexOf('звонок')).toBeLessThanOrEqual(29);
});

test('в конце таймера один раз звучит затвор', async ({ page }) => {
  await page.addInitScript(() => {
    const start = AudioBufferSourceNode.prototype.start;
    window.signals = [];
    AudioBufferSourceNode.prototype.start = function (...args) {
      const d = this.buffer.getChannelData(0);
      window.signals.push({ seconds: this.buffer.duration, peak: d.reduce((m, v) => Math.max(m, Math.abs(v)), 0), state: this.context.state });
      window.signalPcm = Array.from(d);
      return start.apply(this, args);
    };
  });
  const data = await backFixture(url(), key());
  const phone = new Phone(page);
  await phone.open();
  await phone.fill(page.getByRole('textbox').first(), data.key, 0);
  await phone.press('Подключить');
  await phone.tap(phone.button(/^E2E системная назад/));
  await phone.press('Начать тренировку');
  await phone.press('Таймер и секундомер');
  await phone.press('0:30');
  await phone.press('Старт');
  await phone.press('−15 с');
  expect(await page.evaluate(() => window.signals)).toEqual([]);
  await expect.poll(() => page.evaluate(() => window.signals.length), { timeout: 30_000 }).toBe(1);
  await phone.see('Заново');
  const signals = await page.evaluate(() => window.signals);
  expect(signals).toHaveLength(1);
  expect(signals[0].seconds).toBeCloseTo(1.4, 2);
  expect(signals[0].peak).toBeGreaterThan(0.5);
  expect(signals[0].state).toBe('running');
  // Запись выбирается случайно: остальные должны хотя бы лежать на сервере
  for (const clip of ['shotgun', 'carbine', 'garand', 'tick', 'tock', 'zippo', 'bell', 'sword']) {
    expect((await page.request.get(`${url()}/signal/${clip}.wav`)).headers()['content-type']).toContain('audio');
  }
});
