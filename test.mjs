import vm from 'node:vm'
import fs from 'node:fs'
import assert from 'node:assert/strict'
const script=fs.readFileSync('index.html','utf8').split('<script>')[1].split('</script>')[0]
function page(role,key){
 const elements={}
 const c=vm.createContext({location:new URL('http://127.0.0.1:8765/'+role),WebSocket,setTimeout,setInterval,document:{getElementById:id=>elements[id]??={focus(){}}}})
 vm.runInContext(script,c)
 if(key){elements.entry.value=key;elements.join.onsubmit({preventDefault(){}})}
 return s=>vm.runInContext(s,c)
}
async function until(fn){
 for(let i=0;i<100;i++){if(fn())return;await new Promise(r=>setTimeout(r,80))}
 throw Error(String(fn))
}
const a=page('send')
await until(()=>a('token'))
const b=page('receive',a('key'))
await until(()=>b('seen>0'))
assert.equal(b("$('rpm').textContent"),a("$('rpm').textContent"))
console.log('Data OK')
const c=page('receive',a('key'))
await until(()=>c('ended'))
console.log('Reuse denied')
b('ws.close()')
await until(()=>b('seen>=3 && ready'))
console.log('Resume OK')
a("ws.send(JSON.stringify({op:'leave'}))")
await until(()=>b('ended'))
console.log('Leave OK')
process.exit(0)
