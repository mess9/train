import { test, expect } from '@playwright/test';
import { Phone, key, url } from '../lib.js';
import { backFixture } from '../back-fixture.js';

test('история: комментарий и правка подхода видны на сервере', async ({ page, request }) => {
  const data = await backFixture(url(), key());
  const headers = { 'X-Api-Key': data.key };
  const phone = new Phone(page);
  await phone.open();
  await phone.fill(page.getByRole('textbox').first(), data.key, 0);
  await phone.press('Подключить');
  await phone.tap(phone.button(/^E2E системная назад/));
  await phone.press('Начать тренировку');
  await phone.rate('Жим для назад', 'Норм');
  await phone.tap(phone.button('Завершить').first());
  await phone.see('Завершить тренировку?');
  await phone.press('Завершить');
  await phone.see('Тренировка завершена');
  await phone.press('Готово');
  const workouts = async () => (await request.get(url() + '/api/workouts', { headers })).json();
  await expect.poll(async () => !!(await workouts())[0]?.finishedAt).toBe(true);
  const id = (await workouts())[0].id;
  const detail = async () => (await request.get(url() + '/api/workouts/' + id, { headers })).json();
  await phone.press('История');
  await phone.tap(phone.button(/E2E системная назад/));
  await phone.press('Изменить');
  await phone.fill(page.getByRole('textbox').first(), 'Проверка', 0);
  await phone.press('Сохранить комментарий');
  await expect.poll(async () => (await detail()).workout.comment).toBe('Проверка');
  await phone.gone('Изменить тренировку');
  await phone.press('Изменить');
  await phone.press(/^Жим для назад · №1/);
  await phone.fill(page.getByRole('textbox').first(), '12');
  await phone.press('Сохранить подход');
  await expect.poll(async () => (await detail()).sets.filter(s => s.done).map(s => s.weight)).toEqual([12]);
  expect((await detail()).workout.comment).toBe('Проверка');
});

test('повреждённая сессия остаётся на диске', async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem('session', '{broken'));
  const phone = new Phone(page);
  await phone.open();
  await phone.see('Не удалось прочитать тренировку');
  expect(await page.evaluate(() => localStorage.session)).toBe('{broken');
});

test('переполнение кэша видно, сессия записана', async ({ page }) => {
  await page.addInitScript(() => {
    const write = Storage.prototype.setItem;
    Storage.prototype.setItem = function (k, value) {
      if (k === 'cache') throw new DOMException('full', 'QuotaExceededError');
      write.call(this, k, value);
    };
  });
  const phone = new Phone(page);
  await phone.open();
  await phone.fill(page.getByRole('textbox').first(), key(), 0);
  await phone.press('Подключить');
  await phone.see('Хранилище заполнено');
  expect(await page.evaluate(() => !!JSON.parse(localStorage.session).userId)).toBe(true);
});

test('внешний доступ к метрикам закрыт по умолчанию', async ({ request }) => {
  expect([401, 403]).toContain((await request.get(url() + '/q/metrics')).status());
});
