import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root=fileURLToPath(new URL('../scratch/gallery/',import.meta.url));
const names=process.argv.slice(2);
if(!names.length||names.length>2||names.some(n=>!/^[-\w]+$/.test(n)))throw Error('npm run gallery -- [до] после');
const data=names.map(name=>JSON.parse(readFileSync(join(root,name,'data.json'),'utf8')));
for(const run of data){
  const file=join(root,run.name,'clips.json');
  if(existsSync(file))run.clips=JSON.parse(readFileSync(file,'utf8'));
}
const script=JSON.stringify(data).replaceAll('<','\\u003c');
const html=readFileSync(new URL('./view.html',import.meta.url),'utf8').replace('/*DATA*/',()=>script);
const file=join(root,names.join('-vs-')+'.html');
writeFileSync(file,html);
console.log(file);
