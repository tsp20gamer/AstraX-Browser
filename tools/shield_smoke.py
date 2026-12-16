from playwright.sync_api import sync_playwright
from pathlib import Path
from json import loads
js=Path('app/src/main/assets/shield-youtube.js').read_text()
with sync_playwright() as p:
    browser=p.chromium.launch(channel='chrome')
    page=browser.new_page(viewport={'width':393,'height':852},is_mobile=True,service_workers='block')
    errors=[]
    page.on('pageerror',lambda e: errors.append(str(e)))
    def fixture(route):
        if 'youtubei/v1/' in route.request.url:
            return route.fulfill(status=200,json={'adSlots':[{}],'captions':{'lang':'en'},'items':[{'isAd':True},{'id':12}]})
        if route.request.resource_type=='document':
            return route.fulfill(status=200,content_type='text/html',body="""<!doctype html><meta name="viewport" content="width=device-width">
       <script>window.ytInitialPlayerResponse={playerAds:[{}],videoDetails:{title:"AstraX fixture"}};window.taps=0</script>
       <div id="movie_player" class="html5-video-player"><video muted playsinline></video><button class="ytp-ad-skip-button" onclick="taps++;this.parentElement.classList.remove('ad-showing')">Skip</button></div>
       <ytm-ad-slot-renderer>Promoted</ytm-ad-slot-renderer>""")
        route.abort()
    page.route('**/*',fixture)
    page.add_init_script('window.recorded=[];window.AstraXShieldStats={postMessage:x=>recorded.push(JSON.parse(x))};('+js+')(63,[]);')
    page.goto('https://m.youtube.com/watch?v=fixture')
    assert page.evaluate('ytInitialPlayerResponse')=={'videoDetails':{'title':'AstraX fixture'}}
    assert not page.locator('ytm-ad-slot-renderer').is_visible()
    assert page.evaluate("fetch('/youtubei/v1/player',{method:'POST'}).then(r=>r.json())")=={'captions':{'lang':'en'},'items':[{'id':12}]}
    assert page.evaluate("""()=>new Promise(ok=>{const x=new XMLHttpRequest();x.open('POST','/youtubei/v1/next');x.responseType='json';x.onload=()=>ok(x.response);x.send()})""")=={'captions':{'lang':'en'},'items':[{'id':12}]}
    page.evaluate("document.getElementById('movie_player').classList.add('ad-showing')")
    page.wait_for_function('window.taps===1',timeout=2500)
    page.wait_for_timeout(850)
    assert page.evaluate('taps')==1
    print('page stats',page.evaluate('recorded'))
    print('player data, CSS, fetch, XHR and skip passed')
    page.evaluate("""()=>{history.pushState({},'','/shorts/fixture');document.body.innerHTML='<ytm-reel-video-renderer is-ad style="display:block;height:100vh;width:100vw"><ad-badge-view-model></ad-badge-view-model></ytm-reel-video-renderer><button aria-label="Next video" onclick="taps++">Next</button>';document.dispatchEvent(new Event('yt-navigate-finish'))}""")
    page.wait_for_function('taps===2',timeout=2500)
    page.wait_for_timeout(950)
    assert page.evaluate('taps')==2
    print('Shorts SPA transition and one skip passed',errors)
    assert not errors
    browser.close()
