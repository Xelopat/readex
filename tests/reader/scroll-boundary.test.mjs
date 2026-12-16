import test from 'node:test'
import assert from 'node:assert/strict'
import {visibleLineAnchor,turnPastVisibleLine} from '../../app/src/main/assets/reader-navigation.js'

function textLines(){
    const node={nodeType:3,data:'abcd',length:4}
    return {
        body:{},documentElement:{clientWidth:360},
        caretRangeFromPoint(x,y){
            return {startContainer:node,startOffset:Math.floor(y/24)}
        },
        createRange(){
            return {
                setStart(node,index){this.line=index},
                setEnd(){},
                collapse(){},
                getBoundingClientRect(){
                    const top=this.line*24+2
                    return {top,bottom:top+20,width:8,height:20}
                }
            }
        }
    }
}

test('the last full line excludes even a slightly clipped line in either direction',()=>{
    const doc=textLines()
    assert.equal(visibleLineAnchor(doc,0,70,1).line,2)
    assert.equal(visibleLineAnchor(doc,0,68,1).line,1)
    assert.equal(visibleLineAnchor(doc,26,96,-1).line,1)
    assert.equal(visibleLineAnchor(doc,28,96,-1).line,2)
    assert.equal(visibleLineAnchor(doc,28,44,1),null)
})

for(const direction of [1,-1]){
    test('a scroll turn aligns the outgoing line, then steps once, direction '+direction,async()=>{
        const boundary={direction},calls=[]
        const renderer={
            pageAlignment:0,
            async alignPageAt(anchor,edge){
                calls.push(['align',anchor,edge])
                this.pageAlignment=57
                return true
            },
            setPageAlignment(value){this.pageAlignment=value},
            render(){calls.push(['render',this.pageAlignment])},
            async scrollToAnchor(anchor){calls.push(['scroll',anchor])},
            // Entering another chapter resets the renderer alignment.
            async next(){calls.push('next');this.pageAlignment=0},
            async prev(){calls.push('prev');this.pageAlignment=0}
        }
        const step=direction>0?'next':'prev'
        assert.equal(await turnPastVisibleLine(renderer,'preview',boundary),true)
        assert.deepEqual(calls.splice(0),[['align','preview',-direction],step])
        assert.equal(boundary.alignment,57)
        assert.equal(await turnPastVisibleLine(renderer,'live',boundary),true)
        assert.deepEqual(calls,[['render',57],['scroll','live'],step])
    })
}

test('unavailable alignment leaves the single fallback step to the caller',async()=>{
    const boundary={direction:1}
    const renderer={alignPageAt:async()=>false}
    assert.equal(await turnPastVisibleLine(renderer,{},boundary),false)
    assert.equal(boundary.alignment,undefined)
})
