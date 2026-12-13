import {icon,esc} from '../renderer/icons.js';
import {button,heading,centerShell,clipboardHome,emptyDevices} from '../renderer/center-layout.js';

export function mount(root,api,initial){
  root.innerHTML=centerShell('../renderer/logo.png');
  const content=root.querySelector('#page'), dialog=root.querySelector('#dialog');
  const media=matchMedia('(prefers-color-scheme: dark)');
  const pages={devices:'剪切板',remote:'远程控制',settings:'设置'};
  let state=initial,page='devices',theme=localStorage.getItem('cliprelay-appearance')||'light';
  let reading=false,closed=false,noticeTimer;
  const request=(action,data)=>api.request(action,data);

  function devices(){
    const connected={connected:'已连接',connecting:'连接中',offline:'等待重连',paused:'已暂停'};
    const peers=state.hosts.map(host=>({...host,active:host.enabled&&host.selected&&!state.legacySelected,
      detail:host.selected&&!state.legacySelected?connected[state.status]||'等待连接':'已配对'}));
    if(state.legacyPeer)peers.push({id:'legacy',name:state.legacyPeer,detail:'局域网文本接收端',active:state.legacySelected});
    return peers;
  }
  function notice(text){
    clearTimeout(noticeTimer);
    const toast=root.querySelector('.toast');
    toast.textContent=text;
    noticeTimer=setTimeout(()=>{toast.textContent='';},3500);
  }
  function home(){
    const peers=devices(),target=peers.find(peer=>peer.active);
    const rows=peers.map(peer=>`<article class="clipboard-device-row"><div class="device-art">${icon('monitor')}</div><div class="row-detail"><h3>${esc(peer.name)}</h3><div class="device-meta">${esc(peer.detail)}</div></div><div class="sending-choice"><span>发送剪切板</span><button class="switch" role="switch" aria-label="向 ${esc(peer.name)} 发送剪切板" aria-checked="${!!peer.active}" data-action="toggle" data-id="${esc(peer.id)}"></button></div></article>`).join('');
    const keys=state.hotkey.split('+').map(key=>`<kbd>${esc(key)}</kbd>`).join(' + ');
    return clipboardHome({
      subtitle:'选择接收设备，按快捷键发送选中的文本。',count:peers.length,targetCount:target?1:0,
      toolbar:button('刷新连接状态','refresh','','wifi'),list:rows?`<div class="clipboard-device-list">${rows}</div>`:emptyDevices(),
      shortcuts:`<div class="shortcut-row"><span>${icon('text')}发送文本</span><span class="key-combo">${keys}</span></div>`,
      status:icon(target?'checkCircle':'help')+`<span>${target?'当前发送目标：'+esc(target.name):'尚未选择发送目标'}</span>`
    });
  }
  function remote(){
    const cards=state.hosts.map(host=>`<article class="device-card remote-card"><div class="remote-art">${icon('monitor')}</div><div class="remote-info"><h3>${esc(host.name)}</h3><div class="device-meta">已配对</div>${button('打开连接窗口','open-remote')}</div></article>`).join('');
    return heading('远程控制','连接已配对的电脑，查看桌面并使用键盘鼠标操作。',button('添加电脑','open-pairing','','plus'))+
      `<div class="section-heading"><h2>电脑 <span>${state.hosts.length}</span></h2></div>`+
      (cards?`<div class="devices-grid">${cards}</div>`:`<div class="empty-state">${icon('monitor')}<h2>添加你的第一台电脑</h2><p>输入电脑地址或使用连接码配对。</p>${button('连接电脑','open-remote','primary')}</div>`);
  }
  function settings(){
    const row=(title,control)=>`<div class="setting-row"><strong>${title}</strong>${control}</div>`;
    const choices=[['light','浅色'],['dark','深色'],['system','跟随系统']].map(([value,label])=>`<option value="${value}" ${theme===value?'selected':''}>${label}</option>`).join('');
    return heading('设置','管理这台 Mac 的显示和连接偏好。')+
      row('外观',`<select class="setting-input" id="appearance" aria-label="外观">${choices}</select>`)+
      row('本机远程访问与登录启动',button('管理','open-host'))+
      row('屏幕录制与键鼠权限',button('查看权限','open-permissions'))+
      row('关于 ClipRelay',button(state.development?'开发版说明':'检查更新','open-updates'));
  }
  function render(){
    root.querySelector('#local-name').textContent=state.deviceName||'这台 Mac';
    root.querySelector('#local-state').textContent='macOS · 后台运行中';
    root.querySelector('#window-label').textContent=pages[page];
    for(const item of root.querySelectorAll('[data-page]')){
      const active=item.dataset.page===page;
      item.classList.toggle('active',active);
      item.setAttribute('aria-current',active?'page':'false');
    }
    content.innerHTML=({devices:home,remote,settings})[page]();
  }
  function modal(title,body){
    dialog.innerHTML=`<div class="modal-head"><h2 id="modal-title">${title}</h2><button class="icon-button" data-action="dismiss" aria-label="关闭弹窗">${icon('close')}</button></div>${body}`;
    dialog.setAttribute('aria-labelledby','modal-title');
    if(!dialog.open)dialog.showModal();
  }
  async function refresh(){
    if(reading||closed)return;
    reading=true;
    try{
      const next=await request('initial');
      if(!closed&&JSON.stringify(state)!==JSON.stringify(next)){state=next;render();}
    }finally{reading=false;}
  }
  function applyTheme(){document.body.classList.toggle('dark',theme==='dark'||theme==='system'&&media.matches);}
  const actions={
    add:()=>modal('添加设备',`<div class="modal-footer">${button('配对电脑','open-pairing','primary')}${state.legacyEnabled?button('扫描局域网接收设备','scan'):''}</div>`),
    targets:()=>modal('快捷键发送目标',devices().map(p=>`<label class="check-row"><input type="radio" name="target" value="${esc(p.id)}" ${p.active?'checked':''}><span>${esc(p.name)}</span></label>`).join('')+`<label class="check-row"><input type="radio" name="target" value="" ${devices().some(p=>p.active)?'':'checked'}><span>不发送</span></label><div class="modal-footer">${button('保存','save-target','primary')}</div>`),
    'save-target':async()=>{const id=dialog.querySelector('[name=target]:checked')?.value;await request('select-target',{id:id||null});dialog.close();await refresh();},
    toggle:async el=>{const p=devices().find(p=>p.id===el.dataset.id);if(p){await request('select-target',{id:p.active?null:p.id});await refresh();}},
    dismiss:()=>dialog.close(),refresh:async()=>{await refresh();notice('连接状态已刷新');},
    close:()=>request('cancel'),minimize:()=>request('minimize'),maximize:()=>request('maximize')
  };
  for(const action of ['open-pairing','open-remote','open-host','open-permissions','open-updates','scan']){
    actions[action]=async()=>{if(dialog.open)dialog.close();await request(action);};
  }
  root.addEventListener('click',async event=>{
    const el=event.target.closest('button');if(!el||el.disabled)return;
    if(el.dataset.page){page=el.dataset.page;render();content.scrollTop=0;return;}
    const action=actions[el.dataset.action];if(!action)return;
    try{el.disabled=true;await action(el);}catch(error){notice(error.message);}finally{el.disabled=false;}
  });
  root.addEventListener('change',event=>{
    if(event.target.id==='appearance'){theme=event.target.value;localStorage.setItem('cliprelay-appearance',theme);applyTheme();}
  });
  media.addEventListener('change',applyTheme);applyTheme();render();
  const timer=setInterval(()=>{if(!document.hidden)refresh().catch(error=>notice(error.message));},1500);
  window.addEventListener('beforeunload',()=>{closed=true;clearInterval(timer);clearTimeout(noticeTimer);media.removeEventListener('change',applyTheme);},{once:true});
  document.body.dataset.ready='true';
}
