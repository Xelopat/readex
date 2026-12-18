import test from 'node:test'
import assert from 'node:assert/strict'
import {scrollGuard} from '../../app/src/main/assets/scroll-guard.js'
import {bindPageSwipe} from '../../app/src/main/assets/page-swipe.js'
import {watchSelection} from '../../app/src/main/assets/reader-selection.js'

test('a selection release cannot reach the paginator, even after a full-width drag',async()=>{
    for(const direction of [1,-1])for(const cancelable of [true,false]){
        const x=direction>0?24:336
        let active=false,finished=0,turns=0,endpoint
        const doc=new EventTarget()
        doc.defaultView={frameElement:{isConnected:true,getBoundingClientRect:()=>({left:0,top:0})}}
        doc.getSelection=()=>({isCollapsed:true})
        doc.elementFromPoint=()=>null
        doc.caretRangeFromPoint=()=>({
            startContainer:{nodeType:3,parentElement:{closest:()=>null},length:4,data:'word'},
            startOffset:1,setStart(){},setEnd(){},cloneRange(){return {}},
            getClientRects:()=>[{left:x-10,right:x+10,top:90,bottom:110}]
        })
        watchSelection(doc,{enabled:()=>true,isActive:()=>active,show(){active=true},
            extend(anchor,x){endpoint=x},finishDrag(){finished++}},0)
        bindPageSwipe(doc,{enabled:()=>!active,width:()=>360,begin(){turns++}})
        // The paginator also recognizes swipes independently on touchend.
        doc.addEventListener('touchend',()=>turns++)
        function send(type,clientX){
            const point={clientX,screenX:clientX,clientY:100,screenY:100,identifier:1}
            doc.dispatchEvent(Object.assign(new Event(type,{cancelable}),
                {touches:type==='touchend'?[]:[point],changedTouches:[point]}))
        }
        send('touchstart',x)
        await new Promise(resolve=>setTimeout(resolve,5))
        if(cancelable)send('touchmove',180)
        send('touchend',360-x)
        assert.equal(endpoint,360-x)
        assert.equal(finished,1)
        assert.equal(turns,0)
        active=false
        send('touchstart',x)
        send('touchend',x)
        assert.equal(turns,1,'ordinary tap still reaches the page')
    }
})

function setup(width=360,connect){
    const target=new EventTarget(),events=[]
    connect?.(target)
    let enabled=true
    const swiped=bindPageSwipe(target,{
        enabled:()=>enabled,width:()=>width,
        begin(edge){
            events.push(['begin',edge])
            return {move:x=>events.push(x),release:ok=>events.push(['end',ok])}
        }
    })
    function send(type,screenX,screenY=100,id=1,count=1){
        // The local coordinates change as the iframe moves.
        const touch={identifier:id,screenX,screenY,clientX:12,clientY:100}
        const event=Object.assign(new Event('touch'+type,{cancelable:true}),{
            touches:type==='end'?[]:Array(count).fill(touch),changedTouches:[touch]
        })
        target.dispatchEvent(event)
        return event.defaultPrevented
    }
    return {target,send,events,swiped,disable:()=>{enabled=false}}
}

test('the page tracks displacement in both directions before release, even in a moving iframe',()=>{
    for(const edge of [1,-1]){
        const {send,events,swiped}=setup()
        send('start',205)
        assert.equal(send('move',205-edge*50),true)
        send('move',205-edge*90)
        assert.deepEqual(events,[['begin',edge],50,90])
        assert.equal(send('end',205-edge*95),true)
        assert.deepEqual(events.slice(3),[95,['end',true]])
        assert.ok(swiped())
    }
})
test('pulling back or crossing the start point cancels instead of turning twice',()=>{
    for(const end of [160,202,280]){
        const {send,events}=setup()
        send('start',205)
        send('move',50)
        send('move',end)
        send('end',end)
        assert.deepEqual(events.at(-1),['end',false])
        assert.ok(events[2]>=0)
    }
})
test('taps, vertical scrolling, selection and mismatched fingers stay out of page turns',()=>{
    for(const kind of ['tap','vertical','selection','different']){
        const {send,events,disable,swiped}=setup()
        send('start',225)
        if(kind==='selection')disable()
        if(kind==='vertical')assert.equal(send('move',210,175),false)
        assert.equal(send('end',kind==='tap'?222:45,100,kind==='different'?2:1),false)
        assert.deepEqual(events,[])
        assert.equal(swiped(),false)
    }
})
test('system cancellation and a second touch release the preview exactly once',()=>{
    for(const type of ['cancel','start','move']){
        const {send,events}=setup()
        send('start',286)
        send('move',124)
        send(type,116,100,1,2)
        send('end',100)
        assert.deepEqual(events,[['begin',1],162,['end',false]])
    }
})
test('a short swipe never commits, including a coalesced final event',()=>{
    for(const width of [320,400,800])for(const dx of [18,32,width/4-1,width/4,width/3]){
        const {send,events}=setup(width)
        send('start',100)
        assert.equal(send('end',100+dx),true)
        if(dx<width/4)assert.deepEqual(events,[])
        else assert.deepEqual(events.at(-1),['end',true])
    }
})
test('pulling back cancels well past the threshold in both directions, jitter does not',()=>{
    for(const edge of [1,-1])for(const [moves,commit] of [
        [[120,160,180,173],true],
        [[120,160,180,173,165],false],
        [[120,160,180,135,138],false],
        [[120,160,180,135,161],true],
        [[120,160,180,50,68],false],
    ]){
        const {send,events}=setup(400)
        send('start',200)
        for(const x of moves.slice(0,-1))send('move',200-edge*x)
        send('end',200-edge*moves.at(-1))
        assert.deepEqual(events.at(-1),['end',commit])
    }
})

test('vertical scrolling, rest and touch down never prepare a page; horizontal motion prepares one',async()=>{
    const {send,events}=setup(400)
    send('start',300,450)
    send('move',298,250)
    send('end',298,120)
    await new Promise(resolve=>setTimeout(resolve,220))
    send('start',300)
    assert.deepEqual(events,[])
    send('move',280)
    send('move',257)
    send('end',256)
    assert.deepEqual(events,[['begin',1],20,43,44,['end',false]])
})

test('one axis wins even if a gesture changes direction at 8 to 10 px',()=>{
    for(const inFrame of [true,false])for(const vertical of [true,false]){
        let inputs=0
        const connect=surface=>{
            surface.scrollTop=100
            surface.clientHeight=700
            scrollGuard(surface,()=>true,()=>inputs++)
        }
        const {target,send,events}=setup(360,inFrame?connect:null)
        if(!inFrame)connect(target)
        send('start',210,140)
        send('move',vertical?208:201,vertical?131:138)
        send('move',vertical?85:201,vertical?122:45)
        send('end',60,40)
        assert.equal(inputs>0,vertical)
        assert.equal(target.scrollTop!==100,vertical)
        assert.equal(events.length>0,!vertical)
    }
})

test('vertical motion during a pending turn is not carried into the new page',()=>{
    let busy=true
    const {target,send}=setup(360,surface=>{
        surface.scrollTop=500
        surface.clientHeight=600
        scrollGuard(surface,()=>true,()=>{},()=>busy)
    })
    send('start',125,220)
    assert.equal(send('move',125,135),true)
    assert.equal(target.scrollTop,500)
    busy=false
    send('move',125,115)
    assert.equal(target.scrollTop,520)
})
