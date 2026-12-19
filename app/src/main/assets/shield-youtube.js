function installShield(mask, extraKeys) {
  'use strict';
  if (!/(^|\.)youtube(-nocookie)?\.com$|^youtu\.be$/.test(location.hostname) || window.__axShieldInstalled) return;
  try {
    if (window.AstraXAdGuard && window.AstraXAdGuard.shieldExempt(location.hostname)) return;
  } catch (_) { return; }
  window.__axShieldInstalled = true;
  const player = mask & 1, feed = mask & 2, shorts = mask & 4, skip = mask & 8, fast = mask & 16;
  const counts = [0,0,0];
  let reportTimer;
  function flush() {
    clearTimeout(reportTimer);
    reportTimer = 0;
    if (!counts.some(Boolean)) return;
    try { window.AstraXShieldStats.postMessage(JSON.stringify(counts)); } catch (_) {}
    counts.fill(0);
  }
  function count(i, n=1) {
    if (!window.AstraXShieldStats || !n) return;
    counts[i] += n;
    if (!reportTimer) reportTimer = setTimeout(flush, 600);
  }
  const fields = new Set(['adPlacements','adSlots','playerAds','adBreakHeartbeatParams',
    'adBreakParams','playerLegacyDesktopWatchAdsRenderer','adInfoRenderer',
    'adBreaks','adBreakServiceRenderer','playerAdParams',...extraKeys]);
  const renderers = new Set(['adSlotRenderer','promotedSparklesWebRenderer',
    'promotedSparklesTextSearchRenderer','promotedVideoRenderer','compactPromotedVideoRenderer',
    'displayAdRenderer','inFeedAdLayoutRenderer','adBreakServiceRenderer','shortsAdRenderer',
    'reelAdRenderer','playerBytesAdLayoutRenderer','adLayoutRenderer','brandVideoSingletonRenderer',
    'reelItemAdRenderer','shortsAdLayoutRenderer','adBadgeViewModel','adSlotMetadata',
    'adSlotLoggingData','reelAdMetadata']);
  // Use the same markers for the cheap response check and structured matching.
  const hint = new RegExp('"(' + [...fields,...renderers,'isAd','adClientParams',
    'adBadge','inputType'].join('|') + ')"\\s*:');
  const own = (o,k) => Object.prototype.hasOwnProperty.call(o,k);
  function marked(x) {
    if (!x || typeof x !== 'object') return false;
    if (x.isAd === true || x.adBadge || x.adClientParams) return true;
    if (typeof x.inputType === 'string' && /(^|_)AD($|_)/i.test(x.inputType)) return true;
    return Object.keys(x).some(k => renderers.has(k) && x[k] != null && x[k] !== false);
  }
  function adItem(x, reel) {
    if (!x || typeof x !== 'object') return false;
    const endpoint = x.command?.reelWatchEndpoint || x.reelWatchEndpoint;
    const isShort = reel || endpoint || x.shortsLockupViewModel || x.reelItemRenderer ||
      x.shortsAdRenderer || x.reelAdRenderer || x.shortsAdLayoutRenderer || x.reelItemAdRenderer;
    if (!(isShort ? shorts : feed)) return false;
    return [x,x.richItemRenderer?.content,x.fulfillmentContent?.fulfilledLayout,
      x.command,endpoint,endpoint?.overlay?.reelPlayerOverlayRenderer,
      x.reelItemRenderer,x.shortsLockupViewModel].some(marked);
  }
  function clean(root, reel=false) {
    let visited = 0, removed = 0;
    const seen = new WeakSet();
    function visit(o, depth, isReel) {
      if (!o || typeof o !== 'object' || depth > 32 || seen.has(o) || ++visited > 30000) return;
      seen.add(o);
      if (Array.isArray(o)) {
        for (let j=o.length-1;j>=0 && visited<=30000;j--) {
          if (adItem(o[j],isReel)) { o.splice(j,1); removed++; }
          else visit(o[j],depth+1,isReel);
        }
        return;
      }
      let playerGroup = false;
      for (const k of Object.keys(o)) {
        if (player && fields.has(k)) {
          if (Array.isArray(o[k]) ? o[k].length : o[k]) playerGroup = true;
          delete o[k];
        } else visit(o[k],depth+1,isReel || /^(reelShelfRenderer|shortsLockupViewModel|reelWatchSequenceResponse)$/.test(k));
      }
      if (playerGroup) removed++;
    }
    try { visit(root,0,reel); } catch (_) { count(2); }
    count(0,removed);
    return removed > 0;
  }
  function api(input) {
    try {
      const u = new URL(input?.url || input,location.href);
      if (!/(^|\.)youtube(-nocookie)?\.com$|^youtubei\.googleapis\.com$/.test(u.hostname)) return '';
      return u.pathname.match(/^\/youtubei\/v1\/(player|next|reel|browse|search|get_watch|updated_metadata)(?:\/|$)/)?.[1] || '';
    } catch (_) { return ''; }
  }
  function rewrite(raw,kind) {
    if (!kind || typeof raw !== 'string' || raw.length > 8388608 || !hint.test(raw)) return raw;
    try {
      const prefix = raw.startsWith(")]}'\n") ? raw.slice(0,5) : '';
      const data = JSON.parse(raw.slice(prefix.length));
      return clean(data,kind==='reel') ? prefix + JSON.stringify(data) : raw;
    } catch (_) { count(2); return raw; }
  }
  if (player || feed || shorts) {
    for (const key of ['ytInitialPlayerResponse','ytInitialData']) {
      try {
        const desc = Object.getOwnPropertyDescriptor(window,key);
        if (desc && (!desc.configurable || desc.get || desc.set)) {
          clean(window[key]); continue;
        }
        let current = window[key];
        clean(current);
        Object.defineProperty(window,key,{configurable:true,enumerable:true,
          get(){ return current; },set(x){ current=x; clean(x); }});
      } catch (_) { count(2); }
    }
    const fetchOriginal = window.fetch;
    if (fetchOriginal) window.fetch = function(input) {
      const promise = fetchOriginal.apply(this,arguments);
      const kind = api(input);
      if (!kind) return promise;
      return promise.then(async res => {
        try {
          if (!res.ok || res.status===204 || !/json/i.test(res.headers.get('content-type') || '') ||
              Number(res.headers.get('content-length')) > 8388608) return res;
          const raw = await res.clone().text();
          const next = rewrite(raw,kind);
          if (raw===next) return res;
          const headers = new Headers(res.headers);
          headers.delete('content-length'); headers.delete('content-encoding');
          const out = new Response(next,{status:res.status,statusText:res.statusText,headers});
          for (const k of ['url','redirected','type']) Object.defineProperty(out,k,{value:res[k]});
          return out;
        } catch (_) { count(2); return res; }
      });
    };
    if (window.XMLHttpRequest) try {
      const proto = XMLHttpRequest.prototype, open = proto.open, memo = new WeakMap();
      proto.open = function(method,url) {
        memo.set(this,{kind:api(url)});
        return open.apply(this,arguments);
      };
      for (const key of ['responseText','response']) {
        const desc = Object.getOwnPropertyDescriptor(proto,key);
        if (!desc?.get || !desc.configurable) continue;
        Object.defineProperty(proto,key,{...desc,get() {
          const raw = desc.get.call(this), state = memo.get(this);
          if (!state?.kind || this.readyState!==4 || this.status<200 || this.status>=300) return raw;
          if (state.done && state.raw===raw) return state.out;
          let out = raw;
          if (typeof raw==='string') out = rewrite(raw,state.kind);
          else if (raw && this.responseType==='json') clean(raw,state.kind==='reel');
          Object.assign(state,{raw,out,done:true});
          return out;
        }});
      }
    } catch (_) { count(2); }
  }

  const isShort = () => location.pathname.startsWith('/shorts');
  const isAd = p => !!p && (p.classList.contains('ad-showing') || p.classList.contains('ad-interrupting'));
  const hidden = () => document.hidden && !window.__lqPipOn;
  const clock = () => performance.now();
  const slides = 'reel-video-in-sequence-new,reel-video-in-sequence,ytm-reel-video-renderer,ytd-reel-video-renderer,.reel-video-in-sequence-new,.reel-video-in-sequence';
  const badge = 'ad-badge-view-model,ytm-ad-badge,.ytp-ad-badge,ytm-shorts-ad-overlay-renderer,ytm-ad-player-overlay-renderer,ad-button-view-model,ytm-ad-slot-renderer,ytd-ad-slot-renderer';
  let lastShort, shortTime = -2000, pendingShort;
  function activeSlide() {
    const center = document.elementFromPoint?.(innerWidth/2,innerHeight/2)?.closest(slides);
    if (center) return center;
    for (const el of document.querySelectorAll(slides)) {
      const r = el.getBoundingClientRect();
      if (r.width>120 && r.top<=innerHeight/2 && r.bottom>=innerHeight/2) return el;
    }
  }
  function scanShorts() {
    if (!shorts || !isShort() || hidden() || window.__axRestorePaused) return;
    const slide = activeSlide() || document.getElementById('shorts-player');
    if (!slide) return;
    const id = slide.getAttribute('video-id') || location.pathname;
    if (pendingShort && (slide!==pendingShort.slide || id!==pendingShort.id)) {
      if (clock()-shortTime<3000) count(1);
      pendingShort=null;
    }
    const marked = slide.matches('[is-ad]:not([is-ad="false"]),[data-ad="1"]') ||
      slide.querySelector(badge) || isAd(slide) || isAd(slide.querySelector('.html5-video-player'));
    if (!marked) { lastShort=null; return; }
    if (lastShort===id || clock()-shortTime<850) return;
    lastShort=id; shortTime=clock();
    const next = document.querySelector('#navigation-button-down button,button[aria-label="Next video"]');
    pendingShort={slide,id};
    if (next && !next.disabled) next.click();
    else if (slide.nextElementSibling?.matches(slides)) slide.nextElementSibling.scrollIntoView({block:'start',behavior:'instant'});
    else document.dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowDown',code:'ArrowDown',bubbles:true}));
    setTimeout(() => {
      if (pendingShort?.slide===slide && pendingShort.id===id) {
        pendingShort=null;
        if (isShort() && !hidden()) count(2);
      }
    },3000);
  }

  let session, watch, observer, queued, watchdog;
  function restore() {
    if (!session) return;
    const {v,rate,mute,changedRate,changedMute} = session;
    if (changedRate && v.playbackRate===16) try { v.playbackRate=rate; } catch (_) {}
    if (changedMute && v.muted) try { v.muted=mute; } catch (_) {}
    session.changedRate=session.changedMute=false;
  }
  function finish(confirmed=false) {
    if (confirmed && session?.clicked && clock()-session.clicked<3500) count(1);
    restore(); session=null;
    clearTimeout(watchdog); watchdog=0;
  }
  function inspect() {
    if (hidden() || window.__axRestorePaused) { finish(); return; }
    if (isShort()) { finish(); scanShorts(); return; }
    if (!skip && !fast) return;
    const p = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
    if (watch!==p) {
      finish(); observer?.disconnect(); watch=p;
      if (p) {
        observer = new MutationObserver(schedule);
        observer.observe(p,{attributes:true,attributeFilter:['class']});
      }
    }
    if (!isAd(p)) { finish(true); return; }
    const v = p.querySelector('video');
    if (!v) return;
    if (session?.v!==v) {
      finish();
      session={v,rate:v.playbackRate,mute:v.muted,start:clock(),clicked:0};
      if (fast && !v.paused && !v.ended) {
        try {
          if (v.playbackRate<16) { v.playbackRate=16; session.changedRate=true; }
          if (!v.muted) { v.muted=true; session.changedMute=true; }
        } catch (_) { restore(); count(2); }
      }
    }
    if (clock()-session.start>7000 && !session.expired) {
      session.expired=true; restore(); count(2);
    }
    if (fast && !session.expired && !v.ended) {
      // Seek a slipped pre-roll straight to its end instead of only 16x
      // fast-forwarding (PR #3). Once per ad (src+duration key) so a player
      // that resets currentTime cannot loop-seek and stall; mute+16x stays
      // as fallback. Duration capped so misread content is never seeked.
      // Only reachable while ad-showing/ad-interrupting (checked above).
      try {
        const dur=v.duration;
        if (Number.isFinite(dur) && dur>1 && dur<=240 && v.currentTime<dur-0.6) {
          const key=(v.currentSrc||'')+'|'+Math.round(dur);
          if (session.seekedKey!==key) { session.seekedKey=key; v.currentTime=dur-0.05; }
        }
      } catch (_) {}
    }
    if (skip && !session.clicked) {
      const b = p.querySelector('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button,.ytp-ad-skip-button-container button,.ytp-ad-skip-button-slot button');
      if (b && !b.disabled && b.getAttribute('aria-disabled')!=='true' && b.getClientRects().length) {
        session.clicked=clock(); b.click();
      }
    }
    clearTimeout(watchdog);
    // Only watch an active break. Apart from the gated once-per-ad seek above,
    // never force play, reload, or dismiss playback errors.
    if (session && !session.expired) watchdog=setTimeout(schedule,550);
  }
  function schedule() {
    if (queued || hidden()) return;
    queued=setTimeout(() => {
      queued=0;
      try { inspect(); } catch (_) { finish(); count(2); }
    },isShort()?100:25);
  }
  const apiObject = {cheap:schedule,skip:schedule,shorts:scanShorts};
  window.__liquidYtApi=window.__lqYtAd=apiObject;
  function start() {
    if (feed && !document.getElementById('ax-yt-feed')) {
      const css=document.createElement('style'); css.id='ax-yt-feed';
      css.textContent='#masthead-ad,#player-ads,ytd-companion-slot-renderer,ytm-companion-slot,ytm-companion-ad-renderer,ytd-ad-slot-renderer,ytm-ad-slot-renderer,ytd-in-feed-ad-layout-renderer,ytm-in-feed-ad-layout-renderer,ytd-promoted-video-renderer,ytm-promoted-video-renderer,ytd-promoted-sparkles-web-renderer,ytm-promoted-sparkles-web-renderer,ytd-promoted-sparkles-text-search-renderer,ytm-promoted-sparkles-text-search-renderer,ytd-display-ad-renderer,ytm-display-ad-renderer,ytm-brand-video-singleton-renderer,ytm-ad-slot-view-model,ytd-ad-slot-view-model{display:none!important}';
      (document.head||document.documentElement).appendChild(css);
    }
    if (!(shorts || skip || fast)) return;
    const tree = new MutationObserver(records => {
      if (hidden()) return;
      if (isShort()) { schedule(); return; }
      if (!watch?.isConnected || session || records.some(r => r.target===watch)) schedule();
    });
    function observe() {
      tree.observe(document.documentElement,{childList:true,subtree:true});
      schedule();
    }
    function stop() {
      clearTimeout(queued); queued=0; tree.disconnect(); observer?.disconnect();
      watch=null; pendingShort=null; lastShort=null; finish(); flush();
    }
    window.addEventListener('pagehide',stop);
    window.addEventListener('pageshow',observe);
    document.addEventListener('visibilitychange',() => hidden()?stop():observe());
    document.addEventListener('yt-navigate-start',() => { finish(); pendingShort=null; lastShort=null; });
    for (const event of ['yt-navigate-finish','yt-page-data-updated','play','loadedmetadata','ended','emptied','error','waiting','playing']) {
      document.addEventListener(event,e => {
        if (e.target===session?.v && ['emptied','error','ended','waiting'].includes(event)) restore();
        schedule();
      },true);
    }
    document.addEventListener('scroll',() => { if (shorts && isShort()) schedule(); },{passive:true,capture:true});
    observe();
  }
  if (document.documentElement) start();
  else document.addEventListener('DOMContentLoaded',start,{once:true});
}
