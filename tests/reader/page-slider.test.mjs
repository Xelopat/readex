import test from 'node:test'
import assert from 'node:assert/strict'
import {bindPageSlider} from '../../app/src/main/assets/page-slider.js'

function setup(start=106,max=101,strip){
    const track=new EventTarget(),slider=new EventTarget(),events=[]
    track.setPointerCapture=()=>{}
    Object.assign(slider,{parentElement:track,max,value:7,getBoundingClientRect:()=>({left:0,width:212})})
    const fine=[]
    const abort=bindPageSlider(slider,p=>events.push(p),()=>events.push('finish'),()=>events.push('cancel'),
        page=>fine.push(page),strip)
    const send=(type,x,y)=>track.dispatchEvent(Object.assign(new Event(type),{
        pointerId:1,isPrimary:true,button:0,clientX:x,clientY:y
    }))
    send('pointerdown',start,700)
    return {send,events,slider,abort,fine}
}
test('Home swipe on the middle of the range leaves the original page alone',()=>{
    for(const end of ['pointerup','pointercancel','lostpointercapture']){
        const {send,events,slider}=setup()
        send('pointermove',108,695)
        send(end,118,500)
        assert.deepEqual(events,['cancel'])
        assert.equal(slider.value,7)
    }
})
test('system interruption or swiping up after a short horizontal movement discards preview',()=>{
    for(const end of ['pointermove','pointercancel','lostpointercapture','hidden']){
        const {send,events,abort}=setup()
        send('pointermove',126,698)
        if(end==='hidden')abort()
        else send(end,120,500)
        send('pointerup',120,498)
        assert.deepEqual(events,[61,'cancel'])
    }
})
test('a tap and a horizontal drag still commit and expose both ends of the book',()=>{
    const tap=setup()
    tap.send('pointerup',106,702)
    assert.deepEqual(tap.events,[51,'finish'])
    const drag=setup()
    drag.send('pointermove',0,705)
    drag.send('pointerup',215,705)
    drag.send('lostpointercapture',215,705)
    assert.deepEqual(drag.events,[1,101,'finish'])
})

test('returning across the starting X with finger drift keeps the last horizontal choice',()=>{
    for(const direction of [1,-1]){
        const {send,events}=setup()
        send('pointermove',106+direction*70,706)
        send('pointermove',106,682)
        send('pointermove',106-direction*40,678)
        send('pointerup',106-direction*50,674)
        assert.deepEqual(events,[51+direction*35,51,51-direction*20,51-direction*25,'finish'])
    }
})
test('small horizontal changes survive drift but a real system cancel always rolls back',()=>{
    const adjustment=setup()
    adjustment.send('pointermove',118,700)
    adjustment.send('pointerup',112,686)
    assert.deepEqual(adjustment.events,[57,54,'finish'])
    const interrupted=setup()
    interrupted.send('pointermove',166,700)
    interrupted.send('pointercancel',136,684)
    interrupted.send('pointerup',136,684)
    assert.deepEqual(interrupted.events,[81,'cancel'])
})

test('pause during a fast drag allows single page adjustments in a long book',t=>{
    t.mock.timers.enable({apis:['setTimeout']})
    const {send,events,fine}=setup(10,2001)
    t.mock.timers.tick(300)
    send('pointermove',106,700)
    t.mock.timers.tick(300)
    assert.deepEqual(fine,[])
    t.mock.timers.tick(160)
    send('pointermove',116,699)
    send('pointermove',96,700)
    send('pointerup',96,700)
    assert.deepEqual(fine,[1001,1002,1000,null])
    assert.equal(events.at(-2),1000)
    assert.equal(events.at(-1),'finish')
})
test('holding slightly off the thumb preserves the original page despite jitter',t=>{
    t.mock.timers.enable({apis:['setTimeout']})
    const {send,events,fine}=setup(11,2001)
    t.mock.timers.tick(300)
    send('pointermove',13,701)
    t.mock.timers.tick(160)
    send('pointermove',23,701)
    send('pointerup',24,701)
    assert.deepEqual(fine,[7,8,null])
    assert.deepEqual(events,[7,8,'finish'])
})
test('an interrupted pause clears the timer and any precise preview',t=>{
    t.mock.timers.enable({apis:['setTimeout']})
    for(const delay of [100,550]){
        const {send,fine,events}=setup()
        t.mock.timers.tick(delay)
        send('pointercancel',106,700)
        t.mock.timers.tick(600)
        assert.deepEqual(fine,delay<450?[]:[51,null])
        assert.equal(events.at(-1),'cancel')
    }
})
test('precise movement respects both ends and does not slow down short books',t=>{
    t.mock.timers.enable({apis:['setTimeout']})
    for(const [x,edge] of [[45,1],[190,101]]){
        const {send,slider,fine}=setup(x)
        t.mock.timers.tick(500)
        send('pointerup',edge===1?-250:450,700)
        assert.equal(slider.value,edge)
        assert.equal(fine.at(-1),null)
    }
    const {send,fine,events}=setup(106,11)
    t.mock.timers.tick(600)
    send('pointerup',126,700)
    assert.deepEqual(fine,[])
    assert.deepEqual(events,[7,'finish'])
})

test('dense tracks keep the last preview when the finger rolls on lift',t=>{
    t.mock.timers.enable({apis:['setTimeout']})
    const {events,send}=setup(10,5479)
    send('pointermove',106,700)
    send('pointerup',108,700)
    assert.deepEqual(events,[2740,'finish'])
    const thumb=setup(8,5479)
    thumb.send('pointerup',9,702)
    assert.deepEqual(thumb.events,['finish'])
})
function precise(t){
    t.mock.timers.enable({apis:['setTimeout']})
    const strip=new EventTarget()
    strip.setPointerCapture=()=>{}
    const bindings=setup(10,5479,strip)
    bindings.send('pointerup',106,700)
    const adjust=(type,x,y=650)=>strip.dispatchEvent(Object.assign(new Event(type),{
        pointerId:2,isPrimary:true,button:0,clientX:x,clientY:y
    }))
    return {...bindings,adjust,strip}
}
test('tap a neighbour, drag one page in either direction and keep the strip briefly',t=>{
    const {adjust,events,strip,fine}=precise(t)
    strip.textContent='2741'
    adjust('pointerdown',100)
    adjust('pointerup',100)
    adjust('pointerdown',100)
    adjust('pointermove',108)
    adjust('pointermove',92)
    adjust('pointerup',90)
    adjust('lostpointercapture',90)
    assert.deepEqual(events,[2740,'finish',2741,'finish',2742,2740,'finish'])
    t.mock.timers.tick(4900)
    assert.equal(fine.at(-1),2740)
    t.mock.timers.tick(100)
    assert.equal(fine.at(-1),null)
})
test('after moving far the local scale regains single page resolution on pause',t=>{
    const {adjust,slider,events}=precise(t)
    adjust('pointerdown',60)
    adjust('pointermove',170)
    const far=Number(slider.value)
    assert.ok(far>2760)
    t.mock.timers.tick(240)
    adjust('pointermove',162)
    assert.equal(Number(slider.value),far-1)
    adjust('pointercancel',162)
    t.mock.timers.tick(5000)
    assert.equal(events.at(-1),'cancel')
})
test('a vertical swipe on the local strip does not confirm a page',t=>{
    const {adjust,events}=precise(t)
    adjust('pointerdown',100)
    adjust('pointermove',103,598)
    adjust('pointerup',104,580)
    assert.deepEqual(events,[2740,'finish','cancel'])
})
