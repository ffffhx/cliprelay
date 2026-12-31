'use strict';
const {app,Tray,Menu,nativeImage,globalShortcut,clipboard,ClipboardItem,powerMonitor,Notification,BrowserWindow,ipcMain,screen,systemPreferences,safeStorage,dialog,shell}=require('electron');
const {Bonjour}=require('bonjour-service');
const path=require('node:path');
const {pathToFileURL}=require('node:url');
const {execFile,execFileSync}=require('node:child_process');
const {promisify}=require('node:util');
const {loadConfig,saveConfig}=require('./config.cjs');
const {sendSelection,createReceiver,discoveredPeer}=require('./relay.cjs');
const {PairedStore}=require('./paired-store.cjs');
const {PairedController,message:pairedMessage}=require('./paired-controller.cjs');
const {StreamViewer}=require('./stream-viewer.cjs');
const {NetworkCatalog}=require('./network-catalog.cjs');
const {NetworkController}=require('./network-controller.cjs');
const {RoutedStore}=require('./routed-store.cjs');
const {createClientIdentity}=require('./client-identity.cjs');
const {FileController,message:fileMessage}=require('./file-controller.cjs');
const {DesktopTerminal}=require('./terminal-window.cjs');
const {BitrateController,message:bitrateMessage}=require('./bitrate-controller.cjs');
const {DisplayController,message:displayMessage}=require('./display-controller.cjs');
const {PrivacyController,message:privacyMessage}=require('./privacy-controller.cjs');
const {AudioMuteController,message:audioMuteMessage}=require('./audio-mute-controller.cjs');
const {SessionLockController,message:sessionLockMessage}=require('./session-lock-controller.cjs');
const {ClipboardSync,message:clipboardMessage}=require('./clipboard-sync.cjs');
const {WakeController,message:wakeMessage}=require('./wake-controller.cjs');
const {HostPermissionController,message:hostPermissionMessage}=require('./host-permission-controller.cjs');
const {HostController,message:hostMessage}=require('./host-controller.cjs');
const {HostNotices}=require('./host-notices.cjs');
const {LoginStartup}=require('./login-startup.cjs');
const {AiController}=require('../ai-controller.cjs');
const {AiServer}=require('../ai-server.cjs');
let appUpdates;
let developmentInfo;
try { developmentInfo = require('../development-build.json'); } catch {}
app.setName('ClipRelay');
app.setPath('userData',path.join(app.getPath('appData'),'ClipRelay'));
let tray,bonjour,service,receiver,chooser,scanning=0,config,legacyChanging=false,paired,viewer,network,files,terminal,bitrate,displays,privacy,audioMute,sessionLock,wake,clipboardSync,hostPermissions,host,hostNotices,ai,aiServer,aiError,permissionQuit=false,permissionQuitReady=false;
const windows=new Map();
const page=path.join(__dirname,'ui.html');const pageURL=pathToFileURL(page).href;
const pairedSnapshot=()=>{bitrate.reconcile();displays.reconcile();privacy.reconcile();audioMute.reconcile();sessionLock.reconcile();wake.reconcile();clipboardSync.reconcile();return {...paired.snapshot(),viewer:viewer.snapshot(),network:network.snapshot(),files:files.snapshot(),bitrate:bitrate.snapshot(),displays:displays.snapshot(),privacy:privacy.snapshot(),audioMute:audioMute.snapshot(),sessionLock:sessionLock.snapshot(),wake:wake.snapshot(),clipboardSync:clipboardSync.snapshot()};};
if(!app.requestSingleInstanceLock())app.quit();
else{
  app.on('window-all-closed',()=>{});
  app.on('before-quit',event=>{
    if((!hostPermissions && !host && !aiServer) || permissionQuitReady)return;
    event.preventDefault();if(permissionQuit)return;permissionQuit=true;
    clipboardSync?.close();hostNotices?.close();
    const closeAi=()=>{
      if(!aiServer)return Promise.resolve();
      let timer;
      return Promise.race([
        Promise.resolve().then(()=>aiServer.close()).catch(()=>{}),
        new Promise(resolve=>{timer=setTimeout(resolve,5000);timer?.unref?.();})
      ]).finally(()=>{if(typeof clearTimeout==='function')clearTimeout(timer);});
    };
    // Electron assigns its native quitting flag after before-quit returns.
    // Retrying from cleanup microtasks can reenter that cancelled event and
    // leave closed windows with a live process. Resume on the next event turn.
    Promise.all([hostPermissions?.close(),host?.close(),closeAi()]).then(()=>setImmediate(()=>{permissionQuitReady=true;app.quit();}));
  });
  app.whenReady().then(start).catch(error=>{require('electron').dialog.showErrorBox('ClipRelay',error.code==='EADDRINUSE'?'ClipRelay 端口已被占用。请先停用 Hammerspoon 中的 ClipRelay，再重新打开。':error.message);app.quit();});
  app.on('will-quit',()=>{scanning++;void aiServer?.close();clipboardSync?.close();wake?.close();sessionLock?.close();audioMute?.close();privacy?.close();displays?.close();bitrate?.close();terminal?.close();files?.close();viewer?.stop();paired?.close();network?.close();globalShortcut.unregisterAll();receiver?.close();service?.stop();bonjour?.destroy();tray?.destroy();});
}
function openWindow(kind,data,options){
  const window=new BrowserWindow({frame:false,show:false,resizable:false,skipTaskbar:true,backgroundColor:'#00000000',transparent:true,webPreferences:{preload:path.join(__dirname,'preload.cjs'),nodeIntegration:false,contextIsolation:true,sandbox:true},...options});
  const id=window.webContents.id;
  windows.set(id,{window,kind,data});
  window.webContents.setWindowOpenHandler(()=>({action:'deny'}));window.webContents.on('will-navigate',event=>event.preventDefault());
  if(kind==='host-permissions')window.webContents.on('render-process-gone',()=>{void hostPermissions?.releaseWindow();});
  if(kind==='host')window.webContents.on('render-process-gone',()=>host?.releaseWindow());
  if(kind==='paired')for(const event of ['did-start-loading','render-process-gone'])window.webContents.on(event,()=>clipboardSync?.cancelReceive());
  window.on('closed',()=>{windows.delete(id);if(kind==='host-permissions')void hostPermissions?.releaseWindow();if(kind==='host')host?.releaseWindow();if(kind==='paired'){clipboardSync?.cancelReceive();paired?.cancelPair();network?.cancelPair();files?.releaseWindow();}});
  window.once('ready-to-show',()=>{if(kind==='alert')window.showInactive();else window.show();});
  window.loadFile(page,{query:{kind}});return window;
}
function alert(message){
  if(!app.isReady())return;
  const area=screen.getPrimaryDisplay().workArea;
  const width=Math.min(area.width-60,Math.max(300,message.length*27+48));
  const window=openWindow('alert',{message},{width,height:82,x:Math.round(area.x+(area.width-width)/2),y:Math.round(area.y+area.height/2-41),alwaysOnTop:true,focusable:false});
  setTimeout(()=>{if(!window.isDestroyed())window.close();},2000);
}
function publish(){
  service?.stop();service=null;if(!config.discoveryEnabled || config.legacyEnabled!==true || !receiver?.listening)return;
  service=bonjour.publish({name:config.deviceName,type:'cliprelay',protocol:'tcp',port:config.localPort || 47632,txt:{id:config.deviceId,version:'1',platform:'macos',auth:config.accessToken?'required':'none'}});
  service.on('error',error=>alert('ClipRelay 局域网声明失败：'+error.message));
}
function showHostWindow(kind){
  const existing=[...windows.values()].find(entry=>entry.kind===kind);
  if(existing){existing.window.show();existing.window.focus();return;}
  return openWindow(kind,{},kind==='host'?{width:620,height:640,vibrancy:'popover'}:{width:520,height:440,vibrancy:'popover'});
}
function showDesktopWindow(kind,openPairForm=false){
  const existing=[...windows.values()].find(entry=>entry.kind===kind);
  if(existing){
    if(existing.window.isMinimized())existing.window.restore();
    existing.window.show();
    existing.window.focus();
    if(openPairForm){
      existing.data.openPairForm=true;
      existing.window.webContents.send('mac:add-device');
    }
    return;
  }
  openWindow(kind,{openPairForm},{width:kind==='center'?1160:920,height:754,minWidth:540,minHeight:500,frame:kind!=='center',resizable:true,transparent:false,backgroundColor:'#ffffff'});
}
let trayMenu;
function menu(){
  const selected=paired?.store.selected(),status=({connected:'已连接',connecting:'连接中',paused:'已暂停',offline:'等待重连'})[paired?.status] || '需重新配对';
  const hostState=host?.snapshot(),pending=(hostState?.requests || []).filter(request=>request.state==='waiting' && request.expires>Date.now()/1000).length;
  const hosting=({running:'已启动',starting:'正在启动',stopping:'正在停止',failed:'需检查权限或连接',closed:'正在退出'})[hostState?.phase] || '已停止';
  tray.setTitle(pending?`ClipRelay · ${pending} 个待确认`:'ClipRelay');
  trayMenu=Menu.buildFromTemplate([
    {label:selected?`${selected.name} · ${status}`:'ClipRelay · 后台运行中',enabled:false},
    {label:'远程控制…',click:()=>showDesktopWindow('paired')},
    {label:`本机远程访问：${hosting}${pending?` · ${pending} 个待确认`:''}`,enabled:false},
    {type:'separator'},
    {label:`快捷键：${config.hotkey || 'Control+Alt+G'}`,enabled:false},
    {label:'选择发送目标…',click:scan},
    {label:developmentInfo?'开发版说明…':'检查更新…',click:()=>appUpdates?.open()},
    {type:'separator'},{label:'退出 ClipRelay',role:'quit'}
  ]);
}
function createTray(){
  tray=new Tray(nativeImage.createEmpty());
  menu();
  const showMenu=()=>tray.popUpContextMenu(trayMenu);
  tray.on('click',event=>{
    if(event.ctrlKey)showMenu();
    else showDesktopWindow('center');
  });
  tray.on('right-click',showMenu);
}
async function startReceiver(){
  if(config.legacyEnabled!==true || receiver?.listening)return;
  receiver=createReceiver({clipboard,getConfig:()=>config,withClipboard:operation=>paired.withClipboard(operation),onClipboardApplied:()=>clipboardSync?.externalApplied(),notify:(title,body)=>new Notification({title,body}).show()});
  const current=receiver;
  await new Promise((resolve,reject)=>{
    current.once('error',reject);
    current.listen(config.localPort || 47632,()=>{current.removeListener('error',reject);current.on('error',error=>alert('旧版接收失败：'+error.message));resolve();});
  });
}
async function setLegacy(enabled){
  if(legacyChanging)return;legacyChanging=true;menu();
  try{
    config.legacyEnabled=enabled===true;saveConfig(app.getPath('userData'),config);
    if(config.legacyEnabled)await startReceiver();
    else if(receiver){const previous=receiver;receiver=null;previous.closeAllConnections();await new Promise(resolve=>previous.close(resolve));}
    alert(config.legacyEnabled?'旧版收发已开启：文本和密钥以明文传输':'旧版收发已关闭');
  }catch(error){config.legacyEnabled=false;receiver?.close();receiver=null;saveConfig(app.getPath('userData'),config);alert('旧版接收无法开启：'+error.message);}
  finally{legacyChanging=false;publish();menu();}
}
async function scan(){
  const current=++scanning;const choices=new Map();
  const browser=bonjour.find({type:'cliprelay',protocol:'tcp'},service=>{const peer=discoveredPeer(service,config.deviceId);if(peer)choices.set(peer.id,peer);});
  await new Promise(resolve=>setTimeout(resolve,2600));browser.stop();if(current!==scanning)return;
  const peers=[...choices.values()].sort((a,b)=>Buffer.compare(Buffer.from(a.text),Buffer.from(b.text)));
  if(!peers.length){alert('未发现其他 ClipRelay 设备');return;}
  if(chooser && !chooser.isDestroyed())chooser.close();
  const area=screen.getDisplayNearestPoint(screen.getCursorScreenPoint()).workArea;
  const width=Math.round(area.width*0.4);
  const window=openWindow('chooser',{peers},{width,height:514,x:Math.round(area.x+(area.width-width)/2),y:Math.round(area.y+(area.height-514)/2),vibrancy:'sidebar',alwaysOnTop:true});
  chooser=window;window.setAlwaysOnTop(true,'main-menu',3);
  window.on('blur',()=>{if(!window.isDestroyed())window.close();});
}
function select(peer,token){
  config.peer=peer.address;config.peerPort=peer.port;config.peerToken=token;
  saveConfig(app.getPath('userData'),config);paired.selectLegacy();menu();alert('已选择旧版目标：'+peer.text);
}
async function start(){
  await require('../lifecycle.cjs').initialize(app,{development:!!developmentInfo,sourceRoot:developmentInfo?.sourceRoot||null});
  appUpdates=require('./updates.cjs').initialize({app,dialog,Notification,net:require('electron').net,shell,BrowserWindow,development:!!developmentInfo});
  if(developmentInfo) require('../development.cjs').install({app,root:path.join(developmentInfo.sourceRoot,'windows'),source:path.resolve(__dirname,'..')});
  app.dock?.hide();
  hostPermissions=new HostPermissionController({directory:__dirname,openSettings:url=>shell.openExternal(url)});
  config=loadConfig(app.getPath('userData'),{hostname:()=>{
    try{return execFileSync('/usr/sbin/scutil',['--get','ComputerName'],{encoding:'utf8'}).trim();}catch{return 'Mac';}
  }});
  const localName=Array.from(String(config.deviceName || 'Mac').replace(/[\r\n\0]/g,'')).slice(0,32).join('') || 'Mac';
  hostNotices=new HostNotices({Notification,active:()=>!permissionQuit && host?.snapshot().phase==='running',open:()=>showHostWindow('host')});
  host=new HostController({directory:__dirname,stateDirectory:path.join(app.getPath('userData'),'host'),safeStorage,localName,
    loginStartup:new LoginStartup({app}),
    autoStart:config.hostAutoStart===true,
    autoApprovePairing:true,
    saveAutoStart:enabled=>{const next={...config,hostAutoStart:enabled};saveConfig(app.getPath('userData'),next);config=next;},
    onPairingRequest:notice=>hostNotices.show(notice),onUpdate:value=>{
      if(value.phase!=='running' || (!value.error && !value.requests.some(request=>request.state==='waiting' && request.expires>Date.now()/1000)))hostNotices.withdraw();
      if(tray)menu();
    }});
  const directory=path.join(app.getPath('userData'),'paired');
  const base=new PairedStore(directory,safeStorage,{legacySelected:config.legacyEnabled===true,generate:createClientIdentity});
  network=new NetworkController({catalog:new NetworkCatalog(path.join(directory,'network'),safeStorage),store:base,directory:path.join(__dirname,'network-helper'),localName,
    canPair:()=>!paired?.pairController,onUpdate:()=>{paired?.reconcileRoutes();viewer?.reconcile();files?.reconcile();terminal?.reconcile();wake?.reconcile();clipboardSync?.reconcile();if(tray)menu();}});
  const store=new RoutedStore(base,id=>network.route(id),id=>network.streamPolicy(id));
  viewer=new StreamViewer({directory:path.join(__dirname,'stream-viewer'),store,
    requestLiveBitrate:budgetKbps=>{const snap=bitrate?.snapshot();if(!snap?.canApply)return false;bitrate.apply({viewId:snap.viewId,budgetKbps});return true;},
    onUpdate:()=>{bitrate?.reconcile();displays?.reconcile();privacy?.reconcile();audioMute?.reconcile();sessionLock?.reconcile();clipboardSync?.reconcile();}});
  bitrate=new BitrateController({store,viewer});
  displays=new DisplayController({store,viewer});
  privacy=new PrivacyController({store,viewer});
  audioMute=new AudioMuteController({store,viewer});
  sessionLock=new SessionLockController({store,viewer});
  wake=new WakeController({store,directory:path.join(directory,'wake')});
  files=new FileController({store,directory:path.join(directory,'files'),dialog,shell});
  terminal=new DesktopTerminal({store,BrowserWindow,ipcMain,clipboard,withClipboard:operation=>paired.withClipboard(operation)});
  paired=new PairedController({store,clipboard,ClipboardItem,nativeImage,localName,copySelection:()=>promisify(execFile)(path.join(__dirname,'copy-selection'),[]),onClipboardApplied:()=>clipboardSync?.externalApplied(),notify:(title,body)=>new Notification({title,body}).show(),onUpdate:()=>{viewer?.reconcile(paired?.status);files?.reconcile(paired?.status);terminal?.reconcile(paired?.status);wake?.reconcile();clipboardSync?.reconcile();if(tray)menu();}});
  clipboardSync=new ClipboardSync({store,viewer,paired,nativeImage,powerMonitor});
  await startReceiver();
  bonjour=new Bonjour({},error=>alert('ClipRelay 局域网声明失败：'+error.message));
  createTray();publish();
  paired.start();
  network.reconcile();
  ai=new AiController({getClient:()=>({paired,network,direct:{busy:false}}),directory:{snapshot:()=>({devices:[],error:'',refreshing:false})}});
  aiServer=new AiServer({directory:app.getPath('userData'),controller:ai});
  void aiServer.start().catch(error=>{aiError=error?.code||'AI_UNAVAILABLE';});
  ipcMain.handle('mac:request',async(event,action,data)=>{
    const entry=windows.get(event.sender.id);
    if(!entry || event.senderFrame!==event.sender.mainFrame || !event.senderFrame.url.startsWith(pageURL+'?'))throw new Error('Unknown renderer');
    if(Buffer.byteLength(JSON.stringify(data ?? {}))>32768)throw new Error('Invalid request');
    if(entry.kind==='center'){
      if(event.senderFrame.url!==pageURL+'?kind=center')throw new Error('Unknown renderer');
      if(action==='initial'){
        const state=paired.snapshot();
        return {deviceName:config.deviceName,hotkey:config.hotkey || 'Control+Alt+G',hosts:state.hosts,
          status:state.status,legacySelected:state.legacySelected,legacyPeer:config.legacyEnabled?config.peer:null,
          legacyEnabled:config.legacyEnabled,development:!!developmentInfo};
      }
      if(action==='open-pairing')return showDesktopWindow('paired',true);
      if(action==='open-remote')return showDesktopWindow('paired');
      if(action==='open-host')return void showHostWindow('host');
      if(action==='open-permissions')return void showHostWindow('host-permissions');
      if(action==='open-updates')return appUpdates.open();
      if(action==='scan' && config.legacyEnabled)return scan();
      if(action==='select-target'){
        const id=data?.id;
        if(id===null)paired.select(null);
        else if(id==='legacy' && config.legacyEnabled && config.peer)paired.selectLegacy();
        else{
          const peer=paired.store.hosts().find(host=>host.id===id);
          if(!peer)throw new Error('设备列表已更改，请重新选择');
          if(!peer.enabled)paired.enable(id,true);
          paired.select(id);
        }
        return;
      }
      if(action==='minimize')return entry.window.minimize();
      if(action==='maximize')return entry.window.isMaximized()?entry.window.unmaximize():entry.window.maximize();
      if(action==='cancel')return entry.window.close();
      throw new Error('Unknown action');
    }
    if(action==='initial')return entry.kind==='paired'?{...pairedSnapshot(),openPairForm:entry.data.openPairForm===true}:entry.kind==='host-permissions'?hostPermissions.snapshot():entry.kind==='host'?host.snapshot():entry.data;
    if(action==='cancel'){entry.window.close();return;}
    if(['clipboard-set-enabled','clipboard-resume','clipboard-receive'].includes(action) &&
      (entry.kind!=='paired' || event.sender!==entry.window.webContents || event.senderFrame.url!==pageURL+'?kind=paired'))throw new Error('Unknown renderer');
    if(entry.kind==='host-permissions'){
      try{return await hostPermissions.action(action,data);}catch(error){throw new Error(hostPermissionMessage(error));}
    }
    if(entry.kind==='host'){
      if(action==='host-open-permissions'){showHostWindow('host-permissions');return;}
      try{return await host.action(action,data);}catch(error){throw new Error(hostMessage(error));}
    }
    if(entry.kind==='paired'){
      try{
        if(action==='paired-status')return pairedSnapshot();
        if(['clipboard-set-enabled','clipboard-resume','clipboard-receive'].includes(action)){
          try{
            if(action==='clipboard-set-enabled')clipboardSync.setEnabled(data);
            else if(action==='clipboard-resume')clipboardSync.resume(data);
            else await clipboardSync.receive(data,()=>windows.get(event.sender.id)===entry && !entry.window.isDestroyed() && event.senderFrame===entry.window.webContents.mainFrame && event.senderFrame.url===pageURL+'?kind=paired');
          }catch(error){throw Object.assign(new Error(clipboardMessage(error)),{clipboardMessage:true});}
          return pairedSnapshot();
        }
        if(action==='bitrate-apply'){try{bitrate.apply(data);}catch(error){throw Object.assign(new Error(bitrateMessage(error)),{bitrateMessage:true});}return pairedSnapshot();}
        if(action==='display-select'){try{displays.apply(data);}catch(error){throw Object.assign(new Error(displayMessage(error)),{displayMessage:true});}return pairedSnapshot();}
        if(action==='input-set-paused'){try{displays.setInput(data);}catch(error){throw Object.assign(new Error(displayMessage(error)),{displayMessage:true});}return pairedSnapshot();}
        if(action==='privacy-set-enabled'){try{privacy.setEnabled(data);}catch(error){throw Object.assign(new Error(privacyMessage(error)),{privacyMessage:true});}return pairedSnapshot();}
        if(action==='audio-mute-set-enabled'){try{audioMute.setEnabled(data);}catch(error){throw Object.assign(new Error(audioMuteMessage(error)),{audioMuteMessage:true});}return pairedSnapshot();}
        if(action==='session-lock-set-enabled'){try{sessionLock.setEnabled(data);}catch(error){throw Object.assign(new Error(sessionLockMessage(error)),{sessionLockMessage:true});}return pairedSnapshot();}
        if(typeof action==='string'&&action.startsWith('wake-')){try{wake.action(action,data);}catch(error){throw Object.assign(new Error(wakeMessage(error)),{wakeMessage:true});}return pairedSnapshot();}
        if(typeof action==='string' && action.startsWith('files-')){try{await files.action(action,data,entry.window);}catch(error){throw Object.assign(new Error(fileMessage(error)),{fileMessage:true});}return pairedSnapshot();}
        if(action==='pair-start'){if(network.pairAbort)throw Object.assign(new Error(),{code:'PAIRING_BUSY'});paired.startPair(data);return pairedSnapshot();}
        if(action==='pair-cancel')paired.cancelPair();
        else if(action==='paired-select')paired.select(data?.id);
        else if(action==='paired-enable')paired.enable(data?.id,data?.enabled);
        else if(action==='paired-remove'){const host=paired.store.hosts().find(host=>host.id===data?.id);if(host?.networkId)network.remove(host.networkId);else paired.remove(data?.id);}
        else if(action==='network-claim')network.claim(data?.code);
        else if(action==='network-cancel')network.cancelPair();
        else if(action==='network-pair')network.pairSaved(data?.id);
        else if(action==='network-enable')network.enable(data?.id,data?.enabled);
        else if(action==='network-remove')network.remove(data?.id);
        else if(action==='viewer-open')await viewer.open(data);
        else if(action==='viewer-stop')viewer.stop();
        else if(action==='terminal-open')terminal.open();
        else if(action==='paired-send'){const sent=await paired.sendCurrent();return {message:sent?'已加密发送':'没有可发送的内容'};}
        else throw new Error('Unknown action');
        network.reconcile();paired.reconcileRoutes();viewer.reconcile();files.reconcile();terminal.reconcile();return pairedSnapshot();
      }catch(error){throw new Error(error.clipboardMessage||error.fileMessage||error.bitrateMessage||error.displayMessage||error.privacyMessage||error.audioMuteMessage||error.sessionLockMessage||error.wakeMessage?error.message:pairedMessage(error));}
    }
    if(action==='select' && entry.kind==='chooser'){
      const peer=entry.data.peers.find(value=>value.id===data.id);if(!peer)throw new Error('Unknown device');
      entry.window.close();
      if(peer.requiresAuth)openWindow('token',{peer,token:config.peerToken},{width:420,height:210,alwaysOnTop:true,vibrancy:'popover'});
      else select(peer,'');
      return;
    }
    if(action==='save' && ['token','receiver-token'].includes(entry.kind) && typeof data.token==='string'){
      if(data.token.length>4096 || /[\r\n]/.test(data.token))throw new Error('Invalid token');
      if(entry.kind==='receiver-token'){config.accessToken=data.token.trim();saveConfig(app.getPath('userData'),config);publish();menu();entry.window.close();return;}
      select(entry.data.peer,data.token);entry.window.close();return;
    }
    throw new Error('Unknown action');
  });
  systemPreferences.isTrustedAccessibilityClient(false);
  globalShortcut.register(config.hotkey || 'Control+Alt+G',()=>{
    if(paired.store.data.legacySelected!==true){paired.sendCurrent(true).catch(error=>alert(pairedMessage(error)));return;}
    if(config.legacyEnabled!==true){alert('旧版收发已关闭，请选择配对电脑或明确开启兼容');return;}
    paired.withClipboard(()=>sendSelection({clipboard,config,active:()=>!paired.closed && paired.store.data.legacySelected===true,copySelection:()=>promisify(execFile)(path.join(__dirname,'copy-selection'),[])})).catch(()=>{});
  });
  alert('ClipRelay 已启动');
  await host.launch();
}
