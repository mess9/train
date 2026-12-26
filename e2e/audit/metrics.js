// rAF измеряет доступность потока страницы. Скриншоты и запись видео в окно замера не входят.
export async function meter(page, results) {
  const session = await page.context().newCDPSession(page);
  await session.send('Performance.enable');
  const read = async () => Object.fromEntries((await session.send('Performance.getMetrics')).metrics.map(x => [x.name, x.value]));
  return async function measure(name, action) {
    const start = await read();
    await page.evaluate(() => {
      const times = window.auditTimes = [];
      requestAnimationFrame(function frame(t) {
        if (window.auditTimes === times) { times.push(t); requestAnimationFrame(frame); }
      });
    });
    await action();
    const times = await page.evaluate(() => {
      const a = window.auditTimes;
      delete window.auditTimes;
      return a;
    });
    const end = await read();
    const dt = times.slice(1).map((t,i) => Math.round((t-times[i])*10)/10).sort((a,b) => a-b);
    if (dt.length < 10) throw Error('Слишком короткий замер: ' + name);
    const seconds = end.Timestamp - start.Timestamp;
    const pct = p => dt[Math.ceil(p * dt.length)-1];
    const row = { name, seconds, frames: dt.length, median:pct(.5), p95:pct(.95), max:pct(1),
      slow:dt.filter(t=>t>33.4).length, busy:100*(end.TaskDuration-start.TaskDuration)/seconds,
      heap:end.JSHeapUsedSize/1048576, delta:(end.JSHeapUsedSize-start.JSHeapUsedSize)/1048576, intervals:dt };
    results.push(row);
    console.log(name, 'p95', row.p95.toFixed(1), 'мс, поток', row.busy.toFixed(1)+'%');
  };
}
