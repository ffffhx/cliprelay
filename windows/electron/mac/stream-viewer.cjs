'use strict';
const fs=require('node:fs'),path=require('node:path'),crypto=require('node:crypto');
const {spawn}=require('node:child_process');
const {endpoint,fault}=require('./paired-transport.cjs');
const {validateIdentity}=require('./paired-store.cjs');
const {sameRoute}=require('./routed-store.cjs');
const inputProtocol=require('./input-protocol.cjs');
const {InputSession}=require('./input-session.cjs');
const {StreamStatistics}=require('./stream-statistics.cjs');
const recoveryTransportErrors=new Set(['HTTP_429','HTTP_503','TIMEOUT','ECONNRESET','ECONNREFUSED','ETIMEDOUT','EHOSTUNREACH','ENETUNREACH']);
const VALID_VIDEO_CODECS=new Set(['auto','hevc','av1','h264']);
const ALLOWED_STREAM_OPTION_KEYS=new Set(['width','height','fps','bitrate','fullscreen','videoCodec','yuv444','gameOptimizations']);
const STDERR_SECRET_PATTERN=/private\s+key|certificate|authkey|tskey|password|bearer|clientid|-----begin|-----end/i;
const MAX_STDERR_LINES=40;
const MAX_STDERR_LINE_LENGTH=256;

function sanitizeStderrLine(raw){
  if(typeof raw!=='string')return null;
  const line=raw.replace(/[\x00-\x08\x0b-\x1f\x7f]/g,' ').trim();
  if(!line || STDERR_SECRET_PATTERN.test(line))return null;
  return line.length>MAX_STDERR_LINE_LENGTH?line.slice(0,MAX_STDERR_LINE_LENGTH)+'…':line;
}

class WeakNetworkController{
  constructor({initialKbps=12000,ceilingKbps=initialKbps,height=1080,fps=60,warmupMs=10000,lowerIntervalMs=15000,recoveryMs=25000,maxBackoffMs=120000}={}){
    this.ceilingKbps=Math.max(1000,Math.min(100000,ceilingKbps));
    const minFloor=height>=1080?3000:1500;
    this.floorKbps=Math.max(1000,Math.min(minFloor,Math.min(this.ceilingKbps,Math.max(1000,initialKbps))));
    this.currentKbps=Math.max(this.floorKbps,Math.min(initialKbps,this.ceilingKbps));
    this.fps=fps;this.warmupMs=warmupMs;this.lowerIntervalMs=lowerIntervalMs;this.recoveryMs=recoveryMs;this.maxBackoffMs=maxBackoffMs;
    this.connectedAt=null;this.lastChangeAt=-lowerIntervalMs;this.increaseAllowedAt=0;this.recoveryBackoffMs=30000;
    this.previousProbeKbps=0;this.baselineRttMs=-1;
    this.poorMs=0;this.severeMs=0;this.stallMs=0;this.healthyMs=0;this.stalledWindows=0;
    this.degraded=false;this.recommend30fps=false;this.lastReason='';this.adjustments=0;this.events=[];
  }
  onConnected(nowMs){this.connectedAt=nowMs;this.poorMs=0;this.severeMs=0;this.stallMs=0;this.healthyMs=0;}
  recordEvent(nowMs,kind,detail){
    this.events.push({atMs:Math.round(nowMs),kind,detail});
    if(this.events.length>20)this.events.shift();
  }
  onRateApplied(budgetKbps,nowMs){
    if(Number.isInteger(budgetKbps)&&budgetKbps>=1000&&budgetKbps<=100000){
      this.currentKbps=budgetKbps;this.lastChangeAt=nowMs;
    }
  }
  onRateRejected(actualKbps,nowMs){
    if(Number.isInteger(actualKbps)&&actualKbps>=1000&&actualKbps<=100000)this.currentKbps=actualKbps;
    this.previousProbeKbps=0;this.lastChangeAt=nowMs;
    this.increaseAllowedAt=Math.max(this.increaseAllowedAt,nowMs+this.recoveryMs);
    this.poorMs=0;this.severeMs=0;this.healthyMs=0;
  }
  observeStatistics(delta,nowMs){
    if(!delta || delta.elapsedMs<500 || delta.elapsedMs>4000)return null;
    if(this.connectedAt===null)this.connectedAt=nowMs;
    if(nowMs-this.connectedAt<this.warmupMs)return null;
    const duration=Math.min(2000,delta.elapsedMs);
    const receivedFrames=Math.max(0,delta.receivedFrames||0),renderedFrames=Math.max(0,delta.renderedFrames||0);
    const lossRatio=receivedFrames>0?Math.max(0,(receivedFrames-renderedFrames)/receivedFrames):0;
    const receivedKbps=Math.max(0,delta.videoBytes||0)*8/delta.elapsedMs;
    const loaded=receivedKbps>=this.currentKbps*0.45;
    if(typeof delta.rttMs==='number' && delta.rttMs>=0 && (this.baselineRttMs<0 || delta.rttMs<this.baselineRttMs))this.baselineRttMs=delta.rttMs;
    const rttHigh=typeof delta.rttMs==='number' && delta.rttMs>=0 && this.baselineRttMs>=0 && delta.rttMs>this.baselineRttMs+Math.max(50,this.baselineRttMs/2);
    const poor=(receivedFrames>=10 && lossRatio>=0.08) || (loaded && rttHigh);
    const severe=receivedFrames>=10 && lossRatio>=0.20;
    this.poorMs=poor?this.poorMs+duration:0;
    this.severeMs=severe?this.severeMs+duration:0;
    if(poor || severe || this.stallMs>0){
      this.healthyMs=0;
    }else if(loaded && lossRatio<=0.01 && !rttHigh){
      this.healthyMs+=duration;
    }
    // Static low-throughput clean frames intentionally preserve healthyMs.
    if((this.poorMs>=3000 || this.severeMs>=2000) && nowMs-this.lastChangeAt>=this.lowerIntervalMs){
      const factor=this.severeMs>=2000?0.60:0.75;
      let target=Math.max(this.floorKbps,Math.floor((this.currentKbps*factor)/500)*500);
      if(this.previousProbeKbps>0){
        target=Math.min(target,this.previousProbeKbps);
        this.increaseAllowedAt=nowMs+this.recoveryBackoffMs;
        this.recoveryBackoffMs=Math.min(this.maxBackoffMs,this.recoveryBackoffMs*2);
      }
      this.previousProbeKbps=0;this.poorMs=0;this.severeMs=0;this.healthyMs=0;
      const reason=factor===0.60?'severe_loss':'loss_or_rtt';
      if(target<this.currentKbps){
        this.currentKbps=target;this.lastChangeAt=nowMs;this.degraded=true;this.lastReason=reason;this.adjustments++;
        this.recordEvent(nowMs,'step-down',{bitrateKbps:target,reason});
        return {action:'bitrate',budgetKbps:target,reason};
      }
      if(this.fps>30 && !this.recommend30fps){
        this.recommend30fps=true;this.degraded=true;this.lastReason='at_floor_congestion';this.lastChangeAt=nowMs;
        this.recordEvent(nowMs,'recommend-30fps',{bitrateKbps:this.currentKbps,reason:'at_floor_congestion'});
        return {action:'recommend-30fps',reason:'at_floor_congestion'};
      }
      return null;
    }
    if(this.previousProbeKbps>0 && this.healthyMs>=10000){
      this.previousProbeKbps=0;this.recoveryBackoffMs=30000;
    }
    if(this.previousProbeKbps===0 && this.currentKbps<this.ceilingKbps && this.healthyMs>=this.recoveryMs &&
        nowMs>=this.increaseAllowedAt && nowMs-this.lastChangeAt>=this.recoveryMs){
      this.previousProbeKbps=this.currentKbps;
      const step=Math.max(500,Math.floor((this.currentKbps*0.15)/500)*500);
      const target=Math.min(this.ceilingKbps,this.currentKbps+step);
      this.currentKbps=target;this.lastChangeAt=nowMs;this.healthyMs=0;this.adjustments++;
      if(target>=this.ceilingKbps){this.degraded=false;this.recommend30fps=false;this.lastReason='';}
      else this.lastReason='recovering';
      this.recordEvent(nowMs,'recover',{bitrateKbps:target});
      return {action:'bitrate',budgetKbps:target,reason:'recovery'};
    }
    return null;
  }
  observeProgress(progress,nowMs){
    if(!progress)return null;
    if(this.connectedAt===null)this.connectedAt=nowMs;
    if(nowMs-this.connectedAt<this.warmupMs)return null;
    const age=Math.max(progress.receivedAgeMs||0,progress.renderedAgeMs||0);
    if(progress.rendered>0 && age>=2000){
      this.stallMs=age;this.healthyMs=0;
      if(age>=2500 && nowMs-this.lastChangeAt>=this.lowerIntervalMs){
        this.stalledWindows++;
        let target=Math.max(this.floorKbps,Math.floor((this.currentKbps*0.65)/500)*500);
        if(this.previousProbeKbps>0){
          target=Math.min(target,this.previousProbeKbps);
          this.increaseAllowedAt=nowMs+this.recoveryBackoffMs;
          this.recoveryBackoffMs=Math.min(this.maxBackoffMs,this.recoveryBackoffMs*2);
        }
        this.previousProbeKbps=0;this.lastChangeAt=nowMs;
        if(target<this.currentKbps){
          this.currentKbps=target;this.degraded=true;this.lastReason='frame_stall';this.adjustments++;
          if(this.fps>30 && this.stalledWindows>=2)this.recommend30fps=true;
          this.recordEvent(nowMs,'stall-step-down',{bitrateKbps:target,stallMs:age});
          return {action:'bitrate',budgetKbps:target,reason:'frame_stall'};
        }
        if(this.fps>30){
          this.recommend30fps=true;this.degraded=true;this.lastReason='frame_stall_at_floor';
          this.recordEvent(nowMs,'stall-recommend-30fps',{bitrateKbps:this.currentKbps,stallMs:age});
          return {action:'recommend-30fps',reason:'frame_stall_at_floor'};
        }
      }
    }else if(age<1000){
      this.stallMs=0;
    }
    return null;
  }
  snapshot(){
    return {
      state:this.stallMs>=2000?'stalled':this.degraded?'degraded':'healthy',
      currentKbps:this.currentKbps,ceilingKbps:this.ceilingKbps,floorKbps:this.floorKbps,
      recommend30fps:this.recommend30fps,lastReason:this.lastReason,adjustments:this.adjustments,
      recentEvents:this.events.slice(-5)
    };
  }
}

function envelope(host,identity,options={},telemetry=false,inputEpochs=false,statistics=false,videoOptions=false){
  validateIdentity(identity);
  const target=endpoint(host.address,host.port);
  if(target.port>65514 || target.address.includes('%'))throw fault('INVALID_STREAM_TARGET');
  const certificate=new crypto.X509Certificate(host.certificate);
  if(crypto.createHash('sha256').update(certificate.raw).digest('hex')!==host.id || !/^[a-f0-9]{32}$/.test(host.clientId))throw fault('INVALID_STREAM_TARGET');
  if(!options || typeof options!=='object' || Array.isArray(options) || Object.keys(options).some(k=>!ALLOWED_STREAM_OPTION_KEYS.has(k)))throw fault('INVALID_STREAM_OPTIONS');
  if(options.videoCodec!==undefined && (typeof options.videoCodec!=='string' || !VALID_VIDEO_CODECS.has(options.videoCodec)))throw fault('INVALID_STREAM_OPTIONS');
  if(options.yuv444!==undefined && typeof options.yuv444!=='boolean')throw fault('INVALID_STREAM_OPTIONS');
  if(options.gameOptimizations!==undefined && typeof options.gameOptimizations!=='boolean')throw fault('INVALID_STREAM_OPTIONS');
  const {videoCodec,yuv444,gameOptimizations,...baseOptions}=options;
  const value={version:1,...target,clientId:host.clientId,certificate:identity.cert,privateKey:identity.key,hostCertificate:host.certificate,width:1920,height:1080,fps:60,bitrate:12000,fullscreen:true,...baseOptions};
  if(videoOptions===true){
    if(videoCodec!==undefined)value.videoCodec=videoCodec;
    if(yuv444!==undefined)value.yuv444=yuv444;
    if(gameOptimizations!==undefined)value.gameOptimizations=gameOptimizations;
  }
  if(telemetry===true)value.telemetry=true;
  if(inputEpochs===true){if(telemetry!==true)throw fault('INVALID_STREAM_OPTIONS');value.inputEpochs=true;}
  if(statistics===true){if(telemetry!==true)throw fault('INVALID_STREAM_OPTIONS');value.statistics=true;}
  if(host.overlay!==undefined && typeof host.overlay!=='boolean')throw fault('INVALID_STREAM_TARGET');
  if(host.overlay){
    const remote=host.overlayPort ?? 48789;
    if(target.address!=='127.0.0.1' || target.port<1029 || !Number.isInteger(remote) || remote<1029 || remote>65514)throw fault('INVALID_STREAM_TARGET');
    value.overlay=true;value.overlayPort=remote;
  }else if(host.overlayPort!==undefined)throw fault('INVALID_STREAM_TARGET');
  for(const [key,low,high] of [['width',320,7680],['height',240,4320],['fps',15,120],['bitrate',1000,100000]])if(!Number.isInteger(value[key]) || value[key]<low || value[key]>high)throw fault('INVALID_STREAM_OPTIONS');
  if(typeof value.fullscreen!=='boolean')throw fault('INVALID_STREAM_OPTIONS');
  for(const key of ['certificate','privateKey','hostCertificate'])if(typeof value[key]!=='string' || Buffer.byteLength(value[key])>16384)throw fault('INVALID_STREAM_TARGET');
  const body=Buffer.from(JSON.stringify(value));if(body.length>65536)throw fault('INVALID_STREAM_TARGET');
  const header=Buffer.alloc(4);header.writeUInt32BE(body.length);return Buffer.concat([header,body]);
}

function telemetryCapability(directory){
  try{return JSON.parse(fs.readFileSync(path.join(directory,'manifest.json'),'utf8')).capabilities?.includes('presentation-events-v1')===true;}catch{return false;}
}
function inputCapability(directory){
  try{return JSON.parse(fs.readFileSync(path.join(directory,'manifest.json'),'utf8')).capabilities?.includes('input-epochs-v1')===true;}catch{return false;}
}
function statisticsCapability(directory){
  try{return JSON.parse(fs.readFileSync(path.join(directory,'manifest.json'),'utf8')).capabilities?.includes('stream-statistics-v1')===true;}catch{return false;}
}
function videoOptionsCapability(directory){
  try{return JSON.parse(fs.readFileSync(path.join(directory,'manifest.json'),'utf8')).capabilities?.includes('video-options-v1')===true;}catch{return false;}
}

function executable(directory,platform=process.platform,overlay=false){
  const relative=platform==='win32'?'runtime/ClipRelayStream.exe':platform==='darwin'?'runtime/ClipRelayStream.app/Contents/MacOS/Moonlight':null;
  if(!relative)throw fault('VIEWER_UNAVAILABLE');
  const file=path.join(directory,...relative.split('/'));
  const metadata=JSON.parse(fs.readFileSync(path.join(directory,'manifest.json'),'utf8'));
  if(metadata.protocol!==1 || metadata.platform!==(platform==='win32'?'windows':'macos') || !/^[a-f0-9]{64}$/.test(metadata.files?.[relative] || ''))throw fault('VIEWER_INVALID');
  if(!Array.isArray(metadata.capabilities) || !metadata.capabilities.includes('session-events-v1'))throw fault('VIEWER_UPDATE_REQUIRED');
  if(overlay && (!Array.isArray(metadata.capabilities) || !metadata.capabilities.includes('embedded-network')))throw fault('VIEWER_UPDATE_REQUIRED');
  const stat=fs.lstatSync(file);if(!stat.isFile() || stat.isSymbolicLink() || stat.size>256*1024*1024)throw fault('VIEWER_INVALID');
  if(crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex')!==metadata.files[relative])throw fault('VIEWER_INVALID');
  if(platform==='darwin')fs.accessSync(file,fs.constants.X_OK);
  return file;
}

class StreamViewer{
  constructor({directory,store,onUpdate=()=>{},spawnProcess=spawn,resolveExecutable=executable,resolveTelemetry=telemetryCapability,now=()=>performance.now(),
    resolveInput=inputCapability,resolveStatistics=statisticsCapability,resolveVideoOptions=videoOptionsCapability,requestLiveBitrate=null,onDiagnostic=()=>{},
    inputRequest=inputProtocol.request,displayRequest,inputTimeoutMs=15000,inputPollMs=100,
    retryDelays=[500,1000,2000,5000],recoveryMs=90000,maxRetries=8,stableMs=15000,startupMs=45000,killMs=3000}){
    Object.assign(this,{directory,store,onUpdate,spawnProcess,resolveExecutable,resolveTelemetry,now,retryDelays,recoveryMs,maxRetries,stableMs,startupMs,killMs});
    Object.assign(this,{resolveInput,resolveStatistics,resolveVideoOptions,requestLiveBitrate,onDiagnostic,inputRequest,displayRequest,inputTimeoutMs,inputPollMs});
    this.phase='idle';this.generation=0;this.available=false;this.videoOptions=false;this.error='';this.lastStderr=[];
    try{this.file=this.resolveExecutable(directory);this.available=true;this.videoOptions=this.resolveVideoOptions(directory);}catch{}
  }
  diagnostics(){return {stderr:[...(this.record?.stderr || this.lastStderr)],weakNetwork:this.record?.weakNetwork?.snapshot() || null};}
  snapshot(){
    const record=this.record,p=record?.progress;
    const progress=p && !record.closing && this.phase==='running'?{...p,receivedAgeMs:Math.min(60000,Math.ceil(Math.max(0,this.now()-record.receivedAt))),renderedAgeMs:Math.min(60000,Math.ceil(Math.max(0,this.now()-record.renderedAt)))}:null;
    const statistics=progress?{...(record.statistics?.snapshot(this.now())||{phase:'unavailable',bitrateMbps:null,fps:null}),
      width:progress.renderedAgeMs<3000?progress.width:0,height:progress.renderedAgeMs<3000?progress.height:0}:null;
    const weakNetwork=record?.weakNetwork && !record.closing && this.phase==='running'?record.weakNetwork.snapshot():null;
    return {available:this.available,videoOptions:this.videoOptions,phase:this.phase,hostName:this.intent?.bound.name || '',error:this.error,retry:this.intent?.retries || 0,telemetry:!!record?.telemetry,progress,statistics,weakNetwork,diagnostics:{stderr:[...(record?.stderr || this.lastStderr)]},input:{...(record?.input?.snapshot()||{phase:'unavailable'}),manualPaused:this.intent?.manualPaused===true}};
  }
  changed(){this.onUpdate(this.snapshot());}
  authorized(){
    const now=this.store.selected(),bound=this.intent?.bound;
    return bound && !this.store.data.legacySelected && now?.enabled && !now.routeBlocked &&
      ['id','certificate','clientId','networkId'].every(key=>now[key]===bound[key])?now:null;
  }
  clearTimers(){for(const name of ['retryTimer','deadlineTimer','stableTimer']){clearTimeout(this[name]);this[name]=null;}}
  finish(error=''){
    this.launchAbort?.abort();this.launchAbort=null;
    ++this.generation;this.intent=null;this.launching=null;this.clearTimers();this.error=error;
    this.phase=this.child?'closing':error?'error':'idle';this.changed();this.drain();
  }
  drain(){
    const record=this.record;if(!record || record.closing)return;
    record.closing=true;clearTimeout(record.startTimer);
    record.input?.close();
    record.child.stdin?.end(()=>record.child.stdin.destroy());
    record.killTimer=setTimeout(()=>{if(this.record===record)record.child.kill();},this.killMs);record.killTimer.unref?.();
  }
  recover(){
    if(!this.authorized()){this.finish();return;}
    const intent=this.intent;intent.since ??= Date.now();
    this.launchAbort?.abort();this.launchAbort=null;
    if(Date.now()-intent.since>=this.recoveryMs || intent.retries>=this.maxRetries){this.finish('VIEWER_RECOVERY_EXHAUSTED');return;}
    ++this.generation;this.launching=null;this.clearTimers();this.phase='recovering';this.error='';
    if(this.record)this.record.recoveryRequested=true;
    this.deadlineTimer=setTimeout(()=>{if(this.intent===intent)this.finish('VIEWER_RECOVERY_EXHAUSTED');},Math.max(1,this.recoveryMs-(Date.now()-intent.since)));
    this.deadlineTimer.unref?.();this.changed();this.drain();this.schedule();
  }
  schedule(){
    if(!this.intent || this.child || this.launching || this.retryTimer || this.phase!=='recovering')return;
    const intent=this.intent,delay=this.retryDelays[Math.min(intent.retries,this.retryDelays.length-1)];
    this.retryTimer=setTimeout(()=>{
      this.retryTimer=null;if(this.intent!==intent)return;
      const host=this.authorized();if(!host){this.finish();return;}
      if(host.routeReady===false){this.schedule();return;}
      if(intent.retries>=this.maxRetries || Date.now()-intent.since>=this.recoveryMs){this.finish('VIEWER_RECOVERY_EXHAUSTED');return;}
      intent.retries++;
      this.launch().catch(()=>{});
    },delay);this.retryTimer.unref?.();
  }
  async open(options={}){
    if(this.child || this.intent || this.launching)throw fault('VIEWER_BUSY');
    const host=this.store.selected();if(!host?.enabled || this.store.data.legacySelected)throw fault('PAIRING_REQUIRED');
    if(host.routeBlocked)throw fault(host.routeBlocked);
    if(host.routeReady===false)throw fault('NETWORK_NOT_READY');
    if(!options || typeof options!=='object' || Array.isArray(options))throw fault('INVALID_STREAM_OPTIONS');
    this.intent={bound:{...host},options:Object.freeze({...options}),retries:0,since:null,manualPaused:false};this.error='';
    return this.launch();
  }
  async launch(){
    const host=this.authorized();if(!host){this.finish();throw fault('CANCELLED');}
    const intent=this.intent,generation=++this.generation;this.launching=generation;this.launchHost=host;
    const launchAbort=this.launchAbort=new AbortController();
    this.phase=intent.since===null?'starting':'recovering';this.changed();
    let bytes;
    try{
      const file=this.resolveExecutable(this.directory,process.platform,host.overlay===true);this.available=true;
      const identity=await this.store.identity();
      if(generation!==this.generation || !sameRoute(this.authorized(),host))throw fault('CANCELLED');
      const telemetry=this.resolveTelemetry(this.directory);let inputState=null;
      if(telemetry&&this.resolveInput(this.directory)){
        try{inputState=await this.inputRequest(host,identity,launchAbort.signal);}
        catch(error){if(error.code!=='UPDATE_HOST')throw error;}
        if(generation!==this.generation||!sameRoute(this.authorized(),host))throw fault('CANCELLED');
      }
      const inputEpochs=inputState?.supported===true;
      // Recovery must preserve a user's pause even if the replacement route
      // reaches an older host. Never silently fall back to unrestricted input.
      if(intent.manualPaused&&!inputEpochs)throw fault('INPUT_UNSUPPORTED');
      const statistics=telemetry&&this.resolveStatistics(this.directory);
      const videoOptions=this.resolveVideoOptions(this.directory)===true;
      this.videoOptions=videoOptions;
      bytes=envelope(host,identity,intent.options,telemetry,inputEpochs,statistics,videoOptions);
      // The host app owns this child. Its still-open stdin is the session lease;
      // normal quit and crashes close it. Credentials never enter argv/env/disk.
      const env={...process.env};
      for(const key of ['ELECTRON_RUN_AS_NODE','CHROME_CRASHPAD_PIPE_NAME','QT_PLUGIN_PATH','QML2_IMPORT_PATH','QT_QPA_PLATFORM_PLUGIN_PATH','QT_QPA_PLATFORM','QT_LOGGING_RULES'])delete env[key];
      const child=this.spawnProcess(file,['--cliprelay-session'],{cwd:path.dirname(file),env,windowsHide:true,stdio:['pipe','pipe','pipe'],shell:false});
      this.child=child;
      const record=this.record={child,host,intent,connected:false,ended:false,bytes:0,buffer:'',stderr:[],stderrRemainder:'',closing:false,telemetry,budgetAt:this.now(),lastStatsSample:null};
      this.lastStderr=[];
      if(statistics)record.statistics=new StreamStatistics();
      if(telemetry)record.weakNetwork=new WeakNetworkController({initialKbps:intent.options.bitrate||12000,ceilingKbps:intent.options.bitrate||12000,height:intent.options.height||1080,fps:intent.options.fps||60});
      if(inputEpochs)record.input=new InputSession({host:{...host},identity,instance:inputState.instance,
        current:()=>this.currentSession()===record,progress:()=>this.snapshot().progress,
        write:(frame,callback)=>{if(this.currentSession()!==record)throw fault('CANCELLED');return child.stdin.write(frame,callback);},
        onChange:()=>{if(this.record===record&&!record.closing)this.changed();},
        onFailure:code=>{if(this.record===record&&!record.closing)this.finish(code);},
        readInput:this.inputRequest,readDisplay:this.displayRequest,pollMs:this.inputPollMs,timeoutMs:this.inputTimeoutMs});
      // Failed OS process creation may return a ChildProcess without pipes.
      // Always handle its asynchronous error before inspecting stdin.
      child.on('error',()=>{if(this.record===record && !record.closing)this.finish('VIEWER_UNAVAILABLE');});
      child.once('close',()=>{
        if(this.record!==record)return;
        record.input?.close();
        clearTimeout(record.killTimer);clearTimeout(record.startTimer);this.child=null;this.record=null;
        if(this.intent===intent && record.recoveryRequested){this.schedule();return;}
        if(this.intent===intent){this.finish('VIEWER_STOPPED');return;}
        this.phase=this.error?'error':'idle';this.changed();
      });
      if(!child.stdin || !child.stdout)throw fault('VIEWER_UNAVAILABLE');
      child.stdin.on('error',()=>{if(this.record===record && !record.closing)this.finish('VIEWER_UNAVAILABLE');});
      child.stdout.on('data',chunk=>this.events(record,chunk));
      child.stdout.on('error',()=>{if(this.record===record && !record.closing)this.finish('VIEWER_PROTOCOL_ERROR');});
      if(child.stderr){
        child.stderr.on('data',chunk=>this.captureStderr(record,chunk));
        child.stderr.on('error',()=>{});
      }
      record.startTimer=setTimeout(()=>{if(this.record===record && !record.connected)this.finish('VIEWER_START_TIMEOUT');},this.startupMs);record.startTimer.unref?.();
      await new Promise((resolve,reject)=>{
        child.once('error',()=>reject(fault('VIEWER_UNAVAILABLE')));
        child.once('close',()=>reject(fault('VIEWER_UNAVAILABLE')));
        child.once('spawn',()=>child.stdin.write(bytes,error=>error?reject(fault('VIEWER_UNAVAILABLE')):resolve()));
      });
      if(generation!==this.generation || this.child!==child || !sameRoute(this.authorized(),host))throw fault('CANCELLED');
      return this.snapshot();
    }catch(error){
      if(generation===this.generation){
        // A host may still be restarting when recovery probes its input API.
        // Keep the existing bounded intent, including the user's input pause.
        if(this.intent===intent && intent.since!==null && recoveryTransportErrors.has(error.code))this.recover();
        else this.finish(error.code==='CANCELLED'?'':error.code || 'VIEWER_UNAVAILABLE');
      }
      throw error.code?error:fault('VIEWER_UNAVAILABLE');
    }finally{bytes?.fill(0);if(this.launching===generation)this.launching=null;if(this.launchAbort===launchAbort)this.launchAbort=null;}
  }
  events(record,chunk){
    if(this.record!==record || record.closing || this.intent!==record.intent)return;
    if(record.telemetry && this.now()-record.budgetAt>=1000){record.bytes=0;record.budgetAt=this.now();}
    record.bytes+=chunk.length;record.buffer+=chunk.toString('utf8');
    if(record.bytes>(record.telemetry?32768:4096)){this.finish('VIEWER_PROTOCOL_ERROR');return;}
    while(record.buffer.includes('\n')){
      const index=record.buffer.indexOf('\n'),line=record.buffer.slice(0,index);record.buffer=record.buffer.slice(index+1);
      if(line.length>1024){this.finish('VIEWER_PROTOCOL_ERROR');return;}
      let event;try{event=JSON.parse(line);}catch{this.finish('VIEWER_PROTOCOL_ERROR');return;}
      const keys=event && typeof event==='object'?Object.keys(event).sort().join(','):'';
      if(event?.version!==1 || record.ended || (event.event==='connected'?keys!=='event,version' || record.connected:
        event.event==='ended'?keys!=='event,reason,version' || !['network','pairing','host','user','parent','decoder'].includes(event.reason):
        event.event==='progress'?!record.telemetry || !record.connected || keys!=='event,height,received,receivedAgeMs,rendered,renderedAgeMs,version,width':
        event.event==='statistics'?!record.statistics || !record.connected || keys!=='elapsedMs,event,receivedFrames,renderedFrames,version,videoBytes':
        event.event==='input'?!record.input||!record.connected:true)){
        this.finish('VIEWER_PROTOCOL_ERROR');return;
      }
      const authorized=this.authorized();
      if(!authorized){this.finish();return;}
      if(!sameRoute(authorized,record.host)){this.recover();return;}
      if(event.event==='statistics'){
        if(!record.statistics.update(event,this.now())){this.finish('VIEWER_PROTOCOL_ERROR');return;}
        this.handleWeakNetworkStatistics(record,event);
        this.changed();
      }else if(event.event==='input'){
        record.input.receive(event);if(record.closing)return;
      }else if(event.event==='progress'){
        const integer=(v,min,max)=>Number.isSafeInteger(v)&&v>=min&&v<=max,p=record.progress;
        if(!integer(event.received,0,0xffffffff)||!integer(event.rendered,0,event.received)||!integer(event.width,event.rendered?1:0,event.rendered?65536:0)||!integer(event.height,event.rendered?1:0,event.rendered?65536:0)||
          !integer(event.receivedAgeMs,0,60000)||!integer(event.renderedAgeMs,0,60000)||(!event.received&&event.receivedAgeMs!==60000)||(!event.rendered&&event.renderedAgeMs!==60000)||
          (p&&(event.received<p.received||event.rendered<p.rendered||(event.rendered===p.rendered&&(event.width!==p.width||event.height!==p.height||event.renderedAgeMs<p.renderedAgeMs))||(event.received===p.received&&event.receivedAgeMs<p.receivedAgeMs)))){
          this.finish('VIEWER_PROTOCOL_ERROR');return;
        }
        const now=this.now(),receivedAt=now-event.receivedAgeMs,renderedAt=now-event.renderedAgeMs;
        record.receivedAt=p&&p.received===event.received?Math.min(record.receivedAt,receivedAt):receivedAt;
        record.renderedAt=p&&p.rendered===event.rendered?Math.min(record.renderedAt,renderedAt):renderedAt;
        record.progress={received:event.received,rendered:event.rendered,width:event.width,height:event.height,receivedAgeMs:event.receivedAgeMs,renderedAgeMs:event.renderedAgeMs};
        this.handleWeakNetworkProgress(record,record.progress);
        this.changed();
      }else if(event.event==='connected'){
        record.connected=true;clearTimeout(record.startTimer);clearTimeout(this.deadlineTimer);
        record.weakNetwork?.onConnected(this.now());
        this.phase='running';this.error='';this.changed();
        if(record.input)void record.input.initialize(record.intent.manualPaused).catch(()=>{});
        this.stableTimer=setTimeout(()=>{if(this.record===record && this.intent===record.intent){this.intent.retries=0;this.intent.since=null;}},this.stableMs);this.stableTimer.unref?.();
      }else{
        record.ended=true;
        if(event.reason==='network')this.recover();
        else this.finish(({pairing:'UNPAIRED',host:'VIEWER_HOST_ERROR',decoder:'VIEWER_DECODER_ERROR',parent:'VIEWER_STOPPED'})[event.reason] || '');
        return;
      }
    }
    if(record.buffer.length>1024)this.finish('VIEWER_PROTOCOL_ERROR');
  }
  reconcile(status){
    if(!this.intent)return;
    if(['HOST_CERT_CHANGED','UNPAIRED','RELAY_UNPAIRED','KEYCHAIN_UNAVAILABLE'].includes(status)){this.finish(status);return;}
    const now=this.authorized();if(!now){this.finish();return;}
    if(this.record && !sameRoute(now,this.record.host)){this.recover();return;}
    if(this.launching && (!sameRoute(now,this.launchHost) || now.routeReady===false)){this.recover();return;}
    this.schedule();
  }
  stop(){this.finish();}
  currentSession(){const r=this.record;return r&&this.phase==='running'&&r.connected&&!r.closing&&sameRoute(this.authorized(),r.host)?r:null;}
  inputPaused(record){return this.currentSession()===record&&this.intent.manualPaused===true;}
  setInputPaused(record,paused){
    if(this.currentSession()!==record||!record.input||typeof paused!=='boolean')return false;
    this.intent.manualPaused=paused;this.changed();return true;
  }
  captureStderr(record,chunk){
    if(!record)return;
    const text=record.stderrRemainder+chunk.toString('utf8');
    const lines=text.split(/\r?\n/);
    record.stderrRemainder=lines.pop().slice(0,MAX_STDERR_LINE_LENGTH*2);
    for(const raw of lines){
      const clean=sanitizeStderrLine(raw);
      if(!clean)continue;
      record.stderr.push(clean);
      if(record.stderr.length>MAX_STDERR_LINES)record.stderr.shift();
    }
    if(this.record===record)this.lastStderr=[...record.stderr];
  }
  applyWeakNetworkDecision(record,decision){
    if(!decision)return;
    try{this.onDiagnostic({type:'weak-network',...decision});}catch{}
    if(decision.action==='bitrate' && typeof this.requestLiveBitrate==='function'){
      try{
        const accepted=this.requestLiveBitrate(decision.budgetKbps,record);
        if(accepted===false)record.weakNetwork?.onRateRejected(record.intent.options.bitrate||12000,this.now());
      }catch{record.weakNetwork?.onRateRejected(record.intent.options.bitrate||12000,this.now());}
    }
  }
  handleWeakNetworkStatistics(record,event){
    if(!record.weakNetwork)return;
    if(!record.lastStatsSample){record.lastStatsSample={...event};return;}
    const elapsedMs=event.elapsedMs-record.lastStatsSample.elapsedMs;
    if(elapsedMs<1000)return;
    const delta={
      elapsedMs,
      receivedFrames:event.receivedFrames-record.lastStatsSample.receivedFrames,
      renderedFrames:event.renderedFrames-record.lastStatsSample.renderedFrames,
      videoBytes:event.videoBytes-record.lastStatsSample.videoBytes
    };
    record.lastStatsSample={...event};
    this.applyWeakNetworkDecision(record,record.weakNetwork.observeStatistics(delta,this.now()));
  }
  handleWeakNetworkProgress(record,progress){
    if(!record.weakNetwork)return;
    this.applyWeakNetworkDecision(record,record.weakNetwork.observeProgress(progress,this.now()));
  }
  acceptBitrate(record,budget){
    if(this.currentSession()!==record||!Number.isInteger(budget)||budget<1000||budget>100000)return false;
    this.intent.options=Object.freeze({...this.intent.options,bitrate:budget});
    record.weakNetwork?.onRateApplied(budget,this.now());
    return true;
  }
}
module.exports={StreamViewer,WeakNetworkController,envelope,executable,videoOptionsCapability,sanitizeStderrLine};
