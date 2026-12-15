import test from 'node:test'
import assert from 'node:assert/strict'
import {createPassageSelection} from '../../app/src/main/assets/reader-selection.js'

function fixture(t,paged=false){
    const box={left:0,right:360,top:0,bottom:600,width:360,height:600}
    const canvas={scrollTop:0}
    const handles=['start','end'].map(selectionEdge=>Object.assign(new EventTarget(),{
        dataset:{selectionEdge},style:{setProperty(){}}
    }))
    const root=Object.assign(new EventTarget(),{
        querySelectorAll:()=>handles,prepend(){},setPointerCapture(){},getBoundingClientRect:()=>box
    })
    const frame={isConnected:true,closest:()=>paged?null:canvas,getBoundingClientRect:()=>box}
    const doc=Object.assign(new EventTarget(),{
        defaultView:{frameElement:frame},getSelection:()=>null,createElement:()=>({style:{}})
    })
    const node={isConnected:true,parentElement:{closest:()=>null}}
    const range={startContainer:node,endContainer:node,toString:()=>'selected',
        cloneRange:()=>({collapse(){},getBoundingClientRect:()=>box})}
    const globals={document:doc,window:new EventTarget(),innerWidth:360,location:{},
        getComputedStyle:()=>({}),selectedPassage:null,dismissPassage:null,saveSelectedPassage:null}
    for(const [name,value] of Object.entries(globals)){
        const previous=Object.getOwnPropertyDescriptor(globalThis,name)
        t.after(()=>previous?Object.defineProperty(globalThis,name,previous):delete globalThis[name])
        globalThis[name]=value
    }
    const selection=createPassageSelection(root,root,()=>true,()=>{},()=>true,async gesture=>{
        gesture.selection=true
        await Promise.resolve()
        paged=false
        return {doc,range}
    })
    selection.show(doc,range)
    function send(type,y){
        root.dispatchEvent(Object.assign(new Event(type),{pointerId:1,isPrimary:true,clientX:70,clientY:y}))
    }
    function swipe(start,end){
        send('pointerdown',start)
        send('pointermove',end)
        send('pointerup',end)
        send('click',end)
    }
    return {selection,canvas,swipe}
}

test('a vertical swipe retains the passage in either direction and a subsequent tap dismisses it',t=>{
    const {selection,canvas,swipe}=fixture(t)
    swipe(240,110)
    assert.equal(canvas.scrollTop,130)
    swipe(110,150)
    assert.equal(canvas.scrollTop,90)
    assert.equal(globalThis.selectedPassage(),'selected')
    swipe(160,163)
    assert.equal(selection.isActive(),false)
    assert.equal(canvas.scrollTop,90)
})

test('a swipe released before page reflow finishes applies once unless selection was dismissed',async t=>{
    const {selection,canvas,swipe}=fixture(t,true)
    swipe(200,125)
    assert.equal(canvas.scrollTop,0)
    await new Promise(resolve=>setImmediate(resolve))
    assert.equal(canvas.scrollTop,75)
    assert.equal(selection.isActive(),true)
    swipe(125,155)
    assert.equal(canvas.scrollTop,45)
})

test('dismissing during page reflow cancels pending scroll',async t=>{
    const {selection,canvas,swipe}=fixture(t,true)
    swipe(200,125)
    selection.dismiss()
    await new Promise(resolve=>setImmediate(resolve))
    assert.equal(canvas.scrollTop,0)
    assert.equal(selection.isActive(),false)
})
