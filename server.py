"""BiFo paired relay. Single process, ephemeral sessions."""
import asyncio, io, json, os, secrets, time, zipfile
from pathlib import Path
from aiohttp import web, WSMsgType

ROOT = Path(__file__).parent
BASE = os.getenv('RENDER_EXTERNAL_URL') or os.getenv('PUBLIC_URL') or 'http://127.0.0.1:8765'
rooms, attempts = {}, {}
clock = time.monotonic
TTL, GRACE = 300, 120

def expire():
    for key, r in list(rooms.items()):
        if (not r['paired'] and clock() >= r['until']) or any(
            t and clock()-t >= GRACE for t in r['lost']):
            end(key)

def end(key):
    r = rooms.pop(key, None)
    if r:
        for w in r['ws']:
            if w is not None:
                asyncio.create_task(w.close(code=4001))

async def sweep(app):
    while True:
        await asyncio.sleep(2)
        expire()
        for k,t in list(attempts.items()):
            if clock()-t[0] > 60:
                attempts.pop(k,None)

async def lifecycle(app):
    task = asyncio.create_task(sweep(app))
    yield
    task.cancel()

def limited(ip):
    for k,limit in [('all',240), ('ip'+ip,30)]:
        start,n = attempts.get(k,(clock(),0))
        if clock()-start >= 60:
            start,n = clock(),0
        if n>=limit:
            return True
        attempts[k]=(start,n+1)
    return False

async def socket(req):
    if req.headers.get('Origin',BASE) != BASE:
        raise web.HTTPForbidden()
    w = web.WebSocketResponse(heartbeat=15, max_msg_size=16384,compress=False)
    await w.prepare(req)
    r = None
    side = 0
    key = ''
    try:
        hello = await w.receive_json(timeout=10)
        if not isinstance(hello,dict):
            return w
        op = hello.get('op')
        key = str(hello.get('code','')).upper().replace('-','').strip()
        expire()
        error = None
        if limited(req.remote or ''):
            error='busy'
        elif op=='create':
            if len(rooms)>=200:
                error='busy'
            else:
                while True:
                    key=''.join(secrets.choice('ABCDEFGHJKLMNPQRSTUVWXYZ23456789') for _ in range(8))
                    if key not in rooms:
                        break
                rooms[key]=dict(ws=[None,None],lost=[0,0],until=clock()+TTL,
                    tokens=[secrets.token_urlsafe(32) for _ in range(2)],paired=False)
        elif op=='join':
            side=1
            if key not in rooms or rooms[key]['paired'] or rooms[key]['ws'][0] is None:
                error='invalid'
            else:
                rooms[key]['paired']=True
        elif op=='resume':
            side=int(hello.get('role')=='receive')
            if key not in rooms or not secrets.compare_digest(
                    str(hello.get('token','')).encode(),rooms[key]['tokens'][side].encode()):
                error='expired'
        else:
            error='invalid'
        if error:
            await w.send_json(dict(event=error))
            return w
        r=rooms[key]
        old=r['ws'][side]
        r['ws'][side]=w
        r['lost'][side]=0
        if old is not None:
            asyncio.create_task(old.close(code=4002))
        await w.send_json(dict(event='welcome',code=key,token=r['tokens'][side],
                               paired=r['paired'],ttl=max(0,int(r['until']-clock()))))
        other=r['ws'][1-side]
        if other is not None:
            await w.send_json(dict(event='ready'))
            await other.send_json(dict(event='ready'))
        last=0
        async for msg in w:
            if rooms.get(key) is not r or r['ws'][side] is not w or msg.type!=WSMsgType.TEXT:
                break
            d=json.loads(msg.data)
            if not isinstance(d,dict):
                break
            if d.get('op')=='leave':
                end(key)
                break
            if d.get('op')=='ping':
                await w.send_json(dict(event='pong'))
            elif not side and d.get('op')=='data' and isinstance(d.get('packet'),dict):
                other=r['ws'][1]
                if other is not None and clock()-last>=0.04:
                    last=clock()
                    await asyncio.wait_for(other.send_json(dict(event='data',packet=d['packet'])),5)
    except (ValueError,TypeError,TimeoutError,ConnectionError,RecursionError):
        pass
    finally:
        if r and rooms.get(key) is r and r['ws'][side] is w:
            r['ws'][side]=None
            r['lost'][side]=clock()
            other=r['ws'][1-side]
            if other is not None and not other.closed:
                try:
                    await other.send_json(dict(event='offline'))
                except ConnectionError:
                    pass
        await w.close()
    return w

async def index(req):
    return web.FileResponse(ROOT/'index.html',headers={'Cache-Control':'no-store',
        'Content-Security-Policy':"default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self' "+BASE.replace('http','ws',1)+"; frame-ancestors 'none'; base-uri 'none'"})

async def package(req):
    b=io.BytesIO()
    with zipfile.ZipFile(b,'w',zipfile.ZIP_DEFLATED) as z:
        for role in ['Send','Receive']:
            z.writestr(role+'.url','[InternetShortcut]\r\nURL='+BASE+'/'+role.lower()+'\r\n')
        z.writestr('python/bifo.py',(ROOT/'client.py').read_text(encoding='utf8').replace('__ENDPOINT__',BASE.replace('http','ws',1)+'/ws'))
        for name in ['requirements.txt','README.md']:
            z.write(ROOT/name,'python/'+name)
    return web.Response(body=b.getvalue(),content_type='application/zip',
        headers={'Content-Disposition':'attachment; filename=BiFo-Clients.zip'})

async def health(req):
    return web.Response(text='OK')

app=web.Application()
app.cleanup_ctx.append(lifecycle)
for path in ['/','/send','/receive']:
    app.router.add_get(path,index)
app.router.add_get('/ws',socket)
app.router.add_get('/clients.zip',package)
app.router.add_get('/health',health)
if __name__=='__main__':
    web.run_app(app,host='0.0.0.0' if os.getenv('RENDER_EXTERNAL_URL') or os.getenv('PUBLIC_URL') else '127.0.0.1',
                port=int(os.getenv('PORT','8765')),access_log=None)
