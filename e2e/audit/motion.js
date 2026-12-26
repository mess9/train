import { writeFileSync } from 'node:fs';
import { join } from 'node:path';

// Запись отдельно от профилирования. Сохраняем реальные интервалы захвата Chromium.
export async function clip(page, output, id, title, locator, duration) {
  const session = await page.context().newCDPSession(page);
  const frames = [];
  const box = await locator.boundingBox();
  session.on('Page.screencastFrame', ({ data, metadata, sessionId }) => {
    session.send('Page.screencastFrameAck', { sessionId }).catch(() => {});
    frames.push({ data, t: metadata.timestamp });
  });
  await session.send('Page.startScreencast', { format:'jpeg', quality:89, maxWidth:page.viewportSize().width });
  await page.waitForTimeout(200);
  const start = await page.evaluate(() => Date.now());
  await page.mouse.click(box.x + box.width/2, box.y + box.height/2);
  await page.waitForTimeout(duration);
  await session.send('Page.stopScreencast');
  await session.detach();
  if (frames.length < 3) throw Error('Недостаточно кадров ' + title);
  return { id, title, duration, frames:frames.map(({ data, t }, i) => {
    const file = id + '-' + i + '.jpg';
    writeFileSync(join(output, file), Buffer.from(data, 'base64'));
    return { file, ms:Math.round(t*1000-start) };
  }) };
}
