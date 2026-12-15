import test from 'node:test'
import assert from 'node:assert/strict'
import {bindPageSlider} from '../../app/src/main/assets/page-slider.js'

function setup(start=106,max=101){
    const track=new EventTarget(),slider=new EventTarget(),events=[]
    track.setPointerCapture=()=>{}
    Object.assign(slider,{parentElement:track,max,value:7,getBoundingClientRect:()=>({left:0,width:212})})
    const fine=[]
    const abort=bindPageSlider(slider,p=>events.push(p),()=>events.push('finish'),()=>events.push('cancel'),
        page=>fine.push(page))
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
