import test from 'node:test'
import assert from 'node:assert/strict'
import {detectMode,pagePart,pageStep,contentBounds,pinch} from '../../app/src/main/assets/image-layout.js'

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
