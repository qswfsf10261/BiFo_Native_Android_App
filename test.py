"""Start server.py locally before running this test."""
import asyncio,io,zipfile,aiohttp
from client import connect

async def main():
    async with aiohttp.ClientSession() as c:
        async with c.get('http://127.0.0.1:8765/clients.zip') as res:
            z=zipfile.ZipFile(io.BytesIO(await res.read()))
            assert b'127.0.0.1:8765/send' in z.read('Send.url')
            assert b'ws://127.0.0.1:8765/ws' in z.read('python/bifo.py')
    pair=asyncio.Queue()
    out=asyncio.Queue()
    async def sample():
        return {'source_type':'bike','data':{'rpm':92}}
    a=asyncio.create_task(connect(source=sample,on_code=pair.put_nowait))
    key=await pair.get()
    b=asyncio.create_task(connect(code=key,sink=out.put))
    for _ in range(5):
        assert await out.get()==await sample()
    a.cancel()
    b.cancel()
    await asyncio.gather(a,b,return_exceptions=True)
    print('ZIP, pairing, 5 JSON packets OK')

asyncio.run(asyncio.wait_for(main(),8))
