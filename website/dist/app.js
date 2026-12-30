const $=id=>document.getElementById(id),stage=$('experience'),relay=$('relay-button'),source=$('screen-content'),initialSource=source.innerHTML;
let mode='clipboard',sent=false,timer=null;
const modes = {
  clipboard: {
    tag: '跨屏接力', hint: '点击，接力这句话', title: '下一站，我的手机',
    wait: '让想法，再走一步。', bottom: '两块屏幕，同一段思路。',
    desc: '选中文字或截图，发送到已配对设备。下一次粘贴，就在另一块屏幕。',
    count: '01 — 03', aria: '演示：将这句话传递到手机', icon: '#copy',
    screen: initialSource
  },
  desktop: {
    tag: '远程桌面', hint: '点击，接上电脑', title: '我的远程电脑',
    wait: '电脑，随手可达。', bottom: '换个地方，也能继续。',
    desc: '用 Android 接上 Windows 桌面，语音输入、传图片，或继续 Herdr 会话。',
    count: '02 — 03', aria: '演示：从手机连接远程桌面', icon: '#monitor',
    screen: `<div class="screen-label">我的电脑<span>等待连接 ↗</span></div>
      <div class="remote-content"><span class="tiny">YOUR WORKSPACE</span>
        <h3>继续那个好想法。</h3>
        <div class="files"><div class="file"></div><div class="file"></div><div class="file"></div></div>
        <span class="remote-cursor">↖ 我的手机</span>
      </div>`
  },
  ai: {
    tag: 'AI 操作', hint: '点击，连接设备', title: '已授权的工作空间',
    wait: '等待你的下一步。', bottom: '每一次操作，都从你的授权开始。',
    desc: '通过 ProfilePilot CLI 或 MCP 连接授权设备。静默执行命令、收发文件，不打断桌面操作。',
    count: '03 — 03', aria: '演示：连接已授权的电脑', icon: '#terminal',
    screen: `<div class="screen-label">ProfilePilot CLI<span>8 位设备码已配对</span></div>
      <div class="terminal-content">
        <div class="dim"># 发现你的设备</div>
        <div class="command">$ ppilot remote devices --json</div>
        <div>✓ 我的电脑 · 可连接</div>
        <div class="terminal-badge">后台静默通道 · 命令与文件</div>
      </div>`
  }
};

function setMode(next) {
  clearTimeout(timer);
  mode = next;
  sent = false;
  relay.disabled = false;
  stage.classList.remove('sending');
  stage.dataset.mode = next;
  stage.setAttribute('aria-labelledby', 'tab-' + next);
  const m = modes[next];
  document.querySelectorAll('.demo-tab').forEach(tab => {
    const active = tab.dataset.mode === next;
    tab.setAttribute('aria-selected', String(active));
    tab.tabIndex = active ? 0 : -1;
  });
  document.querySelectorAll('.screen-rail .icon').forEach(icon => {
    icon.classList.toggle('selected', icon.querySelector('use').getAttribute('href') === m.icon);
  });
  $('scene-tag').textContent = m.tag;
  $('relay-hint').textContent = m.hint;
  $('phone-title').textContent = m.title;
  $('phone-message').className = 'phone-message waiting';
  $('phone-message').textContent = m.wait;
  $('demo-description-text').textContent = m.desc;
  $('stage-bottom-text').textContent = m.bottom;
  $('scene-counter').textContent = m.count;
  relay.setAttribute('aria-label', m.aria);
  relay.innerHTML = '<svg class="icon"><use href="#arrow"/></svg>';
  $('phone-status').innerHTML = '<svg class="icon"><use href="#shield"/></svg> 已配对 · 等待接力';
  source.innerHTML = m.screen;
}
document.querySelectorAll('.demo-tab').forEach((b,i,all)=>{b.addEventListener('click',()=>setMode(b.dataset.mode));b.addEventListener('keydown',e=>{let n=i;if(e.key==='ArrowRight')n=(i+1)%all.length;else if(e.key==='ArrowLeft')n=(i-1+all.length)%all.length;else if(e.key==='Home')n=0;else if(e.key==='End')n=all.length-1;else return;e.preventDefault();setMode(all[n].dataset.mode);all[n].focus()})});
relay.addEventListener('click',()=>{if(sent){setMode(mode);return}relay.disabled=true;stage.classList.add('sending');$('relay-hint').textContent=mode==='clipboard'?'正在传递…':'正在连接…';const delay=matchMedia('(prefers-reduced-motion:reduce)').matches?80:1000;timer=setTimeout(()=>{stage.classList.remove('sending');relay.disabled=false;sent=true;$('phone-message').className='phone-message delivered';$('phone-message').textContent=mode==='clipboard'?'好的想法，不该停在一块屏幕。':mode==='desktop'?'已接上工作桌面。继续那个好想法。':'后台任务已开始。桌面继续由你操作。';$('phone-title').textContent=mode==='clipboard'?'收到你的好想法':mode==='desktop'?'电脑，已在手边':'静默通道已连接';$('phone-status').innerHTML='<svg class="icon"><use href="#check"/></svg> '+(mode==='clipboard'?'已送达 · 可以粘贴':'连接完成 · 演示状态');$('relay-hint').textContent='再体验一次 ↺';relay.innerHTML='<svg class="icon"><use href="#check"/></svg>';relay.setAttribute('aria-label','重置当前功能演示')},delay)});
$('phone-message').setAttribute('aria-live','polite');$('phone-status').setAttribute('aria-live','polite');
const menu=document.querySelector('.menu-toggle'),nav=$('main-nav');menu.addEventListener('click',()=>{const open=nav.classList.toggle('open');menu.setAttribute('aria-expanded',String(open));menu.setAttribute('aria-label',open?'关闭导航':'打开导航')});nav.querySelectorAll('a').forEach(a=>a.addEventListener('click',()=>{nav.classList.remove('open');menu.setAttribute('aria-expanded','false');menu.setAttribute('aria-label','打开导航')}));

// Keep the navigation state in sync with keyboard, outside-click and breakpoint changes.
function closeNavigation(){nav.classList.remove('open');menu.setAttribute('aria-expanded','false');menu.setAttribute('aria-label','打开导航')}
document.addEventListener('keydown',event=>{if(event.key==='Escape'&&nav.classList.contains('open')){closeNavigation();menu.focus()}});
document.addEventListener('click',event=>{if(!nav.contains(event.target)&&!menu.contains(event.target))closeNavigation()});
matchMedia('(min-width:761px)').addEventListener('change',event=>{if(event.matches)closeNavigation()});
window.addEventListener('pagehide',()=>clearTimeout(timer));
window.addEventListener('pageshow',event=>{if(event.persisted)setMode(mode)});
