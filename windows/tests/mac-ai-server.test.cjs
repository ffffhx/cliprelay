'use strict';
const test=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const net=require('node:net');
const os=require('node:os');
const path=require('node:path');
const vm=require('node:vm');
const {EventEmitter}=require('node:events');
const {once}=require('node:events');
const {pathToFileURL}=require('node:url');
const {AiController}=require('../electron/ai-controller.cjs');
const {AiServer}=require('../electron/ai-server.cjs');

async function cliConnect(endpointFile,extra={}){
  const endpoint=JSON.parse(fs.readFileSync(endpointFile,'utf8'));
  const socket=net.createConnection(endpoint.address);
  socket.setEncoding('utf8');
  const pending=new Map();
  let seq=0,buffer='';
  socket.on('error',()=>{});
  socket.on('data',chunk=>{
    buffer+=chunk;
    let at;
    while((at=buffer.indexOf('\n'))>=0){
      const reply=JSON.parse(buffer.slice(0,at));
      buffer=buffer.slice(at+1);
      const resolve=pending.get(reply.id);
      pending.delete(reply.id);
      resolve?.(reply);
    }
  });
  await once(socket,'connect');
  const call=message=>new Promise(resolve=>{
    const id=++seq;
    pending.set(id,resolve);
    socket.write(JSON.stringify({id,...message})+'\n');
  });
  const hello=await call({token:endpoint.token,client:'cli',...extra});
  return {endpoint,hello,call,close:()=>socket.destroy()};
}

test('AiServer writes 0600 endpoint and socket, cleans stale sockets on start, preserves live sockets, and cleans up on close',async t=>{
  if(process.platform==='win32')return;
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'cr-mac-ai-'));
  t.after(()=>fs.rmSync(dir,{recursive:true,force:true}));

  // Create a real stale Unix socket (listen then destroy FD via unlink? No: bind a server then close its fd?
  // Binding a dummy socket server and exiting/closing unlinks it in Node, so create a stale socket by binding in a short child that exits via SIGKILL.)
  const stalePath=path.join(dir,'ai-0123456789abcdef.sock');
  const {spawnSync}=require('node:child_process');
  const killed=spawnSync(process.execPath,['-e',`const net=require('node:net');const s=net.createServer();s.listen(${JSON.stringify(stalePath)},()=>process.kill(process.pid,'SIGKILL'));`],{stdio:'ignore',timeout:5000});
  assert.equal(killed.signal,'SIGKILL');
  assert.equal(fs.lstatSync(stalePath).isSocket(),true,'fixture must create an actual stale Unix socket');

  // Create a LIVE socket that shares the naming pattern — must NOT be unlinked.
  const livePath=path.join(dir,'ai-fedcba9876543210.sock');
  const liveServer=net.createServer();
  await new Promise(resolve=>liveServer.listen(livePath,resolve));
  t.after(()=>new Promise(resolve=>liveServer.close(()=>resolve())));

  let controllerClosed=0;
  const controller={
    devices:async()=>({devices:[{id:'paired:win1',name:'Office PC',connectable:true}]}),
    connect:async(_owner,deviceId)=>({session:'a'.repeat(32),deviceId,name:'Office PC',capabilities:{windows:true,profilepilot:true}}),
    execute:async(_owner,params)=>({requestId:'b'.repeat(32),result:{echo:params.operation}}),
    disconnect:async()=>({closed:true}),
    heartbeat:async()=>true,
    release:async()=>{},
    close:async()=>{controllerClosed++;}
  };
  const server=new AiServer({directory:dir,controller});
  await server.start();
  t.after(async()=>{await server.close();});

  // Stale socket was cleaned up; live socket was preserved.
  assert.equal(fs.existsSync(stalePath),false,'stale Unix socket should be removed on startup');
  assert.equal(fs.existsSync(livePath),true,'active Unix socket must never be removed');

  // Permissions check: 0600 on both ai-endpoint.json and the Unix domain socket.
  assert.equal(fs.lstatSync(server.file).mode&0o777,0o600);
  assert.equal(fs.lstatSync(server.address).mode&0o777,0o600);
  const endpoint=JSON.parse(fs.readFileSync(server.file,'utf8'));
  assert.equal(endpoint.protocol,1);
  assert.equal(endpoint.address,server.address);
  assert.match(endpoint.token,/^[a-f0-9]{64}$/);
  assert.equal(endpoint.pid,process.pid);

  // Auth rejection check.
  const bad=net.createConnection(server.address);
  await once(bad,'connect');
  bad.write(JSON.stringify({id:1,token:'0'.repeat(64),client:'cli'})+'\n');
  await once(bad,'close');

  // Full CLI protocol over Unix socket.
  const client=await cliConnect(server.file);
  assert.equal(client.hello.ok,true);
  assert.equal(client.hello.result.cliLeaseProtocol,1);
  const devices=await client.call({method:'devices'});
  assert.equal(devices.ok,true);
  assert.deepEqual(devices.result.devices,[{id:'paired:win1',name:'Office PC',connectable:true}]);
  const connected=await client.call({method:'connect',params:{deviceId:'paired:win1',leaseSeconds:120}});
  assert.equal(connected.ok,true);
  assert.equal(connected.result.session,'a'.repeat(32));
  assert.match(connected.result.leaseToken,/^[a-f0-9]{64}$/);
  client.close();

  // Re-attach using leaseToken and disconnect.
  const resumed=await cliConnect(server.file,{session:connected.result.session,leaseToken:connected.result.leaseToken});
  assert.equal(resumed.hello.ok,true);
  const execReply=await resumed.call({method:'execute',params:{session:connected.result.session,operation:'windows'}});
  assert.equal(execReply.ok,true);
  assert.equal(execReply.result.result.echo,'windows');
  const closedReply=await resumed.call({method:'disconnect',params:{session:connected.result.session}});
  assert.equal(closedReply.ok,true);
  resumed.close();

  // Shutdown cleans up both socket and ai-endpoint.json.
  const socketFile=server.address;
  await server.close();
  assert.equal(controllerClosed,1);
  assert.equal(fs.existsSync(socketFile),false,'Unix socket should be removed on close');
  assert.equal(fs.existsSync(server.file),false,'ai-endpoint.json should be removed on close');
});

test('AiServer falls back to tmpdir socket when userData directory path is too long for POSIX sun_path',async t=>{
  if(process.platform==='win32')return;
  const base=fs.mkdtempSync(path.join(os.tmpdir(),'cr-long-'));
  const deep=path.join(base,'a'.repeat(40),'b'.repeat(40),'ClipRelay');
  t.after(()=>fs.rmSync(base,{recursive:true,force:true}));

  const controller={devices:async()=>({devices:[]}),heartbeat:async()=>{},release:async()=>{},close:async()=>{}};
  const server=new AiServer({directory:deep,controller});
  await server.start();
  assert.ok(Buffer.byteLength(server.address)<104,'socket path must stay below macOS 104-byte sun_path limit');
  assert.equal(fs.existsSync(path.join(deep,'ai-endpoint.json')),true);
  const client=await cliConnect(server.file);
  assert.equal(client.hello.ok,true);
  client.close();
  const socketFile=server.address;
  await server.close();
  assert.equal(fs.existsSync(socketFile),false);
  assert.equal(fs.existsSync(server.file),false);
});

test('macOS main.cjs wires AiServer to userData, exposes paired hosts via AiController, and cleans up on before-quit',async t=>{
  if(process.platform==='win32')return;
  const userData=fs.mkdtempSync(path.join(os.tmpdir(),'cr-mac-main-'));
  t.after(()=>fs.rmSync(userData,{recursive:true,force:true}));

  const hostId='d'.repeat(64);
  const pairedHost={id:hostId,clientId:'e'.repeat(32),name:'Windows Workstation',enabled:true,address:'127.0.0.1',port:48789,certificate:'fixture-cert',routeReady:true};
  let ready,quits=0;
  const appEvents=new Map();
  class Window extends EventEmitter{
    constructor(){super();this.webContents=new EventEmitter();this.webContents.id=1;this.webContents.mainFrame={};this.webContents.setWindowOpenHandler=()=>{};}
    loadFile(file,options){this.webContents.mainFrame.url=pathToFileURL(file).href+'?'+new URLSearchParams(options.query);}
    show(){}showInactive(){}isDestroyed(){return false;}close(){this.emit('closed');}
  }
  const app={
    setName(){},setPath(){},getPath:()=>userData,requestSingleInstanceLock:()=>true,
    on:(name,fn)=>appEvents.set(name,fn),quit(){quits++;},isReady:()=>true,dock:{hide(){}},
    whenReady:()=>({then:fn=>{ready=fn();return {catch:cb=>{ready=ready.catch(cb);}};}})
  };
  class Store{constructor(){this.data={legacySelected:false};}selected(){return pairedHost;}hosts(){return [pairedHost];}identity(){return Promise.resolve({cert:'c',key:'k'});}}
  class Network{snapshot(){return {available:true,computers:[],pairing:{state:'idle'}};}reconcile(){}route(){return null;}streamPolicy(){return '';}cancelPair(){}close(){}}
  class Paired{constructor(options){this.store=options.store;this.status='connected';}start(){}snapshot(){return {hosts:[pairedHost],status:'connected',pairing:{state:'idle'}};}cancelPair(){}close(){}reconcileRoutes(){}}
  class Bonjour{publish(){const s=new EventEmitter();s.stop=()=>{};return s;}destroy(){}}
  class Notification extends EventEmitter{show(){}close(){}}
  class Tray extends EventEmitter{setTitle(){}popUpContextMenu(){}}
  const electron={app,Tray,Menu:{buildFromTemplate:items=>items},nativeImage:{createEmpty:()=>({})},globalShortcut:{register(){},unregisterAll(){}},clipboard:{},Notification,BrowserWindow:Window,ipcMain:{handle(){}},screen:{getPrimaryDisplay:()=>({workArea:{x:0,y:0,width:1200,height:800}})},systemPreferences:{isTrustedAccessibilityClient(){}},safeStorage:{},dialog:{showErrorBox:(_,msg)=>assert.fail(msg)}};
  const receiver=new EventEmitter();receiver.listen=(_,cb)=>cb();receiver.listening=true;receiver.close=()=>{};
  const filename=path.resolve(__dirname,'../electron/mac/main.cjs');
  const imports={
    electron,'bonjour-service':{Bonjour},
    './config.cjs':{loadConfig:()=>({peer:'',peerPort:47632,legacyEnabled:false,deviceName:'Mac',discoveryEnabled:false,hostAutoStart:false}),saveConfig(){}},
    './relay.cjs':{sendSelection:async()=>{},createReceiver:()=>receiver,discoveredPeer(){}},
    './paired-store.cjs':{PairedStore:Store},'./paired-controller.cjs':{PairedController:Paired,message:()=>'err'},
    './network-catalog.cjs':{NetworkCatalog:class{}},'./network-controller.cjs':{NetworkController:Network},
    './routed-store.cjs':{RoutedStore:class{constructor(base){return base;}}},'./client-identity.cjs':{createClientIdentity:()=>{}},
    './stream-viewer.cjs':{StreamViewer:class{snapshot(){return {available:false,phase:'idle'};}reconcile(){}stop(){}}},
    './file-controller.cjs':{FileController:class{snapshot(){return {tasks:[]};}reconcile(){}releaseWindow(){}close(){}},message:()=>'err'},
    './terminal-window.cjs':{DesktopTerminal:class{open(){}reconcile(){}close(){}}},
    './clipboard-sync.cjs':{ClipboardSync:class{snapshot(){return {phase:'off'};}reconcile(){}close(){}cancelReceive(){}externalApplied(){}},message:()=>'err'},
    './bitrate-controller.cjs':{BitrateController:class{snapshot(){return {phase:'idle'};}reconcile(){}close(){}},message:()=>'err'},
    './display-controller.cjs':{DisplayController:class{snapshot(){return {phase:'idle'};}reconcile(){}close(){}},message:()=>'err'},
    './privacy-controller.cjs':{PrivacyController:class{snapshot(){return {phase:'idle'};}reconcile(){}close(){}},message:()=>'err'},
    './audio-mute-controller.cjs':{AudioMuteController:class{snapshot(){return {phase:'idle'};}reconcile(){}close(){}},message:()=>'err'},
    './session-lock-controller.cjs':{SessionLockController:class{snapshot(){return {phase:'idle'};}reconcile(){}close(){}},message:()=>'err'},
    './wake-controller.cjs':{WakeController:class{snapshot(){return {phase:'idle'};}reconcile(){}close(){}},message:()=>'err'},
    './host-permission-controller.cjs':{HostPermissionController:class{snapshot(){return {};}releaseWindow(){}async close(){}},message:()=>'err'},
    './host-controller.cjs':{HostController:class{snapshot(){return {available:true,phase:'idle',requests:[]};}async launch(){}releaseWindow(){}async close(){}},message:()=>'err'},
    './host-notices.cjs':{HostNotices:class{show(){}withdraw(){}close(){}}},
    './login-startup.cjs':{LoginStartup:class{}},
    '../lifecycle.cjs':{initialize:async()=>{}},'./updates.cjs':{initialize:()=>({open(){}})},'../development.cjs':{install(){}},
    'node:child_process':{execFile(){},execFileSync:()=>'Mac'},
    '../ai-controller.cjs':{AiController},
    '../ai-server.cjs':{AiServer}
  };
  vm.runInNewContext(fs.readFileSync(filename,'utf8'),{__dirname:path.dirname(filename),require:name=>imports[name]||require(name),setTimeout,clearTimeout,setImmediate,Buffer,URLSearchParams,process},{filename});
  await ready;

  const endpointFile=path.join(userData,'ai-endpoint.json');
  for(let i=0;i<50&&!fs.existsSync(endpointFile);i++)await new Promise(resolve=>setTimeout(resolve,20));
  assert.equal(fs.existsSync(endpointFile),true,'macOS ClipRelay startup must publish ai-endpoint.json in userData');
  assert.equal(fs.lstatSync(endpointFile).mode&0o777,0o600);
  const endpoint=JSON.parse(fs.readFileSync(endpointFile,'utf8'));

  const client=await cliConnect(endpointFile);
  assert.equal(client.hello.ok,true);
  const devices=await client.call({method:'devices'});
  assert.equal(devices.ok,true);
  assert.deepEqual(devices.result.devices,[{id:'paired:'+hostId,name:'Windows Workstation',connectable:true}]);
  client.close();

  // Trigger before-quit and verify both socket and endpoint file are cleaned up before app.quit().
  let prevented=0;
  appEvents.get('before-quit')({preventDefault(){prevented++;}});
  assert.equal(prevented,1);
  for(let i=0;i<50&&quits===0;i++)await new Promise(resolve=>setTimeout(resolve,20));
  assert.equal(quits,1);
  assert.equal(fs.existsSync(endpointFile),false,'before-quit must remove ai-endpoint.json');
  assert.equal(fs.existsSync(endpoint.address),false,'before-quit must remove Unix socket');
});

test('build-macos.cjs bundles ai-server, ai-controller and ai-cli-leases for packaged macOS apps',()=>{
  const source=fs.readFileSync(path.join(__dirname,'../electron/build-macos.cjs'),'utf8');
  for(const file of ['ai-server.cjs','ai-controller.cjs','ai-cli-leases.cjs']){
    assert.ok(source.includes(file),`build-macos.cjs must package ${file}`);
  }
});

test('AiServer close preserves a newer server endpoint file and AiController handles macOS clients without DirectConnection',async t=>{
  if(process.platform==='win32')return;
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'cr-mac-replace-'));
  t.after(()=>fs.rmSync(dir,{recursive:true,force:true}));
  const hosts=[
    {id:'1'.repeat(64),name:'Ready PC',enabled:true,routeReady:true},
    {id:'2'.repeat(64),name:'Offline Overlay PC',enabled:true,routeReady:false}
  ];
  const controller=new AiController({
    getClient:()=>({paired:{store:{hosts:()=>hosts,identity:async()=>({cert:'c',key:'k'})}},network:{}}),
    directory:{snapshot:()=>({devices:[]})}
  });
  const listed=await controller.devices();
  assert.deepEqual(listed.devices,[
    {id:'paired:'+'1'.repeat(64),name:'Ready PC',connectable:true},
    {id:'paired:'+'2'.repeat(64),name:'Offline Overlay PC',connectable:false}
  ]);

  const first=new AiServer({directory:dir,controller:{devices:async()=>({devices:[]}),heartbeat:async()=>{},release:async()=>{},close:async()=>{}}});
  const second=new AiServer({directory:dir,controller:{devices:async()=>({devices:[]}),heartbeat:async()=>{},release:async()=>{},close:async()=>{}}});
  await first.start();
  await second.start();
  t.after(async()=>{await first.close();await second.close();});
  await first.close();
  assert.equal(fs.existsSync(second.file),true,'closing an older server must not delete the newer server endpoint');
  assert.equal(JSON.parse(fs.readFileSync(second.file,'utf8')).token,second.token);
  await second.close();
  assert.equal(fs.existsSync(second.file),false);
});
