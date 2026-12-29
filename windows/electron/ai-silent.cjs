'use strict';
const crypto=require('node:crypto');
const {jsonRequest,endpoint,fault}=require('./mac/paired-transport.cjs');
const {sameRoute}=require('./mac/routed-store.cjs');

const silentOperations=new Set(['capabilities','exec','file.read','file.write','file.stat','file.list','file.hash']);
const MAX_SILENT_WRITE_JSON_BYTES=Math.floor(3.5*1024*1024);
const MAX_SILENT_EXEC_JSON_BYTES=512*1024;
const MAX_SILENT_DEFAULT_JSON_BYTES=65536;
const MAX_SILENT_REPLY_BYTES=4*1024*1024;
const MAX_SILENT_TIMEOUT_MS=135000;

const randomId=()=>crypto.randomBytes(16).toString('hex');

function computeSilentTimeoutMs(op,params,overrideTimeoutMs){
  if(op==='exec'){
    const raw=Number.isInteger(params?.timeoutMs)?params.timeoutMs:(Number.isInteger(overrideTimeoutMs)?overrideTimeoutMs:30000);
    const bounded=Math.min(Math.max(raw,100),120000);
    return Math.min(bounded+15000,MAX_SILENT_TIMEOUT_MS);
  }
  const raw=Number.isInteger(overrideTimeoutMs)?overrideTimeoutMs:35000;
  return Math.min(Math.max(raw,5000),MAX_SILENT_TIMEOUT_MS);
}

async function requestSilent(host,identity,body,{signal,timeoutMs}={}){
  const target=endpoint(host.address,host.port);
  const timeout=computeSilentTimeoutMs(body.op,body.params,timeoutMs);
  let reply;
  try{
    reply=await jsonRequest({
      ...target,
      port:target.port+2,
      path:'/v1/silent',
      body,
      identity,
      trust:{cert:host.certificate},
      signal,
      timeout,
      limit:MAX_SILENT_REPLY_BYTES,
      acceptStatuses:[200,400,403,409,413,415,429,503]
    });
  }catch(error){
    if(error?.code==='UPDATE_HOST')throw fault('SILENT_HOST_UPDATE_REQUIRED');
    if(/BAD_CERTIFICATE|CERTIFICATE_REQUIRED|UNKNOWN_CA/.test(error?.code||''))throw fault('SILENT_UNPAIRED');
    if(error?.code==='TIMEOUT')throw fault('SILENT_OUTCOME_UNKNOWN');
    throw error;
  }
  if(!reply||typeof reply.ok!=='boolean'||reply.protocol!==1){
    throw fault('SILENT_OUTCOME_UNKNOWN');
  }
  if(!reply.ok){
    const code=/^SILENT_[A-Z0-9_]+$/.test(reply.code||'')?reply.code:'SILENT_OUTCOME_UNKNOWN';
    const err=fault(code);
    if(code==='SILENT_CONFLICT'&&reply.result&&typeof reply.result==='object'&&!Array.isArray(reply.result)){
      err.result=reply.result;
    }
    throw err;
  }
  return reply;
}

function resolveSilentHost(controller,owner,{deviceId,session}){
  const hasDevice=typeof deviceId==='string'&&deviceId.length>0;
  const hasSession=typeof session==='string'&&session.length>0;
  if(hasDevice===hasSession)throw fault('SILENT_BAD_REQUEST');

  const client=controller.getClient();
  const hosts=client.paired.store.hosts()||[];

  if(hasDevice){
    if(!deviceId.startsWith('paired:'))throw fault('SILENT_BAD_REQUEST');
    const hostId=deviceId.slice(7);
    const host=hosts.find(h=>h.id===hostId);
    if(!host||!host.enabled||host.routeBlocked||host.routeReady===false){
      throw fault('SILENT_UNAVAILABLE');
    }
    return host;
  }

  const value=controller.sessions.get(session);
  if(!value||value.owner!==owner)throw fault('AUTOMATION_SESSION_NOT_FOUND');
  const host=hosts.find(h=>h.id===value.host.id);
  if(!host?.enabled||host.routeBlocked||host.routeReady===false||!sameRoute(host,value.host)){
    throw fault('AUTOMATION_ROUTE_CHANGED');
  }
  return host;
}

async function executeSilent(controller,owner,requestParams={},options={}){
  if(controller.closed||options?.signal?.aborted)throw fault('CANCELLED');
  if(!requestParams||typeof requestParams!=='object'||Array.isArray(requestParams)){
    throw fault('SILENT_BAD_REQUEST');
  }
  const {deviceId,session,op,params,requestId,timeoutMs}=requestParams;
  if(!silentOperations.has(op))throw fault('SILENT_BAD_REQUEST');

  const bodyParams=params===undefined?{}:params;
  if(!bodyParams||typeof bodyParams!=='object'||Array.isArray(bodyParams)){
    throw fault('SILENT_BAD_REQUEST');
  }
  if(op==='capabilities'){
    if(requestId!==undefined||Object.keys(bodyParams).length>0)throw fault('SILENT_BAD_REQUEST');
  }else if(requestId!==undefined&&(typeof requestId!=='string'||!/^[a-f0-9]{32}$/.test(requestId))){
    throw fault('SILENT_BAD_REQUEST');
  }

  const serializedParams=JSON.stringify(bodyParams);
  const maxBytes=op==='file.write'
    ?MAX_SILENT_WRITE_JSON_BYTES
    :(op==='exec'?MAX_SILENT_EXEC_JSON_BYTES:MAX_SILENT_DEFAULT_JSON_BYTES);
  if(Buffer.byteLength(serializedParams)>maxBytes){
    throw fault('SILENT_REQUEST_TOO_LARGE');
  }

  // Resolve host without creating or locking any desktop automation lease.
  const host=resolveSilentHost(controller,owner,{deviceId,session});
  const identity=await controller.getClient().paired.store.identity();
  if(controller.closed||options?.signal?.aborted)throw fault('CANCELLED');
  const resolvedRequestId=op==='capabilities'?undefined:(requestId||randomId());
  const body=op==='capabilities'?{op}:{op,requestId:resolvedRequestId,params:bodyParams};

  const linkedAbort=new AbortController();
  const onCallerAbort=()=>linkedAbort.abort();
  if(options?.signal){
    if(options.signal.aborted)linkedAbort.abort();
    else options.signal.addEventListener('abort',onCallerAbort,{once:true});
  }
  controller.silentAborts?.add(linkedAbort);

  const send=controller.sendSilent||requestSilent;
  try{
    const reply=await send(host,identity,body,{signal:linkedAbort.signal,timeoutMs});
    return {
      ...(resolvedRequestId?{requestId:resolvedRequestId}:{}),
      protocol:reply.protocol,
      ...(reply.instance?{instance:reply.instance}:{}),
      result:reply.result
    };
  }catch(error){
    if(resolvedRequestId&&!error.requestId)error.requestId=resolvedRequestId;
    throw error;
  }finally{
    options?.signal?.removeEventListener?.('abort',onCallerAbort);
    controller.silentAborts?.delete(linkedAbort);
  }
}

module.exports={
  silentOperations,
  requestSilent,
  executeSilent,
  computeSilentTimeoutMs,
  MAX_SILENT_WRITE_JSON_BYTES,
  MAX_SILENT_EXEC_JSON_BYTES,
  MAX_SILENT_DEFAULT_JSON_BYTES
};
