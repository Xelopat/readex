import test from 'node:test'
import assert from 'node:assert/strict'
import {detectMode,pagePart,pageStep,contentBounds,pinch,imageGestures} from '../../app/src/main/assets/image-layout.js'

test('a standard cover does not turn a series of long strips into a page book',()=>{
    assert.equal(detectMode('yesandrighttoleft',[1.4,6,5]),'strip')
    assert.equal(detectMode('yesandrighttoleft',[1.4,.74,1.42]),'manga')
    assert.equal(detectMode('no',[.8,1.5,1.3]),'comic')
    assert.equal(detectMode('',[]),'comic')
})
test('right to left paging traverses both halves without changing the physical page',()=>{
    const rect={x:20,y:10,w:2100,h:1600}
    assert.deepEqual(pagePart(rect,true,true,0),{...rect,x:1070,w:1050,halves:true,part:0})
    assert.equal(pagePart(rect,true,true,1).x,20)
    assert.equal(pagePart(rect,true,false,0).x,20)
    assert.equal(pagePart(rect,true,false,-1).x,1070)
    assert.deepEqual(pageStep(1,3,0,true,1),{image:1,part:1})
    assert.deepEqual(pageStep(1,3,1,true,1),{image:2,part:0})
    assert.deepEqual(pageStep(2,3,0,false,-1),{image:1,part:-1})
    assert.deepEqual(pageStep(1,3,1,true,-1),{image:1,part:0})
    assert.equal(pageStep(0,3,0,true,-1),null)
    assert.equal(pageStep(2,3,1,true,1),null)
})
test('portrait pages and intact spreads never get a phantom extra half',()=>{
    for(const [w,split] of [[1000,true],[2100,false]]){
        const rect={x:0,y:0,w,h:1500}
        assert.deepEqual(pagePart(rect,split,true,-1),{...rect,part:0,halves:false})
    }
})
test('trimming ignores isolated flecks and does not eat a blank or full bleed scan',()=>{
    const data=new Uint8ClampedArray(100*100*4).fill(255)
    const whole={x:0,y:0,w:100,h:100}
    assert.deepEqual(contentBounds(data,100,100),whole)
    data[0]=0
    for(let i=10;i<90;i++)data.fill(20,(i*100+10)*4,(i*100+90)*4)
    for(let i=3;i<data.length;i+=4)data[i]=255
    assert.deepEqual(contentBounds(data,100,100),{x:8,y:8,w:84,h:84})
    data.fill(128)
    assert.deepEqual(contentBounds(data,100,100),whole)
})
test('pinch uses the moving midpoint, ends once and distinguishes cancellation',()=>{
    const target=new EventTarget(),calls=[]
    pinch(target,p=>({move:(scale,q)=>calls.push([p.x,scale,q.x]),end:cancel=>calls.push(cancel)}))
    const emit=(type,...xs)=>target.dispatchEvent(Object.assign(new Event(type,{cancelable:true}),{
        touches:xs.map(clientX=>({clientX,clientY:100}))
    }))
    emit('touchstart',10)
    emit('touchstart',10,40)
    emit('touchmove',10,70)
    emit('touchend',10)
    emit('touchend')
    emit('touchstart',10,40)
    emit('touchcancel')
    assert.deepEqual(calls,[[25,2,40],false,true])
})

function gestureSurface(options={}){
    const surface=Object.assign(new EventTarget(),{
        style:{},clientWidth:400,clientHeight:800,isConnected:true,
        closest:()=>null,getBoundingClientRect:()=>({left:0,top:0,width:400,height:800})
    })
    const moves=[]
    const gestures=imageGestures(surface,{
        enabled:()=>true,swiped:()=>false,apply:()=>{},tap:()=>assert.fail('unexpected tap'),
        prepare:start=>(scale,p)=>moves.push([scale,p.x-start.x,p.y-start.y]),...options
    })
    const send=(type,props)=>surface.dispatchEvent(Object.assign(new Event(type,{cancelable:true}),props))
    const touch=(type,...points)=>send('touch'+type,{
        touches:points.map(([clientX,clientY])=>({clientX,clientY})),
        changedTouches:[{clientX:0,clientY:0}]
    })
    return {gestures,moves,surface,touch,click:x=>send('click',{clientX:x,clientY:300})}
}

test('comic turn zones respond immediately while the center and zoomed page accept double taps',()=>{
    const turns=[]
    const {gestures,click}=gestureSurface({
        turnOnTap:x=>x>.7&&turns.push(x)
    })
    click(380)
    click(380)
    assert.deepEqual(turns,[.95,.95])
    assert.equal(gestures.zoomed(),false)
    click(200)
    click(200)
    assert.equal(gestures.zoomed(),true)
    click(380)
    click(380)
    assert.equal(gestures.zoomed(),false)
    assert.equal(turns.length,2)
    gestures.close()
})

test('a zoomed strip pans diagonally with the remaining finger and with a new drag',()=>{
    const {gestures,moves,surface,touch}=gestureSurface()
    touch('start',[100,200],[200,200])
    touch('move',[50,230],[250,230])
    assert.equal(surface.style.touchAction,'none')
    touch('end',[50,230])
    assert.equal(touch('move',[80,180]),false)
    touch('end')
    touch('start',[240,300])
    touch('move',[170,390])
    touch('end')
    assert.deepEqual(moves,[[2,0,30],[2,30,-50],[2,-70,90]])
    gestures.reset()
    assert.equal(surface.style.touchAction,'')
    touch('start',[170,390])
    assert.equal(touch('move',[180,220]),true)
    assert.equal(moves.length,3)
})
