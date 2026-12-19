const fs = require('node:fs')
const assert = require('node:assert/strict')
const local = ['devices','home_layout'].map(k=>fs.existsSync('../config/'+k+'.json'))
assert.equal(local[0], local[1], 'Create both local configs or use both examples')
const config = name=>require('../config/'+name+(local[0]?'':'.example')+'.json')
const layout = config('home_layout')
const devices = config('devices')
const keys = Array.from({length:10},(_,i)=>'lamp'+String(i+1).padStart(2,'0'))
const modes = ['movie','game','dining','night','all_on','all_off']
assert.deepEqual(layout.devices.map(d=>d.id),keys)
assert.deepEqual(layout.scenes.map(s=>s.id),modes)
assert.deepEqual(Object.keys(devices.devices).sort(),keys)
assert.deepEqual(Object.keys(devices.scenes).sort(),[...modes].sort())
for(const s of layout.scenes){
  assert.ok(s.on.every(k=>keys.includes(k)))
  assert.deepEqual(Object.keys(devices.scenes[s.id]).sort(),keys)
  for(const k of keys)assert.equal(devices.scenes[s.id][k],s.on.includes(k))
}
// Export only display fields and boolean scene maps. No bridge aliases in app.js.
const display = ({id,label})=>{
  assert.ok(typeof label==='string' && label.length>0 && label.length<=12)
  return {id,label}
}
const ui = {devices:layout.devices.map(display),scenes:layout.scenes.map(display)}
fs.mkdirSync('dist',{recursive:true})
fs.rmSync('dist/wallpapers',{force:true,recursive:true})
const walls=[]
for(let i=1;i<=6;i++){
  const file='wallpapers/'+i+'.jpg'
  if(!fs.existsSync(file))continue
  const stat=fs.lstatSync(file)
  assert.ok(stat.isFile() && stat.size<=4000000)
  fs.mkdirSync('dist/wallpapers',{recursive:true})
  fs.copyFileSync(file,'dist/'+file)
  walls.push(file)
}
for(const file of ['index.html','style.css'])fs.copyFileSync(file,'dist/'+file)
require('esbuild').buildSync({entryPoints:['ui.js'],bundle:true,target:['chrome66','es2017'],outfile:'dist/app.js',
  define:{BUNDLED_WALLS:JSON.stringify(walls),CONFIG:JSON.stringify(ui),SCENES:JSON.stringify(devices.scenes)}})
