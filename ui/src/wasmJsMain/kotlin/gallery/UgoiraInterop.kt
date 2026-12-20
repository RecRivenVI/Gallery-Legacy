@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package gallery

import kotlin.js.*

@JsFun(
    """(box,source,loaded,failed)=>{
 const canvas=box.firstChild, context=canvas.getContext('2d'), abort=new AbortController();
 const frames=new Map(), encoded=new Map(), url=new URL(source,location.href);
 const decodedBudget=96*1024*1024, encodedBudget=64*1024*1024;
 let delays=[], index=0, due=0, animation=0, active=false, loading=false, ready=false;
 let largestFrame=1, encodedBytes=0;
 const hold=()=>Math.max(2,Math.min(6,Math.floor(decodedBudget/largestFrame)));
 const short=()=>delays.length<=hold();
 const frameWindow=()=>short()?delays.length:Math.min(5,hold());
 const distance=n=>(n-index+delays.length)%delays.length;
 function error(){
  if(abort.signal.aborted)return;
  close();failed();
 }
 function close(){
  abort.abort();cancelAnimationFrame(animation);document.removeEventListener('visibilitychange',wake);
  for(const frame of frames.values())frame.close();
  frames.clear();encoded.clear();
 }
 function takeEncoded(n){
  const blob=encoded.get(n);
  if(blob){encoded.delete(n);encoded.set(n,blob)}
  return blob;
 }
 function rememberEncoded(n,blob){
  if(encoded.has(n))return;
  while(encodedBytes+blob.size>encodedBudget&&encoded.size){
   const oldest=encoded.keys().next().value;
   encodedBytes-=encoded.get(oldest).size;encoded.delete(oldest);
  }
  encoded.set(n,blob);encodedBytes+=blob.size;
 }
 async function frameBlob(n){
  const cached=takeEncoded(n);
  if(cached)return cached;
  const frameUrl=new URL(url);frameUrl.searchParams.set('frame',String(n));
  if(ready)frameUrl.searchParams.set('count',String(Math.min(8,delays.length-n)));
  const response=await fetch(frameUrl,{signal:abort.signal});
  if(!response.ok)throw Error('frame');
  if(!ready){
   const blob=await response.blob();
   if(abort.signal.aborted)throw Error('closed');
   rememberEncoded(n,blob);return blob;
  }
  const data=await response.arrayBuffer(), sizes=new DataView(data);
  if(abort.signal.aborted)throw Error('closed');
  for(let offset=0,i=n;offset<data.byteLength;i++){
   const size=sizes.getUint32(offset);offset+=4;
   if(!size||offset+size>data.byteLength)throw Error('frame batch');
   rememberEncoded(i,new Blob([new Uint8Array(data,offset,size)]));offset+=size;
  }
  const blob=takeEncoded(n);
  if(!blob)throw Error('empty batch');
  return blob;
 }
 function draw(frame){
  if(canvas.width!==frame.width||canvas.height!==frame.height){
   canvas.width=frame.width;canvas.height=frame.height;
  }
  context.clearRect(0,0,canvas.width,canvas.height);
  context.drawImage(frame,0,0);
 }
 function trimDecoded(){
  for(const [n,frame] of frames)if(distance(n)>=frameWindow()){frames.delete(n);frame.close()}
 }
 async function fill(){
  if(loading||abort.signal.aborted||!delays.length)return;
  loading=true;
  try{
   for(let ahead=0;ahead<frameWindow();ahead++){
    const n=(index+ahead)%delays.length;
    if(frames.has(n))continue;
    const bitmap=await createImageBitmap(await frameBlob(n));
    if(abort.signal.aborted){bitmap.close();return}
    // Keep at least a current and a next frame, even on an unusually large canvas.
    largestFrame=Math.max(largestFrame,bitmap.width*bitmap.height*4);
    trimDecoded();
    if(distance(n)>=frameWindow()){bitmap.close();continue}
    frames.set(n,bitmap);
    if(!ready&&n===0){
     ready=true;draw(bitmap);loaded(bitmap.width,bitmap.height);
    }
   }
  }catch{error()}
  finally{loading=false}
 }
 function tick(now){
  animation=0;
  if(!active||document.hidden||abort.signal.aborted)return;
  if(ready&&(!short()||frames.size===delays.length)){
   if(!due)due=now+delays[index];
   const next=(index+1)%delays.length;
   if(now>=due&&frames.has(next)){
    const late=now-due>Math.max(100,delays[index]*2);
    index=next;draw(frames.get(index));
    due=(late?now:due)+delays[index];
    if(!short())trimDecoded();
   }
   if(!short())void fill();
  }
  animation=requestAnimationFrame(tick);
 }
 function wake(){
  if(active&&!document.hidden&&!animation&&!abort.signal.aborted)animation=requestAnimationFrame(tick);
  if(!active||document.hidden){cancelAnimationFrame(animation);animation=0;due=0}
 }
 box.galleryAnimation={close,active:value=>{if(active!==value){active=value;wake()}}};
 document.addEventListener('visibilitychange',wake);
 fetch(url,{signal:abort.signal}).then(r=>{if(!r.ok)throw Error('timing');return r.json()}).then(data=>{
  if(abort.signal.aborted)return;
  delays=data.delays;
  if(!Array.isArray(delays)||!delays.length||delays.some(d=>!Number.isInteger(d)||d<=0))throw Error('delays');
  void fill();wake();
 }).catch(error);
}"""
)
internal external fun startUgoira(
    box: JsAny,
    source: String,
    loaded: (Int, Int) -> Unit,
    failed: () -> Unit,
)

@JsFun(
    """(box,active,fallback)=>{
 box.galleryAnimation?.active(active);
 if(!fallback)return;
 const video=box.firstChild;
 video.loop=true;video.muted=true;
 if(active){if(video.paused)video.play().catch(()=>{})}
 else video.pause();
}"""
)
internal external fun activateUgoira(box: JsAny, active: Boolean, fallback: Boolean)
