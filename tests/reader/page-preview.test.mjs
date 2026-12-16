import test from 'node:test'
import assert from 'node:assert/strict'
import {adjacentPage,previewQueue,slidePage} from '../../app/src/main/assets/page-preview.js'

function liveStage(){
    const active=new Set()
    return {style:{},classList:{add:name=>active.add(name),remove:(...names)=>names.forEach(name=>active.delete(name)),contains:name=>active.has(name)}}
}
const chapters=[{}, {linear:'no'}, {}, {}]
test('preview follows linear chapters in both directions and resets alignment at the boundary',()=>{
    assert.deepEqual(adjacentPage(chapters,0,3,5,1,36),{index:0,offset:1,alignment:36})
    assert.deepEqual(adjacentPage(chapters,0,4,5,1,36),{index:2,offset:0,alignment:0})
    assert.deepEqual(adjacentPage(chapters,2,0,1,-1,50),{index:0,offset:1,alignment:0})
    assert.equal(adjacentPage(chapters,0,0,1,-1),null)
    assert.equal(adjacentPage(chapters,3,0,1,1),null)
})
test('concurrent preparation reuses a warmed page and skips stale requests',async()=>{
    let release
    const calls=[]
    const prepare=previewQueue(async target=>{
        calls.push(target)
        if(target===1)await new Promise(resolve=>{release=resolve})
    })
    const first=prepare('a',1)
    await Promise.resolve()
    const obsolete=prepare('b',2),latest=prepare('c',3)
    assert.equal(prepare('c',3),latest)
    release()
    assert.deepEqual(await Promise.all([first,obsolete,latest]),[false,false,true])
    assert.equal(await prepare('c',3),true)
    assert.deepEqual(calls,[1,3])
})
test('only the current page follows the finger and cancel leaves reading untouched',async()=>{
    const leaf=liveStage(),sheet={style:{}},shade={style:{}},events=[]
    const turn=slidePage({leaf,sheet,shade},400,1,Promise.resolve(true),()=>events.push('turn'),()=>events.push('close'))
    turn.move(135)
    await Promise.resolve()
    assert.equal(leaf.style.transform,'translate3d(-135px,0,0)')
    assert.ok(leaf.classList.contains('turning'))
    assert.equal(sheet.style.transform,undefined)
    assert.equal(sheet.style.visibility,'visible')
    const dim=shade.style.opacity
    assert.ok(dim>0)
    turn.move(260)
    assert.ok(shade.style.opacity<dim)
    turn.move(0)
    await turn.release(false)
    assert.equal(sheet.style.visibility,'hidden')
    assert.equal(leaf.style.transform,'')
    assert.equal(shade.style.opacity,'')
    assert.ok(!leaf.classList.contains('turning'))
    assert.deepEqual(events,['close'])
})
test('a late chapter load after cancellation cannot display a sheet or turn',async()=>{
    let resolve
    const leaf=liveStage(),sheet={style:{}},shade={style:{}}
    const turn=slidePage({leaf,sheet,shade},400,-1,new Promise(done=>{resolve=done}),()=>assert.fail(),()=>{})
    turn.move(330)
    await turn.release(false)
    resolve(true)
    await Promise.resolve()
    assert.equal(sheet.style.visibility,'hidden')
})
test('fast release waits for the destination and keeps it visible until the live page is ready',async t=>{
    const old=globalThis.requestAnimationFrame
    globalThis.requestAnimationFrame=callback=>callback()
    t.after(()=>{globalThis.requestAnimationFrame=old})
    let ready
    const leaf=liveStage(),sheet={style:{}},shade={style:{}},events=[]
    const turn=slidePage({leaf,sheet,shade},400,-1,new Promise(resolve=>{ready=resolve}),()=>{
        assert.equal(sheet.style.visibility,'visible')
        assert.equal(leaf.style.transform,'translate3d(400px,0,0)')
        assert.ok(leaf.classList.contains('from-left'))
        assert.equal(shade.style.opacity,0)
        assert.equal(sheet.style.transform,undefined)
        events.push('commit')
    },()=>events.push('close'))
    turn.move(400)
    const result=turn.release(true)
    assert.deepEqual(events,[])
    ready(true)
    await result
    assert.ok(!leaf.classList.contains('from-left'))
    assert.deepEqual(events,['commit','close'])
})

test('a stalled preview cannot block a turn or cover the live page later',async t=>{
    const old=globalThis.requestAnimationFrame
    globalThis.requestAnimationFrame=callback=>callback()
    t.after(()=>{globalThis.requestAnimationFrame=old})
    let ready,finish
    const leaf=liveStage(),sheet={style:{}},shade={style:{}},events=[]
    const turn=slidePage({leaf,sheet,shade},400,1,new Promise(resolve=>{ready=resolve}),()=>{
        events.push('commit')
        return new Promise(resolve=>{finish=resolve})
    },()=>events.push('close'))
    turn.move(200)
    const result=turn.release(true)
    await new Promise(resolve=>setTimeout(resolve,400))
    assert.deepEqual(events,['commit'])
    ready(true)
    await Promise.resolve()
    assert.notEqual(sheet.style.visibility,'visible')
    finish()
    await result
    assert.deepEqual(events,['commit','close'])
})
