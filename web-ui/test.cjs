const {chromium}=require('playwright-core')
const assert=require('node:assert/strict')
const {pathToFileURL}=require('node:url')
async function test(){
  const browser=await chromium.launch({channel:'chrome'})
  try{
    const page=await browser.newPage({viewport:{width:1280,height:720}})
    const errors=[]
    page.on('pageerror',e=>errors.push(e.message))
    page.on('request',r=>{if(!r.url().startsWith('file:'))errors.push('unexpected network request')})
    const url=pathToFileURL(__dirname+'/dist/index.html').href
    await page.goto(url)
    const key=async k=>page.keyboard.press(k)
    const focus=async k=>assert.equal(await page.locator('.focus').getAttribute('data-key'),k)
    assert.equal(await page.evaluate(()=>window.ready),true)
    await focus('house')
    for(const id of ['home','panel']){
      if(id==='panel')await key('Enter')
      const icons=page.locator('#'+id+' .tile svg')
      assert.equal(await icons.count(),4)
      assert.ok(await icons.evaluateAll(nodes=>nodes.every(n=>n.getBBox().width>0 && n.getBoundingClientRect().height>0)))
      assert.equal(await page.locator('#'+id+' .tile img').count(),0)
    }
    assert.equal(await page.locator('.lamp').count(),10)
    await key('m');await focus('next');await key('Escape');await focus('house')
    await key('Escape');assert.equal(await page.locator('#home').isVisible(),true)
    await page.addInitScript(()=>{
      window.actions=[]
      window.TV={getPrefs:()=>'{}',sendHomeAction:(...a)=>window.actions.push(a),
        getHomeState:()=>window.homeReply('state',{bridgeHealthy:true,
          devices:Array.from({length:10},(_,i)=>({id:'lamp'+String(i+1).padStart(2,'0'),on:false}))})}
    })
    await page.reload()
    for(const k of ['Enter','ArrowLeft','ArrowUp','ArrowUp'])await key(k)
    await focus('lamp05')
    await key('Enter')
    assert.deepEqual(await page.evaluate(()=>window.actions),[['lamp05',true]])
    assert.deepEqual(errors,[])
    console.log('PASS: offline SVGs, settings, panel, remote navigation, simulated switch')
  }finally{await browser.close()}
}
test().catch(e=>{console.error(e);process.exitCode=1})
