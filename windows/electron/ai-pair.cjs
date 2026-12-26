'use strict';
const fs=require('node:fs');
const net=require('node:net');
const os=require('node:os');
const path=require('node:path');

function resolveEndpointFile({endpointFile,env=process.env,platform=process.platform,homedir=os.homedir,userInfo=os.userInfo}={}){
  if(endpointFile)return endpointFile;
  if(env.CLIPRELAY_AI_ENDPOINT)return env.CLIPRELAY_AI_ENDPOINT;
  if(platform==='win32'){
    if(!env.LOCALAPPDATA)throw new Error('AI_ENDPOINT_NOT_FOUND');
    return path.join(env.LOCALAPPDATA,'ClipRelay','ai-endpoint.json');
  }
  const candidates=[];
  if(env.HOME)candidates.push(path.join(env.HOME,'Library','Application Support','ClipRelay','ai-endpoint.json'));
  try{
    const realHome=userInfo().homedir;
    if(realHome&&realHome!==env.HOME)candidates.push(path.join(realHome,'Library','Application Support','ClipRelay','ai-endpoint.json'));
  }catch{}
  const fallbackHome=homedir();
  if(fallbackHome&&!candidates.some(file=>file.startsWith(fallbackHome+path.sep))){
    candidates.push(path.join(fallbackHome,'Library','Application Support','ClipRelay','ai-endpoint.json'));
  }
  for(const file of candidates){
    if(fs.existsSync(file))return file;
  }
  return candidates[0]||path.join(fallbackHome,'Library','Application Support','ClipRelay','ai-endpoint.json');
}

function pairByCode(code,{endpointFile,timeout=450000}={}){
  if(typeof code!=='string'||!/^[0-9]{8}$/.test(code)){
    return Promise.reject(Object.assign(new Error('INVALID_PAIRING_CODE'),{code:'INVALID_PAIRING_CODE'}));
  }
  const file=resolveEndpointFile({endpointFile});
  let endpoint;
  try{endpoint=JSON.parse(fs.readFileSync(file,'utf8'));}
  catch{return Promise.reject(Object.assign(new Error('AI_ENDPOINT_NOT_FOUND'),{code:'AI_ENDPOINT_NOT_FOUND'}));}
  if(!endpoint||typeof endpoint.address!=='string'||typeof endpoint.token!=='string'){
    return Promise.reject(Object.assign(new Error('AI_ENDPOINT_INVALID'),{code:'AI_ENDPOINT_INVALID'}));
  }
  return new Promise((resolve,reject)=>{
    const socket=net.createConnection(endpoint.address);
    socket.setEncoding('utf8');
    let buffer='',settled=false,phase='auth';
    const timer=setTimeout(()=>finish(Object.assign(new Error('PAIRING_TIMEOUT'),{code:'PAIRING_TIMEOUT'})),timeout);
    timer.unref?.();
    const finish=(error,result)=>{
      if(settled)return;
      settled=true;
      clearTimeout(timer);
      socket.destroy();
      error?reject(error):resolve(result);
    };
    socket.on('error',error=>finish(Object.assign(new Error(error.code||'AI_CONNECTION_FAILED'),{code:error.code||'AI_CONNECTION_FAILED'})));
    socket.on('close',()=>finish(Object.assign(new Error('AI_CONNECTION_CLOSED'),{code:'AI_CONNECTION_CLOSED'})));
    socket.on('connect',()=>{
      socket.write(JSON.stringify({id:1,token:endpoint.token,client:'cli'})+'\n');
    });
    socket.on('data',chunk=>{
      buffer+=chunk;
      if(Buffer.byteLength(buffer)>65536){
        finish(Object.assign(new Error('AI_RESPONSE_TOO_LARGE'),{code:'AI_RESPONSE_TOO_LARGE'}));
        return;
      }
      let offset;
      while((offset=buffer.indexOf('\n'))>=0){
        const line=buffer.slice(0,offset);
        buffer=buffer.slice(offset+1);
        let reply;
        try{reply=JSON.parse(line);}catch{finish(Object.assign(new Error('AI_BAD_RESPONSE'),{code:'AI_BAD_RESPONSE'}));return;}
        if(phase==='auth'){
          if(!reply.ok){finish(Object.assign(new Error(reply.code||'AI_AUTH_FAILED'),{code:reply.code||'AI_AUTH_FAILED'}));return;}
          phase='pair';
          socket.write(JSON.stringify({id:2,method:'pair',params:{code}})+'\n');
        }else if(phase==='pair'){
          if(!reply.ok){finish(Object.assign(new Error(reply.code||'NETWORK_CONNECTION_FAILED'),{code:reply.code||'NETWORK_CONNECTION_FAILED'}));return;}
          finish(null,reply.result);
          return;
        }
      }
    });
  });
}

if(require.main===module){
  const args=process.argv.slice(2).filter(arg=>arg!=='--json');
  const code=args[0];
  if(args.length!==1||!/^[0-9]{8}$/.test(code)){
    console.error(JSON.stringify({ok:false,code:'INVALID_PAIRING_CODE',usage:'npm run pair -- <8-digit-code>'}));
    process.exitCode=64;
  }else{
    pairByCode(code)
      .then(result=>console.log(JSON.stringify({ok:true,result})))
      .catch(error=>{console.error(JSON.stringify({ok:false,code:error.code||error.message}));process.exitCode=1;});
  }
}

module.exports={pairByCode,resolveEndpointFile};
