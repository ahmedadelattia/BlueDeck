const {chromium}=require('playwright');const fs=require('fs'),path=require('path');
const ROOT='/home/user/dooberham/bluedeck/app/src/main/';
const MIME={html:'text/html',js:'text/javascript',glb:'model/gltf-binary'};
(async()=>{const b=await chromium.launch({args:['--use-gl=angle','--use-angle=swiftshader','--enable-unsafe-swiftshader']});
const ctx=await b.newContext({deviceScaleFactor:2});const p=await ctx.newPage();
const ext=[];p.on('pageerror',e=>console.log('err:',e.message));p.on('console',m=>console.log('con:',m.text()));
await p.route('**/*',r=>{const u=new URL(r.request().url());
  if(u.host!=='appassets.androidplatform.net'){ext.push(u.href);return r.abort();}
  const f=ROOT+u.pathname.replace(/^\/assets\//,'assets/');
  if(!fs.existsSync(f))return r.fulfill({status:404});
  r.fulfill({status:200,contentType:MIME[path.extname(f).slice(1)]||'application/octet-stream',body:fs.readFileSync(f)});});
await p.addInitScript(()=>{window.Car3DBridge={ready(){console.log('READY')},photo(b){console.log('PHOTO '+b)}};});
await p.setViewportSize({width:400,height:236});
await p.goto('https://appassets.androidplatform.net/assets/car3d/index.html?embed=1&model=car.glb&model2=n_gray.glb');
await p.waitForFunction('window.DONE',null,{timeout:120000});
await p.evaluate(()=>{car.setPaint('#254a9e');car.setFrame(null);car.setPhotoMode(false);car.setView('hero',true);car.setState({unlocked:true,doors:{FL:0,FR:0,RL:0,RR:0},trunk:0,plugged:1,charging:1,soc:62});});
await p.waitForTimeout(1200);await p.screenshot({path:'app_hero.png',omitBackground:true});
// Status screen: 380 wide frame 560x794
await p.setViewportSize({width:380,height:539});
await p.evaluate(()=>{car.setFrame({x:88/560,y:0,w:384/560,h:1});car.setPhotoMode(true);car.setView('top',true);});
await p.waitForTimeout(2500);
await p.evaluate(()=>car.setState({doors:{FL:1}}));await p.waitForTimeout(1500);await p.screenshot({path:'app_top_door.png',omitBackground:true});
console.log('external requests:',JSON.stringify(ext));await b.close();})();
