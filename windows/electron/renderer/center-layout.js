import {icon} from './icons.js';

export const button=(label,action,kind='',glyph='',extra='')=>`<button class="btn ${kind}" data-action="${action}" ${extra}>${glyph?icon(glyph):''}${label}</button>`;
export const heading=(title,subtitle,action='')=>`<header class="page-head"><div><h1>${title}</h1><p>${subtitle}</p></div>${action}</header>`;

export function centerShell(logo='./logo.png'){
  return `<section class="app" aria-label="ClipRelay"><aside class="sidebar"><div class="brand"><img src="${logo}" alt=""><span>ClipRelay</span></div><nav aria-label="应用导航">${[['devices','clipboard','剪切板'],['remote','remote','远程控制']].map(([id,g,label])=>`<button class="nav-item" data-page="${id}">${icon(g)}<span>${label}</span></button>`).join('')}</nav><div class="sidebar-bottom"><button class="nav-item" data-page="settings">${icon('settings')}<span>设置</span></button><div class="local-device">${icon('monitor')}<div><div class="name" id="local-name">这台电脑</div><div class="muted" id="local-state">正在连接后台…</div></div></div></div></aside><div class="workspace"><div class="window-bar"><span class="small" id="window-label">剪切板</span><div class="window-actions">${[['minus','minimize','最小化'],['square','maximize','最大化或还原'],['close','close','关闭窗口']].map(([g,a,l])=>`<button data-action="${a}" aria-label="${l}">${icon(g)}</button>`).join('')}</div></div><div class="content" id="page"><div class="empty-state">正在加载设备…</div></div></div></section><dialog class="modal" id="dialog"></dialog><div class="toast" role="status" aria-live="polite"></div>`;
}

export function emptyDevices(){
  return `<div class="empty-state">${icon('devices')}<h2>添加你的第一台设备</h2><p>打开另一台设备上的 ClipRelay，即可在附近找到它。</p>${button('添加设备','add','primary','plus')}</div>`;
}

export function clipboardHome({subtitle,count,targetCount,toolbar,summary='',list,shortcuts,status}){
  return heading('剪切板',subtitle,button('添加设备','add','','plus'))+`<div class="section-heading"><h2>设备 <span>${count}</span></h2><div class="device-toolbar">${toolbar}</div></div>${summary}${list}<section class="shortcut-section"><div class="section-heading"><h2>快捷键</h2><button class="inline-action" data-action="targets">发送目标 · ${targetCount} 台设备${icon('down')}</button></div>${shortcuts}<div class="last-status" role="status">${status}</div></section>`;
}
