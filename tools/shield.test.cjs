const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs'), vm = require('node:vm');
const src = fs.readFileSync(__dirname+'/../app/src/main/assets/shield-youtube.js','utf8');

function browser(mask=15,hostname='m.youtube.com',exempt=false) {
  let t=10, tick=0, ad=false, clicks=0, next=0, slide, original;
  const messages=[], queue=new Map(), events={}, listeners={};
  function advance(ms) {
    const end=t+ms;
    for (;;) {
      const task=[...queue].sort((a,b)=>a[1].at-b[1].at)[0];
      if (!task || task[1].at>end) break;
      queue.delete(task[0]); t=task[1].at; task[1].fn();
    }
    t=end;
  }
  const v={muted:false, playbackRate:1.5, paused:false,currentTime:41,duration:NaN,currentSrc:'',ended:false};
  const btn={disabled:false,getAttribute(){return null},getClientRects(){return [{}]},click(){clicks++}};
  const p={isConnected:true,classList:{contains:k=>ad && k==='ad-showing'},
    querySelector:s=>s==='video'?v:btn};
  const document={
    hidden:false, documentElement:{},head:{appendChild(){}},createElement(){return {}},
    querySelector:s=>s.startsWith('#navigation')?{click(){next++}}:null,
    querySelectorAll:()=>[],getElementById:id=>id==='movie_player'?p:id==='shorts-player'?slide:null,
    addEventListener(name,fn){events[name]=fn}
  };
  class XHR {
    open(){this.status=200;this.readyState=4;}
    get response(){return this.raw}
    get responseText(){return this.raw}
  }
  const ctx={URL, Response, Headers, document, XMLHttpRequest:XHR, location:{hostname,pathname:'/watch',href:'https://'+hostname+'/watch'},
    fetch:async()=>original, performance:{now:()=>t},setTimeout(fn,ms){queue.set(++tick,{at:t+ms,fn});return tick},
    clearTimeout:id=>queue.delete(id), MutationObserver:class {constructor(f){this.f=f} observe(target){target.mutate=this.f} disconnect(){}},
    addEventListener(name,fn){listeners[name]=fn},AstraXShieldStats:{postMessage:s=>messages.push(JSON.parse(s))},
    AstraXAdGuard:{shieldExempt:()=>exempt}
  };
  ctx.window=ctx;
  vm.runInNewContext('('+src+')(mask,["adPlacementRenderer"])',Object.assign(ctx,{mask}));
  advance(100);
  return {ctx,v,btn,events,listeners,messages,advance,clicks:()=>clicks,next:()=>next,pending:()=>queue.size,
    setAd(x){ad=x;p.mutate();advance(50)},
    setSlide(id,marked){ctx.location.pathname='/shorts/'+id;
      slide={getAttribute:()=>id,matches:()=>marked,querySelector:()=>null,classList:{contains:()=>false}};
      events.scroll();advance(150)},
    async request(payload,path='/youtubei/v1/browse') {
      original=new Response(typeof payload==='string'?payload:JSON.stringify(payload),{headers:{'content-type':'application/json'}});
      return (await ctx.fetch(path)).text();
    }};
}
for (const item of [{isAd:true},{adSlotMetadata:{}},{adLayoutRenderer:{}},{shortsAdRenderer:{}},
  {reelWatchEndpoint:{inputType:'SEEDLESS_AD'}},{richItemRenderer:{content:{promotedVideoRenderer:{}}}}]) {
  test('remove '+JSON.stringify(item),async()=>{
    const b=browser();
    const keep=[{reelWatchEndpoint:{inputType:'UPLOAD'}},{inlinePlaybackEndpoint:{},movingThumbnailDetails:{},isAd:false}];
    assert.deepEqual(JSON.parse(await b.request({contents:[item,...keep]})).contents,keep);
  });
}
test('player, midroll, list key and caption preservation',async()=>{
  const b=browser(), data={adPlacementRenderer:{},adPlacements:[{}],adSlots:[{}],playerAds:[{}],adBreakParams:{},captions:{id:1}};
  b.ctx.ytInitialPlayerResponse={...data};
  assert.deepEqual(b.ctx.ytInitialPlayerResponse,{captions:{id:1}});
  assert.deepEqual(JSON.parse(await b.request({playerResponse:data},'/youtubei/v1/player')),{playerResponse:{captions:{id:1}}});
  b.advance(900);assert.deepEqual(b.messages,[[2,0,0]]);
});
test('unrelated origins and malformed payloads fail open',async()=>{
  const b=browser(), bad='{"adSlots":';
  assert.equal(await b.request(bad),bad);
  assert.equal(await b.request({adSlots:[1]},'https://example.org/youtubei/v1/player'),'{"adSlots":[1]}');
  b.advance(800);assert.deepEqual(b.messages,[[0,0,1]]);
});
test('site exceptions, exact host boundaries, no global JSON hook',()=>{
  for(const b of [browser(15,'notyoutube.com'),browser(15,'www.youtube.com',true)]) assert.equal(b.ctx.__axShieldInstalled,undefined);
  assert.equal(vm.runInNewContext('JSON.parse(\'{"adSlots":[1]}\').adSlots.length',browser().ctx),1);
});
test('reused XHR processes each response once',()=>{
  const b=browser(),x=new b.ctx.XMLHttpRequest();
  for(let i=0;i<2;i++){
    x.open('POST','/youtubei/v1/reel/reel_watch_sequence');
    x.responseType='json';x.raw={entries:[{isAd:true}]};
    assert.deepEqual(x.response.entries,[]); assert.deepEqual(x.response.entries,[]);
  }
  b.advance(900);assert.deepEqual(b.messages,[[2,0,0]]);
});
test('Custom toggles are independent',async()=>{
  const b=browser(1),items=[{isAd:true},{shortsAdRenderer:{}}];
  assert.deepEqual(JSON.parse(await b.request({items,playerAds:[{}]})),{items});
  assert.equal(await browser(0).request({playerAds:[1]}),'{"playerAds":[1]}');
});
test('standard does not modify playback speed, pause or time',()=>{
  const b=browser();b.v.paused=true;b.setAd(true);b.advance(1200);b.setAd(false);b.advance(700);
  assert.equal(b.clicks(),1);assert.equal(b.v.currentTime,41);assert.equal(b.v.paused,true);
  assert.equal(b.v.playbackRate,1.5);assert.equal(b.pending(),0);assert.deepEqual(b.messages,[[0,1,0]]);
});
test('strict restores rate and mute on end, waiting and page hide',()=>{
  for(const event of ['end','waiting','pagehide']){
    const b=browser(63);b.setAd(true);assert.equal(b.v.playbackRate,16);assert.equal(b.v.muted,true);
    if(event==='end')b.setAd(false);else (b.events[event]||b.listeners[event])({target:b.v});
    assert.equal(b.v.playbackRate,1.5);assert.equal(b.v.muted,false);
  }
});
test('strict time limit and manual changes',()=>{
  const b=browser(63);b.btn.disabled=true;b.setAd(true);b.v.playbackRate=2;b.advance(8500);
  assert.equal(b.v.playbackRate,2);assert.equal(b.v.muted,false);assert.equal(b.clicks(),0);assert.equal(b.pending(),0);
  assert.deepEqual(b.messages,[[0,0,1]]);
});
test('Shorts advance once and count after the slide changes',()=>{
  const b=browser();b.setSlide('one',true);b.setSlide('one',true);b.setSlide('two',false);
  b.advance(3500);assert.equal(b.next(),1);assert.deepEqual(b.messages,[[0,1,0]]);
});

test('fast seeks a slipped pre-roll to its end once per ad (PR #3 port)',()=>{
  const b=browser(31); // player+feed+shorts+skip+fast
  Object.assign(b.v,{duration:30,currentSrc:'ad-1',currentTime:2});
  b.setAd(true);
  assert.equal(b.v.currentTime,29.95);
  // Player resets the ad clock: same src+duration must not loop-seek.
  b.v.currentTime=2; b.advance(1200);
  assert.equal(b.v.currentTime,2);
  // A different ad (new src+duration) in the same break seeks again.
  Object.assign(b.v,{duration:15,currentSrc:'ad-2',currentTime:1});
  b.advance(1200);
  assert.equal(b.v.currentTime,14.95);
});
test('seek never touches content, standard mode, or long durations',()=>{
  const content=browser(31);
  Object.assign(content.v,{duration:30,currentSrc:'movie',currentTime:2});
  content.advance(1200); // not ad-showing
  assert.equal(content.v.currentTime,2);
  const standard=browser(15); // skip without fast
  Object.assign(standard.v,{duration:30,currentSrc:'ad-1',currentTime:2});
  standard.setAd(true); standard.advance(600);
  assert.equal(standard.v.currentTime,2);
  const long=browser(31);
  Object.assign(long.v,{duration:600,currentSrc:'ad-long',currentTime:2});
  long.setAd(true); long.advance(600);
  assert.equal(long.v.currentTime,2); // 240s cap: misread content is never seeked
});
test('Kotlin port: QoE whitelist, ad beacons blocked, 204 first-party (PR #2 port)',()=>{
  const read=f=>fs.readFileSync(__dirname+'/../app/src/main/java/com/shivateja/astrax/'+f,'utf8');
  const blocker=read('AdBlocker.kt');
  for(const p of ['api/stats/playback','api/stats/qoe','api/stats/watchtime','api/stats/heartbeat','get_video_info'])
    assert.ok(blocker.includes('lowPath.startsWith("'+p+'")'),'whitelisted: '+p);
  for(const p of ['pagead/','api/stats/ads','api/stats/atr','ptracking'])
    assert.ok(blocker.includes('lowPath.startsWith("'+p+'")'),'still blocked: '+p);
  for(const f of ['BrowserState.kt','CustomTabs.kt']) {
    const srcText=read(f);
    assert.ok(srcText.includes('204, "No Content"'),f+' returns 204 for blocked YT first-party');
    assert.ok(srcText.includes('ytFirstParty'),f+' scopes 204 to YouTube first-party hosts');
  }
});
