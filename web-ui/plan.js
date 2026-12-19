// An abstract 2 × 5 switchboard, independent of any physical floor plan.
import {icon} from './icons.js'
export function plan(root,devices){
  return devices.map(({id,label})=>{
    const pin=document.createElement('div')
    pin.dataset.key=id
    pin.className='lamp'
    pin.innerHTML=icon('bulb')+'<strong></strong><span></span>'
    pin.querySelector('strong').textContent=label
    root.appendChild(pin)
    return value=>{
      pin.classList.toggle('lit',value===true)
      pin.querySelector('span').textContent=value===true?'已开启':value===false?'已关闭':'未知'
    }
  })
}
