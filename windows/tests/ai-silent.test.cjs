'use strict';
const test=require('node:test');
const assert=require('node:assert/strict');
const crypto=require('node:crypto');
const fs=require('node:fs');
const https=require('node:https');
const net=require('node:net');
const os=require('node:os');
const path=require('node:path');
const {execFileSync}=require('node:child_process');
const {once}=require('node:events');
const {AiController}=require('../electron/ai-controller.cjs');
const {AiServer}=require('../electron/ai-server.cjs');
const {computeSilentTimeoutMs,requestSilent}=require('../electron/ai-silent.cjs');

function makeSelfSigned(cn){
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'cr-silent-tls-'));
  const keyPath=path.join(dir,'key.pem');
  const certPath=path.join(dir,'cert.pem');
  try{
    execFileSync('openssl',[
      'req','-x509','-newkey','ec','-pkeyopt','ec_paramgen_curve:prime256v1',
      '-nodes','-keyout',keyPath,'-out',certPath,'-days','1','-subj',`/CN=${cn}`
    ],{stdio:'ignore'});
    return {
      key:fs.readFileSync(keyPath,'utf8'),
      cert:fs.readFileSync(certPath,'utf8')
    };
  }finally{
    fs.rmSync(dir,{recursive:true,force:true});
  }
}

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

test('computeSilentTimeoutMs scales dynamically up to 135s cap',()=>{
  assert.equal(computeSilentTimeoutMs('exec',{timeoutMs:120000}),135000);
  assert.equal(computeSilentTimeoutMs('exec',{timeoutMs:30000}),45000);
  assert.equal(computeSilentTimeoutMs('exec',{}),45000);
  assert.equal(computeSilentTimeoutMs('file.read',{}),35000);
});

test('AiServer advertises silentProtocol=1, enforces 64KiB pre-auth cap, allows large authenticated file.write, and runs lease-free silent calls',async t=>{
  if(process.platform==='win32')return;
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'cr-ai-silent-'));
  t.after(()=>fs.rmSync(dir,{recursive:true,force:true}));

  const received=[];
  const hostId='a'.repeat(64);
  const hosts=[{id:hostId,name:'WinHost',enabled:true,address:'127.0.0.1',port:48789,certificate:'fixture',routeReady:true}];
  const controller=new AiController({
    getClient:()=>({
      paired:{store:{hosts:()=>hosts,identity:async()=>({cert:'c',key:'k'})}},
      network:{}
    }),
    directory:{snapshot:()=>({devices:[]})},
    request:async()=>({ok:true,instance:'1'.repeat(32),result:{windows:true}}),
    requestSilent:async(_host,_identity,body)=>{
      received.push(body);
      if(body.params?.triggerConflict){
        const err=Object.assign(new Error('SILENT_CONFLICT'),{code:'SILENT_CONFLICT',result:{actualSha256:'b'.repeat(64)}});
        throw err;
      }
      return {ok:true,protocol:1,instance:'2'.repeat(32),result:{op:body.op,size:body.params?.content?.length||0}};
    }
  });

  const server=new AiServer({directory:dir,controller});
  await server.start();
  t.after(()=>server.close());

  // Pre-auth > 64 KiB must STILL destroy the socket immediately (Protect B).
  const oversizedPreAuth=net.createConnection(server.address);
  await once(oversizedPreAuth,'connect');
  oversizedPreAuth.write('x'.repeat(70000));
  await once(oversizedPreAuth,'close');

  // Authenticated hello advertises silentProtocol: 1.
  const cli=await cliConnect(server.file);
  t.after(()=>cli.close());
  assert.equal(cli.hello.ok,true);
  assert.equal(cli.hello.result.protocol,1);
  assert.equal(cli.hello.result.cliLeaseProtocol,1);
  assert.equal(cli.hello.result.silentProtocol,1);

  // Lease-free silent capabilities call via --device without ever calling connect().
  const cap=await cli.call({method:'silent',params:{deviceId:'paired:'+hostId,op:'capabilities'}});
  assert.equal(cap.ok,true);
  assert.equal(cap.result.protocol,1);
  assert.equal(server.cli.entries.size,0,'silent call must never create a GUI takeover lease');

  // Large authenticated file.write (> 64 KiB, 300 KiB content) succeeds over AiServer socket.
  const bigContent='Z'.repeat(300*1024);
  const written=await cli.call({method:'silent',params:{deviceId:'paired:'+hostId,op:'file.write',params:{path:'C:\\tmp\\big.txt',content:bigContent}}});
  assert.equal(written.ok,true);
  assert.equal(written.result.result.size,bigContent.length);

  // SILENT_CONFLICT forwards actualSha256 payload cleanly.
  const conflict=await cli.call({method:'silent',params:{deviceId:'paired:'+hostId,op:'file.write',params:{path:'C:\\tmp\\a.txt',content:'x',triggerConflict:true}}});
  assert.equal(conflict.ok,false);
  assert.equal(conflict.code,'SILENT_CONFLICT');
  assert.equal(conflict.result.actualSha256,'b'.repeat(64));

  // Exec supports 256 KiB raw stdinBase64 (up to 512 KiB JSON), while > 512 KiB is rejected.
  const largeStdinExec=await cli.call({method:'silent',params:{deviceId:'paired:'+hostId,op:'exec',params:{argv:['echo'],stdinBase64:'A'.repeat(90000)}}});
  assert.equal(largeStdinExec.ok,true);
  const tooBigExec=await cli.call({method:'silent',params:{deviceId:'paired:'+hostId,op:'exec',params:{stdinBase64:'a'.repeat(540000)}}});
  assert.equal(tooBigExec.ok,false);
  assert.equal(tooBigExec.code,'SILENT_REQUEST_TOO_LARGE');

  // --session routing reuses target host without touching GUI session busy/pending state.
  const conn=await cli.call({method:'connect',params:{deviceId:'paired:'+hostId,leaseSeconds:120}});
  assert.equal(conn.ok,true);
  const guiSession=controller.sessions.get(conn.result.session);
  guiSession.busy=true;
  guiSession.pending={op:'windows'};
  const viaSession=await cli.call({method:'silent',params:{session:conn.result.session,op:'file.stat',params:{path:'C:\\tmp\\a.txt'}}});
  assert.equal(viaSession.ok,true);
  assert.equal(guiSession.busy,true,'silent call must not clear or mutate GUI session busy state');
  assert.deepEqual(guiSession.pending,{op:'windows'},'silent call must not mutate GUI session pending state');
  guiSession.busy=false;
  await cli.call({method:'disconnect',params:{session:conn.result.session}});
});

test('requestSilent maps HTTP 404 to SILENT_HOST_UPDATE_REQUIRED, 403 SILENT_DISABLED, and 409 SILENT_CONFLICT over real mTLS',async t=>{
  const hostTls=makeSelfSigned('cliprelay-host');
  const clientTls=makeSelfSigned('cliprelay-client');
  let mode='ok';
  const server=https.createServer({
    key:hostTls.key,
    cert:hostTls.cert,
    requestCert:true,
    rejectUnauthorized:false
  },(req,res)=>{
    assert.equal(req.url,'/v1/silent');
    assert.equal(req.method,'POST');
    let body='';
    req.setEncoding('utf8');
    req.on('data',c=>{body+=c;});
    req.on('end',()=>{
      if(mode==='404'){res.writeHead(404);res.end('404 page not found');return;}
      if(mode==='disabled'){
        res.writeHead(403,{'Content-Type':'application/json'});
        res.end(JSON.stringify({ok:false,code:'SILENT_DISABLED',protocol:1}));
        return;
      }
      if(mode==='conflict'){
        res.writeHead(409,{'Content-Type':'application/json'});
        res.end(JSON.stringify({ok:false,code:'SILENT_CONFLICT',protocol:1,instance:'3'.repeat(32),result:{actualSha256:'c'.repeat(64)}}));
        return;
      }
      const parsed=JSON.parse(body);
      res.writeHead(200,{'Content-Type':'application/json'});
      res.end(JSON.stringify({ok:true,protocol:1,instance:'3'.repeat(32),result:{echoOp:parsed.op}}));
    });
  });
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  t.after(()=>new Promise(resolve=>server.close(()=>resolve())));

  const listenPort=server.address().port;
  const host={address:'127.0.0.1',port:listenPort-2,certificate:hostTls.cert};

  const okReply=await requestSilent(host,clientTls,{op:'capabilities'});
  assert.equal(okReply.ok,true);
  assert.equal(okReply.result.echoOp,'capabilities');

  mode='404';
  await assert.rejects(requestSilent(host,clientTls,{op:'capabilities'}),{code:'SILENT_HOST_UPDATE_REQUIRED'});

  mode='disabled';
  await assert.rejects(requestSilent(host,clientTls,{op:'exec',requestId:'d'.repeat(32),params:{argv:['echo']}}),{code:'SILENT_DISABLED'});

  mode='conflict';
  await assert.rejects(
    requestSilent(host,clientTls,{op:'file.write',requestId:'e'.repeat(32),params:{path:'C:\\a',content:'x'}}),
    err=>err.code==='SILENT_CONFLICT'&&err.result?.actualSha256==='c'.repeat(64)
  );
});

test('CLI socket disconnect propagates AbortSignal through AiServer -> AiController -> real mTLS /v1/silent',async t=>{
  if(process.platform==='win32')return;
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'cr-ai-cancel-'));
  t.after(()=>fs.rmSync(dir,{recursive:true,force:true}));

  // 1. In-memory signal propagation verification.
  let observedSignal=null,startedResolve;
  const started=new Promise(resolve=>{startedResolve=resolve;});
  const hostId='c'.repeat(64);
  const hosts=[{id:hostId,name:'WinHost',enabled:true,address:'127.0.0.1',port:48789,certificate:'fixture',routeReady:true}];
  const mockController=new AiController({
    getClient:()=>({paired:{store:{hosts:()=>hosts,identity:async()=>({cert:'c',key:'k'})}},network:{}}),
    directory:{snapshot:()=>({devices:[]})},
    requestSilent:async(_host,_identity,_body,{signal})=>{
      observedSignal=signal;
      startedResolve();
      return new Promise((_resolve,reject)=>{
        signal?.addEventListener('abort',()=>reject(Object.assign(new Error('CANCELLED'),{code:'CANCELLED'})),{once:true});
      });
    }
  });
  const mockServer=new AiServer({directory:dir,controller:mockController});
  await mockServer.start();
  t.after(()=>mockServer.close());

  const cli=await cliConnect(mockServer.file);
  const inflight=cli.call({method:'silent',params:{deviceId:'paired:'+hostId,op:'exec',params:{argv:['sleep','10']}}});
  inflight.catch(()=>{});
  await started;
  assert.ok(observedSignal,'requestSilent must receive an AbortSignal');
  assert.equal(observedSignal.aborted,false);
  cli.close();
  for(let i=0;i<50&&!observedSignal.aborted;i++)await new Promise(r=>setTimeout(r,10));
  assert.equal(observedSignal.aborted,true,'closing CLI socket must abort in-flight silent signal immediately');

  // 2. Real HTTPS mTLS remote disconnect propagation.
  const hostTls=makeSelfSigned('cancel-host');
  const clientTls=makeSelfSigned('cancel-client');
  let remoteStartedResolve,remoteClosedResolve;
  const remoteStarted=new Promise(r=>{remoteStartedResolve=r;});
  const remoteClosed=new Promise(r=>{remoteClosedResolve=r;});
  const httpsServer=https.createServer({key:hostTls.key,cert:hostTls.cert,requestCert:true,rejectUnauthorized:false},(req,res)=>{
    req.resume();
    req.on('end',()=>{
      remoteStartedResolve();
      res.on('close',()=>{if(!res.writableEnded)remoteClosedResolve();});
    });
  });
  await new Promise(resolve=>httpsServer.listen(0,'127.0.0.1',resolve));
  t.after(()=>new Promise(resolve=>httpsServer.close(()=>resolve())));

  const realHost={id:hostId,name:'WinHost',enabled:true,address:'127.0.0.1',port:httpsServer.address().port-2,certificate:hostTls.cert,routeReady:true};
  const realController=new AiController({
    getClient:()=>({paired:{store:{hosts:()=>[realHost],identity:async()=>clientTls}},network:{}}),
    directory:{snapshot:()=>({devices:[]})}
  });
  const realDir=path.join(dir,'real');
  const realAi=new AiServer({directory:realDir,controller:realController});
  await realAi.start();
  t.after(()=>realAi.close());

  const realCli=await cliConnect(realAi.file);
  void realCli.call({method:'silent',params:{deviceId:'paired:'+hostId,op:'exec',params:{argv:['sleep','30']}}});
  await remoteStarted;
  realCli.close();
  await Promise.race([
    remoteClosed,
    new Promise((_,reject)=>setTimeout(()=>reject(new Error('remote HTTPS request did not close after CLI disconnect')),2000))
  ]);
});

test('packaging manifests include ai-silent.cjs for both Windows and macOS',()=>{
  const electronDir=path.join(__dirname,'../electron');
  const winManifest=JSON.parse(fs.readFileSync(path.join(electronDir,'windows-files.json'),'utf8'));
  assert.ok(winManifest.includes('ai-silent.cjs'),'windows-files.json must include ai-silent.cjs');
  const setupPs1=fs.readFileSync(path.join(electronDir,'setup.ps1'),'utf8');
  const copyListMatch=setupPs1.match(/foreach\s*\(\s*\$name\s+in\s*@\(([^)]+)\)\s*\)/);
  assert.ok(copyListMatch,'setup.ps1 must define the desktop\\resources\\app copy list');
  const setupTopFiles=[...copyListMatch[1].matchAll(/'([^']+)'/g)].map(m=>m[1]);
  assert.ok(setupTopFiles.includes('ai-silent.cjs'),'windows/electron/setup.ps1 must copy ai-silent.cjs into desktop\\resources\\app');
  const installSupport=fs.readFileSync(path.join(__dirname,'../install-support.ps1'),'utf8');
  assert.ok(installSupport.includes("'desktop/resources/app/ai-silent.cjs'"),'windows/install-support.ps1 must validate desktop/resources/app/ai-silent.cjs');
  const macBuild=fs.readFileSync(path.join(electronDir,'build-macos.cjs'),'utf8');
  assert.ok(macBuild.includes('ai-silent.cjs'),'build-macos.cjs must copy ai-silent.cjs');
});

test('every local require() in Windows Electron runtime files is covered by both setup.ps1 and windows-files.json',()=>{
  const electronDir=path.join(__dirname,'../electron');
  const winManifest=JSON.parse(fs.readFileSync(path.join(electronDir,'windows-files.json'),'utf8'));
  const winManifestSet=new Set(winManifest);
  const setupPs1=fs.readFileSync(path.join(electronDir,'setup.ps1'),'utf8');
  const copyListMatch=setupPs1.match(/foreach\s*\(\s*\$name\s+in\s*@\(([^)]+)\)\s*\)/);
  assert.ok(copyListMatch,'setup.ps1 must define the top-level desktop\\resources\\app copy list');
  const setupTopFiles=[...copyListMatch[1].matchAll(/'([^']+)'/g)].map(m=>m[1]);
  assert.ok(
    /Where-Object\s*\{\s*\$_\.StartsWith\('mac\/'\)\s*-or\s*\$_\.StartsWith\('renderer\/'\)\s*\}/.test(setupPs1),
    'setup.ps1 must copy mac/ and renderer/ entries from windows-files.json'
  );
  const setupPackagedSet=new Set([
    ...setupTopFiles,
    ...winManifest.filter(entry=>entry.startsWith('mac/')||entry.startsWith('renderer/'))
  ]);

  // Every top-level file copied by setup.ps1 must also exist in windows-files.json and on disk.
  for(const entry of setupTopFiles){
    assert.ok(winManifestSet.has(entry),`setup.ps1 copies ${entry} but windows-files.json omits it`);
    assert.ok(fs.existsSync(path.join(electronDir,entry)),`setup.ps1 copies missing file ${entry}`);
  }

  // Scan all top-level Windows Electron JS/CJS files (excluding macOS build-only helpers)
  // plus every packaged mac/ JS/CJS file copied into desktop/resources/app.
  const excludedTopFiles=new Set(['build-macos.cjs','network-artifact.cjs']);
  const filesToScan=new Set([
    ...fs.readdirSync(electronDir).filter(f=>/\.(cjs|js)$/.test(f)&&!excludedTopFiles.has(f)),
    ...[...setupPackagedSet].filter(f=>/\.(cjs|js)$/.test(f))
  ]);

  const localRequireRe=/\brequire\s*\(\s*['"](\.[^'"]+)['"]\s*\)/g;
  const darwinOnlyRequires=new Set(['main.js -> mac/main.cjs']);
  const missingInSetup=[];
  const missingInManifest=[];
  const missingOnDisk=[];

  for(const relFile of [...filesToScan].sort()){
    const source=fs.readFileSync(path.join(electronDir,relFile),'utf8');
    for(const match of source.matchAll(localRequireRe)){
      const target=path.posix.normalize(path.posix.join(path.posix.dirname(relFile),match[1]));
      if(darwinOnlyRequires.has(`${relFile} -> ${target}`))continue;
      if(!fs.existsSync(path.join(electronDir,target)))missingOnDisk.push(`${relFile} -> ${target}`);
      if(!winManifestSet.has(target))missingInManifest.push(`${relFile} -> ${target}`);
      if(!setupPackagedSet.has(target))missingInSetup.push(`${relFile} -> ${target}`);
    }
  }

  assert.deepEqual(missingOnDisk,[],`Local require() targets missing on disk: ${missingOnDisk.join(', ')}`);
  assert.deepEqual(missingInManifest,[],`Local require() targets missing from windows-files.json: ${missingInManifest.join(', ')}`);
  assert.deepEqual(missingInSetup,[],`Local require() targets missing from windows/electron/setup.ps1: ${missingInSetup.join(', ')}`);
});

test('every local require() in macOS Electron runtime files is covered by build-macos.cjs',()=>{
  const electronDir=path.join(__dirname,'../electron');
  const macBuild=fs.readFileSync(path.join(electronDir,'build-macos.cjs'),'utf8');
  assert.ok(
    /fs\.cpSync\(path\.join\(__dirname,'mac'\),path\.join\(source,'mac'\),\{recursive:true\}\)/.test(macBuild),
    'build-macos.cjs must copy windows/electron/mac recursively'
  );
  const topListMatch=macBuild.match(/for\(const file of \[([^\]]+)\]\)fs\.copyFileSync\(path\.join\(__dirname,file\),path\.join\(source,file\)\)/);
  assert.ok(topListMatch,'build-macos.cjs must define the top-level runtime copy list');
  const macTopFiles=[...topListMatch[1].matchAll(/'([^']+)'/g)].map(m=>m[1]);
  for(const required of ['lifecycle.cjs','ai-server.cjs','ai-controller.cjs','ai-silent.cjs','ai-cli-leases.cjs','ai-pair.cjs']){
    assert.ok(macTopFiles.includes(required),`build-macos.cjs must copy ${required}`);
  }
  const rendererMatch=macBuild.match(/for\(const file of \[([^\]]+)\]\)fs\.copyFileSync\(path\.join\(__dirname,'renderer',file\),path\.join\(source,'renderer',file\)\)/);
  assert.ok(rendererMatch,'build-macos.cjs must define the renderer copy list');
  const macRendererFiles=[...rendererMatch[1].matchAll(/'([^']+)'/g)].map(m=>`renderer/${m[1]}`);

  const walk=dir=>{
    const out=[];
    for(const entry of fs.readdirSync(dir,{withFileTypes:true})){
      const full=path.join(dir,entry.name);
      if(entry.isDirectory())out.push(...walk(full));
      else out.push(path.relative(electronDir,full).split(path.sep).join('/'));
    }
    return out;
  };
  const macDirFiles=walk(path.join(electronDir,'mac'));
  const packagedSet=new Set(['main.js','package.json','package-lock.json',...macTopFiles,...macRendererFiles,...macDirFiles]);

  for(const entry of [...macTopFiles,...macRendererFiles]){
    assert.ok(fs.existsSync(path.join(electronDir,entry)),`build-macos.cjs copies missing file ${entry}`);
  }

  const filesToScan=[...packagedSet].filter(f=>/\.(cjs|js)$/.test(f)&&f!=='main.js').sort();
  const localRequireRe=/\brequire\s*\(\s*['"](\.[^'"]+)['"]\s*\)/g;
  const devOnlyRequires=new Set(['mac/main.cjs -> development-build.json','mac/main.cjs -> development.cjs']);
  const missingOnDisk=[];
  const missingInMacPackage=[];

  for(const relFile of filesToScan){
    const source=fs.readFileSync(path.join(electronDir,relFile),'utf8');
    for(const match of source.matchAll(localRequireRe)){
      const target=path.posix.normalize(path.posix.join(path.posix.dirname(relFile),match[1]));
      if(devOnlyRequires.has(`${relFile} -> ${target}`))continue;
      if(!fs.existsSync(path.join(electronDir,target)))missingOnDisk.push(`${relFile} -> ${target}`);
      if(!packagedSet.has(target))missingInMacPackage.push(`${relFile} -> ${target}`);
    }
  }

  assert.deepEqual(missingOnDisk,[],`macOS local require() targets missing on disk: ${missingOnDisk.join(', ')}`);
  assert.deepEqual(missingInMacPackage,[],`macOS local require() targets missing from build-macos.cjs: ${missingInMacPackage.join(', ')}`);

  // Confirm mac/main.cjs wires AiController + AiServer and AiServer exposes silentProtocol:1.
  const macMain=fs.readFileSync(path.join(electronDir,'mac/main.cjs'),'utf8');
  assert.ok(macMain.includes("require('../ai-controller.cjs')"),'mac/main.cjs must require ai-controller.cjs');
  assert.ok(macMain.includes("require('../ai-server.cjs')"),'mac/main.cjs must require ai-server.cjs');
  assert.ok(macMain.includes('new AiServer('),'mac/main.cjs must instantiate AiServer');
  const aiServerSrc=fs.readFileSync(path.join(electronDir,'ai-server.cjs'),'utf8');
  assert.ok(aiServerSrc.includes('silentProtocol:1'),'ai-server.cjs must advertise silentProtocol:1');
  assert.ok(aiServerSrc.includes("message.method==='silent'"),'ai-server.cjs must handle silent RPC method');
});
