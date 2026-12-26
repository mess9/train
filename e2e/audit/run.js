import { clip } from './motion.js';
import { chromium, devices } from '@playwright/test';
import { mkdirSync, readFileSync, writeFileSync, existsSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { meter } from './metrics.js';

const root = fileURLToPath(new URL('../../', import.meta.url));
const motion = process.argv[2] === '--motion';
const [name = new Date().toISOString().replace(/[:.]/g,'-'), source = root] = process.argv.slice(motion ? 3 : 2);
if (!/^[\w-]+$/.test(name)) throw Error('Имя прогона: латиница, цифры, - и _');
const output = join(root,'e2e/scratch/gallery',name);
const previous = motion && JSON.parse(readFileSync(join(output,'data.json'),'utf8'));
if (!motion && existsSync(output)) throw Error('Прогон уже существует: ' + output);
const scenarios = motion ? ['gear','circuit'] : (process.env.SCENES || 'empty,gear,history,circuit,long').split(',');
if (scenarios.some(s=>!['empty','gear','history','circuit','long','probe'].includes(s)) ||
    new Set(scenarios).size !== scenarios.length) throw Error('Проверь SCENES');
const widths = motion ? previous.widths : (process.env.WIDTHS || '390,320,430').split(',').map(Number);
const seconds = Number(process.env.SESSION_SECONDS || 60);
if (widths.some(w=>!Number.isInteger(w)||w<280||w>1200) || !Number.isFinite(seconds) || seconds<2) throw Error('Проверь WIDTHS и SESSION_SECONDS');
mkdirSync(output,{recursive:true});
delete process.env.E2E_URL;
process.env.TRAIN_UI_AUDIT='1';
process.env.TRAIN_AUDIT_ROOT=resolve(source);
process.env.E2E_PORT=process.env.AUDIT_PORT || '7475';
const {default:setup, teardown} = await import('../stand.js');
const {seed}=await import('./seed.js');
const {Phone}=await import('../lib.js');
const reducedMotion=motion ? previous.reducedMotion || 'no-preference' :
  process.env.REDUCED_MOTION==='1'?'reduce':'no-preference';
const run = {name,widths,reducedMotion,started:new Date().toISOString(),shots:[],metrics:[],errors:[]};
const clips=[];
const save = () => !motion && writeFileSync(join(output,'data.json'),JSON.stringify(run,null,2));
let browser;
try {
  await setup();
  browser=await chromium.launch();
  run.browser=browser.version();
  for (const mode of scenarios) {
    console.log('Сценарий',mode);
    const context=await browser.newContext({...devices['Pixel 7'], reducedMotion, viewport:{width:widths[0],height:844},deviceScaleFactor:2,locale:'ru-RU'});
    const page=await context.newPage(), phone=new Phone(page);
    page.setDefaultTimeout(8000);
    page.on('pageerror',e=>run.errors.push(mode+' · '+e.message.slice(0,300)));
    try {
      const key=await seed(mode);
      await phone.open();
      await phone.fill(page.getByRole('textbox').first(),key,0);
      await phone.press('Подключить');
      await phone.see('Сегодня');
      run.bundle=await page.evaluate(()=>window.bridge.build);
      const wait=ms=>page.waitForTimeout(ms);
      if (motion) {
        if (previous.bundle!==run.bundle || previous.browser!==run.browser) throw Error('Сборка или браузер изменились');
        if (mode==='gear') {
          await phone.press('Гантельбилдер');
          await phone.reveal(phone.button('Тяжелее'));
          await wait(1900);
          clips.push(await clip(page,output,'swap','Смена веса',phone.button('Тяжелее'),2500));
        } else {
          await phone.press(/^Верх тела/);
          await phone.press('Начать тренировку');
          await phone.reveal(phone.button('Норм').first());
          clips.push(await clip(page,output,'rate','Оценка и таймер',phone.button('Норм').first(),1200));
          await phone.rate('Тяга в наклоне','Тяжело');
          await phone.press('Скрыть');
          await phone.tap(phone.button('Завершить').first());
          await phone.see('Завершить тренировку?');
          await phone.reveal(phone.button('Завершить').last());
          clips.push(await clip(page,output,'finish','Итоги тренировки',phone.button('Завершить').last(),2400));
          await phone.see('Тренировка завершена');
        }
        continue;
      }
      const measure=await meter(page,run.metrics);
      const back=async()=>{ await page.evaluate(()=>history.back()); await wait(350); };
      const scroll=async dy=>{await page.mouse.move(175,400); await page.mouse.wheel(0,dy); await wait(330);};
      async function capture(id,title) {
        for (const width of widths) {
          await page.setViewportSize({width,height:844});
          await wait(330);
          const file=mode+'-'+id+'-'+width+'.png';
          await page.screenshot({path:join(output,file),scale:'css'});
          run.shots.push({id:mode+'-'+id,title,width,file});
        }
        await page.setViewportSize({width:widths[0],height:844});
        await wait(300);
        save();
      }
      async function show(locator,top=95) {
        const b=await phone.reveal(locator);
        await scroll(b.y-top);
      }
      if (mode==='probe') {
        await phone.press(/^Верх тела/);
        await phone.press('Начать тренировку');
        await phone.reveal(phone.button('Меню: Жим гантелей'));
        await wait(1000);
        for(let i=1;i<=3;i++)await measure('Тренировка · покой · '+i,()=>wait(5000));
        await capture('idle','Покой');
        await phone.rate('Жим гантелей','Норм');
        await phone.press('+15');
        await wait(1200);
        for(let i=1;i<=3;i++)await measure('Отдых · отсчёт · '+i,()=>wait(5000));
        await capture('rest','Отсчёт');
        await phone.rate('Тяга в наклоне','Тяжело');
        await phone.reveal(phone.button('Скрыть'));
        await wait(1200);
        for(let i=1;i<=3;i++)await measure('Отдых · без лимита · '+i,()=>wait(5000));
        await capture('open','Без лимита');
      } else if (mode==='empty') {
        await phone.see('На сегодня плана нет');
        await capture('home','Главная · без плана');
        await phone.press('История');
        await capture('history','История · нет тренировок');
      } else if (mode==='gear') {
        await phone.press('Гантельбилдер');
        await phone.reveal(phone.button('Тяжелее'));
        await capture('plastic','Гантели · барашки');
        const plus=await phone.reveal(phone.button('Тяжелее')), minus=await phone.reveal(phone.button('Легче'));
        const click=b=>page.mouse.click(b.x+b.width/2,b.y+b.height/2);
        await measure('Смена веса и затяжка',async()=>{
          for(let i=0;i<14;i++){await click(i%2?minus:plus);await wait(105);}
          await wait(2200);
        });
        await phone.press('Металл');
        await phone.press('Пара');
        await wait(2150);
        await capture('pair','Гантели · пара с гайками Вейдера');
        for(const width of widths){
          await page.setViewportSize({width,height:844}); await wait(350);
          await phone.press('Тяжелее'); await wait(280);
          const file='gear-swap-'+width+'.png';
          await page.screenshot({path:join(output,file),scale:'css'});
          run.shots.push({id:'gear-swap',title:'Гантели · смена блинов',width,file});
          await phone.press('Легче'); await wait(2150);
        }
      } else if (mode==='history') {
        await phone.press('История');
        await wait(850);
        await capture('list','История · тренировки');
        await back();
        await phone.press('Замеры');
        await phone.see('Нагрузка по мышцам');
        await capture('stats','Замеры · сводка');
        await show(phone.text('Нагрузка по мышцам'));
        await capture('body','Замеры · нагрузка мышц');
        await show(phone.text('По частям тела'));
        await capture('rose','Замеры · роза');
        await show(page.getByLabel('График: Вес',{exact:true}),140);
        await capture('weight','Замеры · динамика веса');
        for(let n=0;n<24;n++){
          const box=await phone.button('Сравнить фото').boundingBox({timeout:250}).catch(()=>null);
          if(box?.height>32)break;
          await scroll(300);
        }
        await phone.press('Сравнить фото');
        await wait(900);
        await capture('photos','Замеры · сравнение фото');
        await back(); await phone.press('Главная');
        await phone.press(/^Верх тела/);
        await phone.press('Упражнение и прогресс: Жим гантелей');
        const chart=page.getByLabel('Прогресс упражнения',{exact:true});
        await show(chart,190);
        await capture('chart','Прогресс · 100 тренировок');
        const b=await phone.reveal(chart);
        if (b.height<145) throw Error('График частично скрыт');
        await measure('График · 100 точек',async()=>{
          for(let i=0;i<4;i++){
            const ends=[b.x+46,b.x+b.width-9]; if(i%2)ends.reverse();
            await page.mouse.move(ends[0],b.y+65); await page.mouse.down();
            await page.mouse.move(ends[1],b.y+65,{steps:45}); await page.mouse.up();
          }
        });
        await phone.press(/^Подходы ·/);
        await capture('sets','Прогресс · подходы выбранного дня');
        await measure('Прокрутка истории',async()=>{for(const dy of [400,400,400,-400,-400,-400])await scroll(dy);});
      } else if (mode==='circuit'||mode==='long') {
        const long=mode==='long';
        if(!long) {
          await measure('Главная · покой',()=>wait(4000));
          await capture('home','Главная · план на сегодня');
        }
        await phone.press(/^Верх тела/);
        if(!long)await capture('plan','План · суперсет');
        await phone.press('Начать тренировку');
        await phone.reveal(phone.button('Меню: Жим гантелей'));
        if(long) {
          await capture('start','Обычные подходы · длинная тренировка');
          const ratings=['Легко','Норм','Тяжело'];
          for(let i=0;i<50;i++){
            await phone.tap(phone.button(ratings[i%3]).last());
          }
          await wait(650);
          const finish=await phone.reveal(phone.button('Завершить').first());
          await measure('Финиш · 50 подходов',async()=>{
            await page.mouse.click(finish.x+finish.width/2,finish.y+finish.height/2);
            await wait(3400);
          });
          await phone.see('Тренировка завершена');
          await phone.see('50 из 50');
          await capture('finish','Итоги · все 50 подходов');
        } else {
          await capture('start','Тренировка · первый проход');
          await measure('Тренировка · покой',()=>wait(4000));
          await phone.rate('Жим гантелей','Норм');
          await phone.press('+15');
          await measure('Отдых · отсчёт',()=>wait(4000));
          await capture('rest','Отдых · обратный отсчёт');
          await phone.rate('Тяга в наклоне','Тяжело');
          await capture('open','Отдых · без лимита');
          await phone.press('Скрыть');
          await phone.press('Таймер и секундомер');
          await phone.see('Секундомер');
          await capture('timer','Инструменты · таймер');
          await back();
          await phone.press('Свернуть тренировку');
          await capture('active','Главная · активная тренировка');
          await phone.press(/Тренировка идёт|Вернуться/);
          await phone.reveal(phone.button('Меню: Жим гантелей'));
          await measure('Тренировка · длительный покой',()=>wait(seconds*1000));
          await phone.tap(phone.button('Завершить').first());
          await phone.see('Завершить тренировку?');
          await capture('confirm','Тренировка · подтверждение');
          await phone.press('Завершить');
          await phone.see('Тренировка завершена'); await wait(1250);
          await capture('partial','Итоги · часть пропущена');
          await phone.press(/^Упражнения ·/);
          await capture('expanded','Итоги · список оценок');
          await phone.press('Готово');
          await phone.see('Сегодня');
          await capture('done','Главная · сразу после финиша');
        }
      } else throw Error('Неизвестный сценарий '+mode);
    } catch(e) {
      console.error(mode,e.message.slice(0,500));
      run.errors.push(mode+' · '+e.message.split('\n')[0]);
      await page.screenshot({path:join(output,mode+'-error.png'),scale:'css'}).catch(()=>{});
    } finally { await context.close(); save(); }
  }
} finally {
  await browser?.close();
  teardown();
  save();
}
if(run.errors.length) process.exitCode=1;
else if (motion) writeFileSync(join(output,'clips.json'),JSON.stringify(clips));
