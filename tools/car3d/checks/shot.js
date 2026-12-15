const {chromium}=require('playwright');
(async()=>{const b=await chromium.launch({args:['--use-gl=angle','--use-angle=swiftshader','--enable-unsafe-swiftshader']});
const p=await b.newPage({viewport:{width:1200,height:700},deviceScaleFactor:2});
p.on('console',m=>console.log('console:',m.text()));p.on('pageerror',e=>console.log('err:',e.message));
for(const [out,qs] of JSON.parse(process.argv[2])){await p.goto('http://127.0.0.1:8765/view.html?'+qs);await p.waitForFunction('window.DONE',null,{timeout:60000});await p.screenshot({path:out});console.log('ok',out,await p.title());}
await b.close();})();
