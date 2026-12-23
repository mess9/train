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
