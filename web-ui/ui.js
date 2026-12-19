import {icon} from './icons.js'
import {plan} from './plan.js'
const layout=CONFIG, scenes=SCENES, api=window.TV
const $=s=>document.querySelector(s), all=s=>Array.from(document.querySelectorAll(s))
const text=(selector,value)=>{const el=$(selector);if(el.textContent!==value)el.textContent=value}
const home=$('#home'), panel=$('#panel'), menu=$('#settings')
const prefs=api?JSON.parse(api.getPrefs()):{boot:true,home:true}
let rotation,fadeEnd,toast,focused,previous,reading=false,writing=false
let state=null,values={},readAt=0,expires=0
const fallbackWalls=BUNDLED_WALLS
let currentWall=$('.wall'), pool=fallbackWalls
function schedule(){
  clearInterval(rotation)
  if(prefs.rotate!==false)rotation=setInterval(()=>{if(!document.hidden&&!home.hidden)next()},300000)
}
// Restore/sync only updates the next rotation. Never interrupt the current five minutes.
window.wallpapers=ids=>{
  if(!Array.isArray(ids)||ids.length>6||!ids.every(k=>/^[a-f0-9]{64}$/.test(k)))return
  const urls=ids.map(id=>'cache/'+id+'.jpg')
  pool=urls.length>=2?urls:urls.concat(fallbackWalls)
}
function next(){
  if(fadeEnd||!pool.length)return
  const old=currentWall
  const index=pool.indexOf(old.getAttribute('src'))
  const url=pool[(index+1)%pool.length]
  if(url===old.getAttribute('src'))return
  const img=new Image()
  img.className='wall';img.alt='';img.style.opacity=0
  img.style.zIndex=2
  fadeEnd=true
  img.onload=()=>{
    img.onload=img.onerror=null
    old.style.zIndex=1
    old.parentNode.appendChild(img)
    void img.offsetWidth
    img.style.opacity=1
    currentWall=img
    fadeEnd=setTimeout(()=>{
      old.remove()
      fadeEnd=null
    },1500)
  }
  img.onerror=()=>{
    img.onload=img.onerror=null
    fadeEnd=null
    if(url.startsWith('cache/')){
      if(pool.includes(url))pool=fallbackWalls
      next()
    }
  }
  img.src=url
}
if(pool.length)next()
function message(s){
  clearTimeout(toast)
  text('#message',s)
  $('#message').hidden=false
  toast=setTimeout(()=>$('#message').hidden=true,2800)
}
function tick(){
  const d=new Date(),h=d.getHours(),time=('0'+h).slice(-2)+':'+('0'+d.getMinutes()).slice(-2)
  const day=(d.getMonth()+1)+'月'+d.getDate()+'日',weekday='星期'+'日一二三四五六'[d.getDay()]
  text('.date-sub',day+' '+weekday+' · '+(h<6?'夜深了':h<12?'早上好':h<18?'下午好':'晚上好'))
  text('.date-text',day+' · '+weekday)
  text('.clock-big',time)
  text('.clock-pill span',time)
}

const dock=['bili','music','ps5','house']
const quick=['movie','game','dining','all_off'].map(k=>'q-'+k)
const cards=layout.scenes.map(s=>'s-'+s.id)
const appliances=['ac','fan','cooker']
const options={next:'切换下一张壁纸',rotate:'壁纸自动轮换',refresh:'立即刷新状态',system:'系统设置',
  hdmi:'HDMI 信源入口',stock:'临时回原厂桌面',home:'Home 自动切换',boot:'开机自启'}
const settings=Object.keys(options)
function bind(selector,keys){
  const nodes=all(selector)
  if(keys.length!==nodes.length)throw Error(selector)
  nodes.forEach((el,i)=>el.setAttribute('data-key',keys[i]))
}
function optionLabels(){
  settings.forEach(k=>{
    const el=menu.querySelector('[data-key="'+k+'"] span')
    el.textContent=['rotate','home','boot'].includes(k)?(prefs[k]===false?'关':'开'):k==='stock'?'30 秒':''
  })
}
for(const k of settings){
  const el=document.createElement('div')
  el.setAttribute('data-key',k)
  el.textContent=options[k]
  el.appendChild(document.createElement('span'))
  menu.appendChild(el)
}
optionLabels()
for(const row of all('.dock-row')){
  for(const [image,title] of [['play','视频'],['music','音乐'],['game','HDMI 1'],['house','智能家居']]){
    const el=document.createElement('div')
    el.className='app-item'
    el.setAttribute('aria-label',title)
    el.innerHTML='<div class="tile tile-'+image+'">'+icon(image)+'</div>'
    row.appendChild(el)
  }
}
for(const el of all('.gear-pill,.gear-btn'))el.innerHTML=icon('gear')
for(const scene of layout.scenes){
  for(const block of ['scenes','quick']){
    if(block==='quick'&&!quick.includes('q-'+scene.id))continue
    const el=document.createElement('div')
    el.className=block==='quick'?'q-chip':'scene-item'
    el.innerHTML=icon(scene.id)
    el.appendChild(document.createTextNode(scene.label))
    $('.'+block).appendChild(el)
  }
}
for(const label of ['空调','循环扇','电压力锅']){
  const el=document.createElement('div')
  el.className='app-row'
  el.innerHTML='<div class="app-row-name">'+label+'</div><div class="app-row-sub"></div><span class="state-chip"></span>'
  $('.appliances').appendChild(el)
}
for(const view of ['#home','#panel'])bind(view+' .app-item',dock)
bind('.gear-pill,.gear-btn',['gear','gear'])
bind('.q-chip',quick)
bind('.scene-item',cards)
bind('.round-action,.round-power',['restore','power'])
bind('.app-row',appliances)
const pinKeys=layout.devices.map(d=>d.id)
const lamps=plan($('.lamps'),layout.devices)

function focus(k){
  const root=!controls.hidden?controls:!menu.hidden?menu:panel.hidden?home:panel
  const dest=root.querySelector('[data-key="'+k+'"]')
  if(!dest)throw Error('focus '+k)
  const old=$('.focus')
  if(old){
    old.classList.remove('focus','is-focused')
    if(old.querySelector('.tile'))old.querySelector('.tile').classList.remove('focused')
  }
  focused=k
  dest.classList.add('focus')
  if(dock.includes(k)){
    dest.classList.add('is-focused')
    dest.querySelector('.tile').classList.add('focused')
  }
}
function settingsToggle(){
  if(menu.hidden){previous=focused;menu.hidden=false;focus('next')}
  else {menu.hidden=true;focus(previous)}
}
window.setPanel=show=>{
  closeControls(false)
  menu.hidden=true
  home.hidden=show
  panel.hidden=!show
  focus('house')
  refresh()
}
// Left, right, up, down. Explicit links keep navigation stable across data refreshes.
const links={
  restore:['s-movie','power','gear',pinKeys[0]],power:['restore','ac','gear',pinKeys[4]],
  ac:[pinKeys[4],null,'gear','fan'],fan:[pinKeys[9],null,'ac','cooker'],
  cooker:[pinKeys[9],null,'fan','house']
}
pinKeys.forEach((key,i)=>{
  const col=i%5
  links[key]=[col?pinKeys[i-1]:cards[i<5?1:4],col<4?pinKeys[i+1]:i<5?'ac':'fan',
    i<5?(col<3?'restore':'power'):pinKeys[i-5],
    i<5?pinKeys[i+5]:dock[Math.min(col,3)]]
})
function move(dir){
  const i=['left','right','up','down'].indexOf(dir)
  const step=(list,n)=>list[list.indexOf(focused)+n]
  let k
  if(!menu.hidden)k=i>1&&step(settings,i===2?-1:1)
  else if(focused==='gear')k=panel.hidden?i===3&&quick[3]:i===3?'ac':i===0&&'power'
  else if(dock.includes(focused)){
    if(i<2)k=step(dock,i===0?-1:1)
    if(i===2)k=(panel.hidden?quick:[pinKeys[5],pinKeys[7],pinKeys[9],'cooker'])[dock.indexOf(focused)]
  }else if(quick.includes(focused)){
    k=i<2?step(quick,i===0?-1:1):i===2?'gear':dock[quick.indexOf(focused)]
  }else if(cards.includes(focused)){
    if(i===1)k=pinKeys[cards.indexOf(focused)<3?0:5]
    if(i===2)k=step(cards,-1)||'restore'
    if(i===3)k=step(cards,1)||'bili'
  }else k=links[focused][i]
  if(k)focus(k)
}

const val=(n,unit)=>typeof n==='number'?n+unit:'--'
const modes={2:'制冷',3:'除湿',4:'送风',5:'制热'}
const jobs={1:'待机',2:'烹饪中',3:'保温',4:'预约',7:'暂停',8:'故障',9:'烹饪完成',10:'升级中'}
function status(obj){
  return obj.online===false?'离线':obj.online!==true?'未知':obj.on===true?'开启':obj.on===false?'待机':'未知'
}
function render(data){
  const devices=data.devices||[]
  values={}
  for(const d of devices)values[d.id]=d.on
  state=data.bridgeHealthy&&devices.length===10&&pinKeys.every(k=>typeof values[k]==='boolean')?data:null
  if(!state)values={}
  readAt=Date.now()
  expires=state&&state.snapshotAvailable?readAt+state.snapshotTtlSec*1000:0
  const env=state&&state.environment||{},apps=state&&state.appliances||{}
  const ac=apps.ac||{},fan=apps.fan||{},cooker=apps.cooker||{}
  const lit=layout.devices.filter(d=>values[d.id]),count=state?lit.length:'--'
  const match=state&&layout.scenes.find(s=>pinKeys.every(k=>values[k]===scenes[s.id][k]))
  const t=val(env.living_temp,'°C'),rh=val(env.living_humidity,'%'),room=val(ac.temperature,'°')
  $('#screen').classList.toggle('offline',!state)
  const health=state?'R2S 在线':'状态不可用'
  text('.status-pill span:last-child',state?health+'　'+t+'　'+rh:health)
  text('.hero-title',match?match.label+(['all_on','all_off'].includes(match.id)?'':'模式'):'智能家居')
  const desc=lit.length>0&&lit.length<=3?lit.map(d=>d.label).join(' · ')+'已开启':count+' 路灯开启'
  text('.hero-desc',state?desc+' · 空调'+status(ac)+' '+val(ac.temperature,'°C'):'暂时无法读取设备状态')
  for(const el of all('.scene-item,.q-chip'))el.classList.toggle('active',!!match&&el.dataset.key.slice(2)===match.id)
  text('.plan-count strong',count+' 路')
  lamps.forEach((draw,i)=>draw(values[pinKeys[i]]))
  text('.temp-big',t)
  text('.temp-src','米家温湿度计 · '+(t==='--'?'暂无读数':'云端最近上报'))
  all('.mini-stat-val').forEach((el,i)=>el.textContent=[rh,room,count+' / 10'][i])
  const known=appliances.filter(k=>apps[k]&&typeof apps[k].online==='boolean')
  text('.section-badge',known.length===3?known.filter(k=>apps[k].online).length+' 台在线':'在线数待核')
  const subs=['室温 '+val(ac.temperature,'°C')+' · '+(modes[ac.mode]||'设定')+' '+val(ac.target,'°'),
    val(fan.level,'档')+' · '+val(fan.temperature,'°C')+' · 湿度 '+val(fan.humidity,'%'),
    '米家智能 · '+(jobs[cooker.status]||'状态未知')]
  all('.app-row').forEach((row,i)=>{
    const obj=apps[appliances[i]]||{},chip=row.querySelector('.state-chip')
    row.querySelector('.app-row-sub').textContent=obj.online?subs[i]:'暂无读数'
    chip.textContent=i===2&&obj.online?'在线':status(obj)
    chip.classList.toggle('online',obj.online&&(i===2||obj.on===true))
  })
}
function refresh(){
  if(reading||writing||!api||document.hidden)return
  reading=true
  api.getHomeState()
}
window.homeReply=(kind,result)=>{
  if(kind==='state'){
    reading=false
    if(result.error==='inactive'){setTimeout(refresh,1200);return}
    render(result)
  }else{
    writing=false
    if(kind==='appliance'){setTimeout(refresh,3000);setTimeout(refresh,8500)}
    message(result.ok?'指令已提交，正在刷新':kind==='appliance'?'设备未确认，请检查现场及安全条件':result.error==='no_snapshot'?'快照已失效':'控制未全部确认，请核对灯光')
    expires=0;state=null;refresh()
  }
}
const controls=$('#controls')
let device,choices,expiry
function closeControls(restore=true){
  if(controls.hidden)return
  controls.hidden=true;clearTimeout(expiry)
  if(restore)focus(device)
}
function sheet(title,sub,items){
  choices=items
  text('#controls h2',title);text('#controls p',sub)
  const box=$('.choices')
  box.textContent=''
  for(const [k,label] of items){
    const el=document.createElement('div')
    el.dataset.key=k;el.textContent=label;box.appendChild(el)
  }
  controls.hidden=false;focus(items[0][0])
}
function openControls(k){
  const a=state&&state.appliances&&state.appliances[k]
  if(!a||!a.online){refresh();return message('设备离线或暂无状态')}
  clearTimeout(toast);$('#message').hidden=true
  device=k
  const select=(field,key,label)=>[key+(a[field]?'_off':'_on'),(a[field]?'关闭':'开启')+label]
  const power=select('on',k,'电源')
  if(k==='ac')sheet('空调',status(a)+'　'+(modes[a.mode]||'')+'　设定 '+val(a.target,'°C')+'　·　16 – 30°C',
    [power,['ac_down','− 1°C'],['ac_up','+ 1°C'],['ac_cool','制冷'],['ac_heat','制热'],['ac_air','送风'],['ac_dry','除湿']])
  if(k==='fan')sheet('循环扇',status(a)+'　'+val(a.level,' 档')+'　·　左右键选择，确定执行',
    [power,...[1,2,3,4].map(i=>['fan_'+i,i+' 档']),select('horizontal','fan_horizontal','水平摇头'),select('vertical','fan_vertical','垂直摇头')])
  if(k==='cooker')sheet('电压力锅',(jobs[a.status]||'未知')+'　·　远程加热已禁用',
    [['dismiss','返回'],['cancel','取消烹饪']])
  expiry=setTimeout(closeControls,25000)
}
function deviceKey(k){
  if(k==='back'||k==='menu')return closeControls()
  if(writing)return
  const idx=choices.findIndex(c=>c[0]===focused)
  if(k!=='ok'){
    const dest=choices[idx+(['left','up'].includes(k)?-1:1)]
    if(dest)focus(dest[0])
    return
  }
  if(focused==='dismiss')return closeControls()
  const a=state&&state.appliances&&state.appliances[device]
  if(reading||!a||!a.online||Date.now()-readAt>30000){closeControls();refresh();return message('状态已变化，请重新选择')}
  if(focused==='cancel'&&![2,3,4,7].includes(a.status))return message('没有可取消的任务')
  const cmd=focused
  if(['ac_down','ac_up'].includes(cmd)&&!(typeof a.target==='number'&&a.target+(cmd==='ac_up'?1:-1)>=16&&a.target+(cmd==='ac_up'?1:-1)<=30))return message('超出可调范围')
  closeControls();writing=true;message('正在执行…')
  api.control(cmd)
}

function activate(){
  const k=focused
  if(!menu.hidden){
    if(['rotate','home','boot'].includes(k)){
      prefs[k]=prefs[k]===false
      if(api)api.setPref(k,prefs[k])
      optionLabels();if(k==='rotate')schedule();return
    }
    settingsToggle()
    if(k==='next'){if(home.hidden)window.setPanel(false);next();schedule()}
    else if(k==='refresh')refresh()
    else if(api)api[{system:'openSettings',stock:'goStockHomeTemp',hdmi:'openHdmiSources'}[k]]()
    return
  }
  if(k==='gear')return settingsToggle()
  if(k==='house')return window.setPanel(panel.hidden)
  if(!api)return
  if(k==='ps5')return api.openPs5()
  if(k==='bili'||k==='music')return api.launchApp(k==='bili'?'com.xiaodianshi.tv.yst':'com.netease.cloudmusic.tv')
  if(appliances.includes(k)&&!writing)return openControls(k)
  if(writing)return message('正在执行，请稍候')
  if(reading||!state||Date.now()-readAt>30000){refresh();return message('请等待状态更新')}
  if(k==='restore'&&!(expires>Date.now()))return message('暂无可还原的情景')
  writing=true;message('正在执行…')
  if(k==='restore')api.sendHomeRestore()
  else if(k==='power')api.sendHomeScene('all_off')
  else if(/^[sq]-/.test(k))api.sendHomeScene(k.slice(2))
  else if(pinKeys.includes(k))api.sendHomeAction(k,!values[k])
}
window.key=k=>{
  if(!controls.hidden)return deviceKey(k)
  if(k==='back'){
    if(!menu.hidden)settingsToggle()
    else if(!panel.hidden)window.setPanel(false)
    else focus('house')
  }else if(k==='menu')settingsToggle()
  else if(k==='ok')activate()
  else move(k)
}
if(!api||location.protocol==='file:')document.onkeydown=e=>{
  const k={ArrowUp:'up',ArrowDown:'down',ArrowLeft:'left',ArrowRight:'right',Enter:'ok',Escape:'back',m:'menu',ContextMenu:'menu'}[e.key]
  if(k){e.preventDefault();if(!e.repeat||e.key.startsWith('Arrow'))window.key(k)}
}
window.onresize=()=>{
  const w=document.documentElement.clientWidth,h=document.documentElement.clientHeight,s=Math.min(w/1920,h/1080)
  $('#screen').style.transform='translate('+((w-1920*s)/2)+'px,'+((h-1080*s)/2)+'px) scale('+s+')'
}
window.onresize()
tick();focus('house');render({});schedule()
setInterval(tick,1000)
setInterval(refresh,15000)
document.onvisibilitychange=()=>{if(!document.hidden)refresh();else closeControls()}
window.ready=true
setTimeout(refresh,350)
