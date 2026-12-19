// 32-unit line icons, shared across both densities.
const paths={
 game:'<path d="M10 8h12c5 0 6 5 8 15 1 6-4 6-8 0l-2-2h-8l-2 2c-4 6-9 6-8 0C4 13 5 8 10 8Z"/><path d="M7 15h6m-3-3v6m10-2h.4m3-3h.4"/>',
 movie:'<rect x="3" y="6" width="26" height="20" rx="4"/><path d="M3 12h26M9 6l4 6m4-6 4 6"/><path fill="currentColor" d="M14 16l5 3-5 3z"/>',
 dining:'<path d="M4 4v7q0 4 4 4t4-4V4M8 4v24M25 28V4q-6 2-6 13h6"/>',
 night:'<path d="M24 21A12 12 0 0 1 11 4a12.5 12.5 0 1 0 16 17zM22 4v8m-4-4h8m1 5v4m-2-2h4"/>',
 all_on:'<circle cx="16" cy="16" r="7"/><path d="M16 2v4m0 20v4M2 16h4m20 0h4M6 6l3 3m14 14 3 3M6 26l3-3M23 9l3-3"/>',
 all_off:'<path d="M16 3v12M9 7a12 12 0 1 0 14 0"/>',
 bulb:'<path d="M12 22c0-5-5-5-5-11a9 9 0 1 1 18 0c0 6-5 6-5 11zM13 26h6m-5 3h4"/>',
 restore:'<path d="M5 5v8h8M5 13a12 12 0 1 1 1 10m10-14v8l5 3"/>',
 house:'<path fill="currentColor" stroke-width="1" d="M2 14L15 3q1-1 2 0l6 5V5h3v6l4 3-1 2-13-11L3 16zM6 16l10-8 10 8v11q0 2-2 2h-5v-9h-6v9H8q-2 0-2-2z"/>',
 gear:'<path d="M13 3h6l1 4 3 1 4-1 3 5-3 3v3l3 3-3 5-4-1-3 1-1 4h-6l-1-4-3-1-4 1-3-5 3-3v-3l-3-3 3-5 4 1 3-1z"/><circle cx="16" cy="16.5" r="5"/>',
 tv:'<rect x="3" y="8" width="26" height="20" rx="5"/><path d="M10 3l5 5m7-5-5 5m-6 8v4m10-4v4"/>',
 play:'<path stroke-width="3" d="M7 6q0-4 4-2l16 10q3 2 0 4L11 28q-4 2-4-2z"/>',
 music:'<circle cx="8" cy="24" r="4"/><circle cx="23" cy="21" r="4"/><path d="M12 24V8l15-4v17M12 13l15-4"/>',
 mi:'<path d="M16 28C1 28-1 12 10 5l6 7 6-7c11 7 9 23-6 23zM16 12v16"/>',
 air:'<path d="M3 11h13a4 4 0 1 0-4-4M3 16h22a4 4 0 1 0-4-4M7 21h11a4 4 0 1 1-4 4"/>',
 temp:'<path d="M12 18V7a4 4 0 0 1 8 0v11a7 7 0 1 1-8 0zM16 11v13"/>',
 drop:'<path d="M16 3Q6 14 6 19a10 10 0 1 0 20 0Q26 14 16 3zM11 20q0 3 4 4"/>'
}
export function icon(id){
 return '<svg viewBox="0 0 32 32" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round">'+paths[id]+'</svg>'
}
