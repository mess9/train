import { test, expect } from '@playwright/test';
import { backFixture } from '../back-fixture.js';
import { Phone, key, url } from '../lib.js';

test('таймер стартует с пресета, секундомер тикает и останавливается при сбросе', async ({ page }) => {
  await page.addInitScript(() => {
    const start = OscillatorNode.prototype.start;
    window.stopwatchPitches = [];
    OscillatorNode.prototype.start = function (...args) {
      if ([1100, 1600].includes(this.frequency.value)) window.stopwatchPitches.push(this.frequency.value);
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
    window.readTimer = () => { observer.disconnect(); return readings; };
  });
  await phone.press('Старт');
  await phone.see('1:29');
  const readings = await page.evaluate(() => window.readTimer());
  expect(readings.some(text => text.includes('1:31'))).toBe(false);
  await phone.press('Пауза');

  await phone.press('Секундомер');
  await phone.press('Старт');
  await phone.see('0:02');
  const pitches = () => page.evaluate(() => window.stopwatchPitches);
  await expect.poll(async () => (await pitches()).slice(0, 2)).toEqual([1100, 1600]);
  await phone.press('Сброс');
  await phone.see('0:00');
  await expect(phone.button('Старт')).toBeVisible();
  // Сброс мог прийтись уже на третью секунду: важно, что после него щелчков нет
  const before = await pitches();
  await page.waitForTimeout(2100);
  expect(await pitches()).toEqual(before);
});

test('секундомер звенит на 15-й секунде вместо тика', async ({ page }) => {
  await page.addInitScript(() => {
    window.sounds = [];
    for (const [type, name] of [[OscillatorNode, 'тик'], [AudioBufferSourceNode, 'звон']]) {
      const start = type.prototype.start;
      type.prototype.start = function (...args) {
        // Тик — 25 мс, звон — полсекунды; пустой буфер, которым страница разблокирует звук, не в счёт
        if (name === 'тик' ? [1100, 1600].includes(this.frequency.value) : this.buffer.duration > 0.1) window.sounds.push(name);
        return start.apply(this, args);
      };
    }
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
  await expect.poll(() => page.evaluate(() => window.sounds.filter(s => s === 'тик').length), { timeout: 40_000 }).toBeGreaterThanOrEqual(15);
  const sounds = await page.evaluate(() => window.sounds);
  expect(sounds.filter(s => s === 'звон')).toHaveLength(1);
  // Под нагрузкой тики могут склеиться, но звон не раньше начала и не после 15-го
  expect(sounds.indexOf('звон')).toBeGreaterThan(5);
  expect(sounds.indexOf('звон')).toBeLessThanOrEqual(14);
});

test('в конце таймера один раз звучит звон', async ({ page }) => {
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
  expect(signals[0].seconds).toBeCloseTo(0.5, 2);
  expect(signals[0].peak).toBeCloseTo(0.95, 2);
  expect(signals[0].state).toBe('running');
});
