"""Use bifo.py from clients.zip for the automatically selected public endpoint."""
import asyncio
import sys
import json
import aiohttp

URL = '__ENDPOINT__'
if not URL.startswith('ws'):
    URL = 'ws://127.0.0.1:8765/ws'

async def connect(code=None, source=None, sink=None, on_code=None):
    """source() returns the newest dict or None. sink(packet) consumes received JSON."""
    sending = source is not None
    if not sending and not code:
        raise ValueError('Missing pairing code')
    token = ''
    delay = 1
    async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=None,sock_connect=12)) as client:
        while True:
            try:
                async with client.ws_connect(URL,heartbeat=15) as w:
                    await w.send_json(dict(op='resume' if token else ('create' if sending else 'join'),
                                           role='send' if sending else 'receive',token=token,code=code))
                    producer=None
                    async def push():
                        try:
                            while True:
                                value=await source()
                                if value is not None:
                                    await w.send_json(dict(op='data',packet=value))
                                await asyncio.sleep(0.05)
                        except Exception:
                            await w.close()
                            raise
                    try:
                        async for message in w:
                            if message.type!=aiohttp.WSMsgType.TEXT:
                                break
                            m=message.json()
                            ev=m['event']
                            if ev=='welcome':
                                token,code=m['token'],m['code']
                                delay=1
                                if sending and not m['paired']:
                                    if on_code:
                                        on_code(code)
                                    else:
                                        print('Pair:',code[:4]+'-'+code[4:],file=sys.stderr,flush=True)
                            elif ev=='ready':
                                print('Connected',file=sys.stderr)
                                if sending and producer is None:
                                    producer=asyncio.create_task(push())
                            elif ev=='offline':
                                print('Peer offline',file=sys.stderr)
                                if producer:
                                    producer.cancel()
                                    await asyncio.gather(producer,return_exceptions=True)
                                    producer=None
                            elif ev=='data':
                                await sink(m['packet'])
                            elif ev in ('invalid','expired','busy'):
                                raise ValueError('Pairing: '+ev)
                        if w.close_code in (4001,4002):
                            return
                    finally:
                        if producer:
                            producer.cancel()
                            result,=await asyncio.gather(producer,return_exceptions=True)
                            if isinstance(result,Exception):
                                raise result
            except (aiohttp.ClientError,ConnectionError,TimeoutError):
                pass
            print('Reconnecting...',file=sys.stderr)
            await asyncio.sleep(delay)
            delay=min(delay*2,8)

async def output(packet):
    print(json.dumps(packet,ensure_ascii=False),flush=True)

async def read_line():
    line=await asyncio.to_thread(sys.stdin.readline)
    if not line:
        raise EOFError('Input stream closed')
    return json.loads(line)

if __name__=='__main__':
    try:
        if sys.argv[1:]==['send']:
            asyncio.run(connect(source=read_line))
        else:
            asyncio.run(connect(code=input('Pair code: '),sink=output))
    except (KeyboardInterrupt,EOFError):
        pass
