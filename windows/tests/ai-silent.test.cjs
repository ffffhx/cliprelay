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

  // Oversized non-file.write request is rejected before hitting network.
  const tooBigExec=await cli.call({method:'silent',params:{deviceId:'paired:'+hostId,op:'exec',params:{command:'a'.repeat(70000)}}});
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

test('packaging manifests include ai-silent.cjs for both Windows and macOS',()=>{
  const winManifest=JSON.parse(fs.readFileSync(path.join(__dirname,'../electron/windows-files.json'),'utf8'));
  assert.ok(winManifest.includes('ai-silent.cjs'),'windows-files.json must include ai-silent.cjs');
  const macBuild=fs.readFileSync(path.join(__dirname,'../electron/build-macos.cjs'),'utf8');
  assert.ok(macBuild.includes('ai-silent.cjs'),'build-macos.cjs must copy ai-silent.cjs');
});
