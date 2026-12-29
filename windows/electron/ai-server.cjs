'use strict';
const net=require('node:net'),fs=require('node:fs'),os=require('node:os'),path=require('node:path'),crypto=require('node:crypto');
const {fault}=require('./mac/paired-transport.cjs');
const {AiCliLeases}=require('./ai-cli-leases.cjs');
const socketPattern=/^(?:ai|cliprelay-ai)-[a-f0-9]{16}\.sock$/;
function socketAlive(socketPath){
  return new Promise(resolve=>{
    let settled=false;
    const finish=alive=>{if(settled)return;settled=true;clearTimeout(timer);socket.destroy();resolve(alive);};
    const socket=net.createConnection(socketPath);
    const timer=setTimeout(()=>finish(true),150);timer.unref?.();
    socket.once('connect',()=>finish(true));
    socket.once('error',error=>finish(error?.code!=='ECONNREFUSED'&&error?.code!=='ENOENT'));
  });
}
async function cleanupStaleSockets(directory,endpointFile){
  if(process.platform==='win32')return;
  const candidates=new Set();
  try{
    for(const entry of fs.readdirSync(directory)){
      if(socketPattern.test(entry))candidates.add(path.join(directory,entry));
    }
  }catch{}
  try{
    const previous=JSON.parse(fs.readFileSync(endpointFile,'utf8'));
    if(typeof previous?.address==='string'&&path.isAbsolute(previous.address)&&socketPattern.test(path.basename(previous.address))){
      const dir=path.dirname(previous.address);
      if(dir===path.resolve(directory)||dir===path.resolve(os.tmpdir()))candidates.add(previous.address);
    }
  }catch{}
  for(const candidate of candidates){
    try{
      if(!fs.lstatSync(candidate).isSocket())continue;
      if(!await socketAlive(candidate))fs.unlinkSync(candidate);
    }catch{}
  }
}
function allocateAddress(directory){
  if(process.platform==='win32')return '\\\\.\\pipe\\ClipRelay-AI-'+crypto.randomBytes(16).toString('hex');
  const preferred=path.join(directory,'ai-'+crypto.randomBytes(8).toString('hex')+'.sock');
  if(Buffer.byteLength(preferred)<100)return preferred;
  return path.join(os.tmpdir(),'cliprelay-ai-'+crypto.randomBytes(8).toString('hex')+'.sock');
}
class AiServer{
  constructor({directory,controller,now}){this.directory=directory;this.controller=controller;this.file=path.join(directory,'ai-endpoint.json');this.connections=new Set();this.cli=new AiCliLeases(controller,now);}
  async start(){
    if(this.server?.listening)return;
    fs.mkdirSync(this.directory,{recursive:true});
    await cleanupStaleSockets(this.directory,this.file);
    this.token=crypto.randomBytes(32).toString('hex');
    this.address=allocateAddress(this.directory);
    const server=net.createServer(socket=>this.accept(socket));
    this.server=server;
    await new Promise((resolve,reject)=>{
      server.once('error',reject);
      server.listen(this.address,()=>{server.removeListener('error',reject);server.on('error',()=>{});resolve();});
    });
    const temporary=this.file+'.'+crypto.randomBytes(8).toString('hex');
    try{
      if(process.platform!=='win32')fs.chmodSync(this.address,0o600);
      fs.writeFileSync(temporary,JSON.stringify({protocol:1,address:this.address,token:this.token,pid:process.pid}),{mode:0o600,flag:'wx'});
      fs.renameSync(temporary,this.file);
    }catch(error){
      try{fs.unlinkSync(temporary);}catch{}
      this.server=null;
      await new Promise(resolve=>server.close(()=>resolve()));
      if(process.platform!=='win32'){try{fs.unlinkSync(this.address);}catch{}}
      throw error;
    }
    this.leaseTimer=setInterval(()=>{void this.cli.maintain().catch(()=>{});},5000);this.leaseTimer.unref();
  }
  accept(socket){
    let owner=crypto.randomBytes(16).toString('hex'),authenticated=false,buffer='',running=false,closing=false,cliMode=false,lease,activeAbort=null;
    socket.setEncoding('utf8');this.connections.add(socket);
    const timer=setInterval(()=>{if(authenticated&&!cliMode&&!running&&!closing)void this.controller.heartbeat(owner);},20000);timer.unref();
    const release=()=>{if(!lease||this.cli.entries.get(lease.session)!==lease)void this.controller.release(owner);};
    const stop=()=>{closing=true;activeAbort?.abort();activeAbort=null;clearInterval(timer);this.connections.delete(socket);release();};
    socket.on('error',()=>{});socket.on('close',stop);
    socket.on('data',chunk=>{
      buffer+=chunk;if(Buffer.byteLength(buffer)>(authenticated?4*1024*1024:65536)){socket.destroy();return;}
      let offset;while((offset=buffer.indexOf('\n'))>=0){const line=buffer.slice(0,offset);buffer=buffer.slice(offset+1);let message;
        try{message=JSON.parse(line);if(!message||typeof message!=='object'||Array.isArray(message)||!Number.isSafeInteger(message.id))throw new Error();}catch{socket.destroy();return;}
        if(!authenticated){
          if(typeof message.token!=='string'||!/^[a-f0-9]{64}$/.test(message.token)||!crypto.timingSafeEqual(Buffer.from(message.token),Buffer.from(this.token))){socket.destroy();return;}
          cliMode=message.client==='cli';
          if(message.client!==undefined&&!cliMode){socket.destroy();return;}
          if(cliMode&&(message.session!==undefined||message.leaseToken!==undefined)){
            try{lease=this.cli.attach(message.session,message.leaseToken);owner=lease.owner;}
            catch(error){socket.end(JSON.stringify({id:message.id,ok:false,code:error.code})+'\n');return;}
          }
          authenticated=true;socket.write(JSON.stringify({id:message.id,ok:true,result:{protocol:1,cliLeaseProtocol:1,silentProtocol:1}})+'\n');continue;
        }
        if(running){socket.write(JSON.stringify({id:message.id,ok:false,code:'AUTOMATION_BUSY'})+'\n');continue;}
        running=true;
        Promise.resolve().then(async()=>{
          if(cliMode&&lease){this.cli.current(lease);this.cli.touch(lease);}
          if(message.method==='devices')return this.controller.devices();
          if(message.method==='silent'){
            if(typeof this.controller.silent!=='function')throw fault('SILENT_UNAVAILABLE');
            const params=message.params||{};
            if(cliMode&&lease&&params.session!==undefined&&params.session!==lease.session)throw fault('AUTOMATION_SESSION_NOT_FOUND');
            const abortController=new AbortController();
            activeAbort=abortController;
            if(closing)abortController.abort();
            try{return await this.controller.silent(owner,params,{signal:abortController.signal});}
            finally{if(activeAbort===abortController)activeAbort=null;}
          }
          if(message.method==='pair'){
            if(lease)throw fault('AUTOMATION_BAD_REQUEST');
            if(typeof this.controller.pair!=='function')throw fault('AUTOMATION_UNSUPPORTED');
            return this.controller.pair(message.params?.code);
          }
          if(cliMode){
            if(message.method==='connect'){
              if(lease)throw fault('AUTOMATION_BAD_REQUEST');
              const seconds=this.cli.seconds(message.params?.leaseSeconds);
              const connected=await this.controller.connect(owner,message.params?.deviceId);
              // If the caller disappeared during pairing, do not leave an orphan lease.
              if(closing){await this.controller.release(owner);throw fault('CANCELLED');}
              lease=this.cli.create(owner,connected,seconds);
              return {...connected,leaseToken:lease.token,expiresAt:lease.expiresAt,leaseSeconds:seconds};
            }
            this.cli.current(lease);
            if(message.params?.session!==lease.session)throw fault('AUTOMATION_SESSION_NOT_FOUND');
            if(message.method==='execute'){
              const result=await this.controller.execute(owner,message.params||{});this.cli.touch(lease);return {...result,expiresAt:lease.expiresAt};
            }
            if(message.method==='disconnect'){try{return await this.controller.disconnect(owner,lease.session);}finally{this.cli.forget(lease);}}
            throw fault('AUTOMATION_BAD_REQUEST');
          }
          if(message.method==='connect')return this.controller.connect(owner,message.params?.deviceId);
          if(message.method==='execute')return this.controller.execute(owner,message.params||{});
          if(message.method==='disconnect')return this.controller.disconnect(owner,message.params?.session);
          throw fault('AUTOMATION_BAD_REQUEST');
        }).then(result=>{if(!closing)socket.write(JSON.stringify({id:message.id,ok:true,result})+'\n');},error=>{if(!closing)socket.write(JSON.stringify({id:message.id,ok:false,code:error.code||'AUTOMATION_FAILED',requestId:error.requestId,...(error.result!==undefined?{result:error.result}:{})})+'\n');}).finally(()=>{running=false;if(closing)release();});
      }
    });
    const authTimer=setTimeout(()=>{if(!authenticated)socket.destroy();},5000);authTimer.unref();socket.once('close',()=>clearTimeout(authTimer));
  }
  async close(){
    clearInterval(this.leaseTimer);this.leaseTimer=null;this.cli.entries.clear();
    for(const socket of this.connections)socket.destroy();
    const server=this.server;this.server=null;
    if(server){
      await new Promise(resolve=>{
        if(server.listening)server.close(()=>resolve());
        else{try{server.close();}catch{}resolve();}
      });
    }
    if(process.platform!=='win32'&&this.address){try{fs.unlinkSync(this.address);}catch{}}
    try{const current=JSON.parse(fs.readFileSync(this.file,'utf8'));if(current.token===this.token)fs.unlinkSync(this.file);}catch{}
    await this.controller.close();
  }
}
module.exports={AiServer};
