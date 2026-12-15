export function quoteParts(text,title,author){
    if(!text?.trim())return null
    const clean=value=>(value??'').replace(/\s+/g,' ').trim()
    const source=[clean(author),clean(title)].filter(Boolean).join(', ')
    return {text:source?text.trim():text,source}
}
export function signedQuote(text,title,author){
    const parts=quoteParts(text,title,author)
    if(!parts)return ''
    return parts.source?parts.text+'\n\n— '+parts.source:parts.text
}

// Some books put the initial in its own span. Keep DOM offsets (including soft
// hyphens) so selecting the word works without touching the book or its CFIs.
const word=/[\p{L}\p{N}][\p{L}\p{M}\p{N}]*(?:[’'\u00ad\u2010\u2011-][\p{L}\p{M}\p{N}]+)*/u
const leading=/[^\s\u00ad\u200b-\u200f\ufeff]/u
export function openingTokens(text){
    const first=text.search(leading)
    if(first<0)return []
    const match=word.exec(text)
    const result=[]
    if(!match||match.index>first){
        const symbol=String.fromCodePoint(text.codePointAt(first))
        result.push([first,first+symbol.length])
    }
    if(match)result.push([match.index,match.index+match[0].length])
    return result
}

function openingTarget(doc,x,y){
    const at=doc.elementFromPoint(x,y)
    if(!at||at.closest('a[href],button,input,textarea,img,svg,[contenteditable=true]'))return
    const selector='p,h1,h2,h3,h4,h5,h6,li,blockquote,pre'
    // With no first-line indent a finger can land in the body's horizontal padding.
    const block=at.closest(selector)??doc.elementFromPoint(x+9,y)?.closest(selector)??
        doc.elementFromPoint(x-9,y)?.closest(selector)??at.closest('div')
    if(!block)return
    const walker=doc.createTreeWalker(block,NodeFilter.SHOW_TEXT)
    const runs=[]
    let text=''
    for(let node=walker.nextNode();node&&text.length<256;node=walker.nextNode()){
        if(!node.length||node.parentElement.closest('script,style,[hidden],rt,rp'))continue
        if(runs.length&&node.parentElement.closest('p,li,div,blockquote')!==runs[0].node.parentElement.closest('p,li,div,blockquote'))break
        runs.push({node,offset:text.length})
        text+=node.data.slice(0,256-text.length)
        if(word.test(text)&&/[\s.,!?;:]/u.test(text.slice(text.search(word))))break
    }
    let best,distance=Infinity
    for(const [start,end] of openingTokens(text)){
        if(end===256)continue
        const a=runs.find(r=>r.offset+r.node.length>start),b=runs.find(r=>r.offset+r.node.length>=end)
        if(a.node.parentElement.closest('a[href]'))continue
        const range=doc.createRange()
        range.setStart(a.node,start-a.offset)
        range.setEnd(b.node,end-b.offset)
        const rtl=doc.defaultView.getComputedStyle(a.node.parentElement).direction==='rtl'
        for(const rect of range.getClientRects()){
            if(!rect.width||!rect.height)continue
            const left=rect.left-x,right=x-rect.right
            const dy=Math.max(0,rect.top-y,y-rect.bottom)
            // Allow a slight miss toward the indent, never into the next word.
            if(dy>Math.min(4,rect.height*.18)||(rtl?right:left)>9||(rtl?left:right)>2)continue
            const gap=Math.max(0,left,right)+dy
            if(gap<distance){best=range;distance=gap}
        }
    }
    return best
}

export function watchSelection(surface,fallback,delay,pageDocument){
    let press,timer
    function cancel(){
        clearTimeout(timer)
        if(press?.extending)fallback.finishDrag()
        press=null
    }
    function apply(expired){
        if(!press||press.custom)return
        const {range,doc}=press,selection=doc.getSelection()
        if(!selection||!range.startContainer.isConnected){cancel();return}
        if(selection.isCollapsed){
            if(!expired)return
            cancel()
            fallback.show(doc,range)
            return
        }
        const actual=selection.getRangeAt(0)
        cancel()
        if(actual.startContainer!==range.startContainer||actual.endContainer!==range.endContainer||
            actual.startOffset!==range.startOffset||actual.endOffset!==range.endOffset){
            selection.setBaseAndExtent(range.startContainer,range.startOffset,range.endContainer,range.endOffset)
        }
    }
    surface.addEventListener('touchstart',event=>{
        cancel()
        const doc=pageDocument?pageDocument():surface
        if(event.touches.length!==1||!doc?.getSelection()?.isCollapsed)return
        const {clientX:x,clientY:y}=event.touches[0]
        // The narrow gutter outside a paginated iframe receives events on the
        // parent view. Map into its active document before testing the glyph.
        const frame=pageDocument&&doc.defaultView.frameElement?.getBoundingClientRect()
        const px=x-(frame?.left??0),py=y-(frame?.top??0)
        const custom=fallback.enabled()
        if(custom){
            if(fallback.isActive()||event.target.closest?.('button,a,input,textarea,img,svg,[contenteditable=true]'))return
            press={doc,x,y,time:performance.now(),custom}
            timer=setTimeout(()=>{
                if(!press||!doc.defaultView?.frameElement?.isConnected)return
                const range=openingTarget(doc,px,py)??wordAt(doc,px,py)
                if(range){
                    press.anchor=range
                    const box=doc.defaultView.frameElement.getBoundingClientRect()
                    press.px=px+box.left
                    press.py=py+box.top
                    press.sx=event.touches[0].screenX
                    press.sy=event.touches[0].screenY
                    fallback.show(doc,range)
                }
            },delay)
            return
        }
        const range=openingTarget(doc,px,py)
        if(!range)return
        press={doc,range,x,y,time:performance.now()}
        // Do not create a scripted range while the finger is down. Samsung
        // treats it as draggable text and suppresses the native handles.
    },{capture:true,passive:true})
    surface.addEventListener('touchmove',event=>{
        if(!press)return
        const point=event.touches[0]
        if(press.anchor&&fallback.isActive()){
            if(event.cancelable)event.preventDefault()
            event.stopImmediatePropagation()
            if(event.touches.length===1){
                const dx=point.screenX-press.sx,dy=point.screenY-press.sy
                if(Math.hypot(dx,dy)>5||press.extending){
                    press.extending=true
                    fallback.extend(press.anchor,press.px+dx,press.py+dy)
                }
            }
            return
        }
        if(event.touches.length!==1||Math.hypot(point.clientX-press.x,point.clientY-press.y)>8)cancel()
    },{capture:true,passive:false})
    surface.addEventListener('touchcancel',()=>{
        if(press?.custom){cancel();return}
        // Chromium takes over a long press just before its selectionchange.
        clearTimeout(timer)
        if(press&&performance.now()-press.time>=delay-40)timer=setTimeout(cancel,240)
        else cancel()
    },{capture:true,passive:true})
    surface.addEventListener('touchend',event=>{
        if(press?.custom){
            if(fallback.isActive()&&event.cancelable)event.preventDefault()
            cancel();return
        }
        if(!press||performance.now()-press.time<delay){cancel();return}
        // Wait for WebView to finish its long press before handling a miss.
        timer=setTimeout(()=>apply(true),48)
    },{capture:true,passive:false})
    surface.addEventListener('contextmenu',event=>{
        if(fallback.enabled()&&press?.custom)event.preventDefault()
    },true)
    if(!pageDocument)surface.addEventListener('selectionchange',()=>apply(false))
}

// Draw above the frame so Chromium never adds a second set of handles.
// Offsets stay in the original book DOM for CFI bookmarks.
export function tokenAt(text,offset){
    for(const match of text.matchAll(new RegExp(word.source+'|[^\\s]','gu'))){
        if(match.index>offset)break
        if(match.index+match[0].length>offset)return [match.index,match.index+match[0].length]
    }
}

// Both the long press and a new handle drag start in word mode. A retreat
// towards the anchor is a correction, even before the finger is lifted.
export function refineBoundary(side,direction,precise=false){
    return precise||side*direction<0
}

export function wordBoundary(text,offset,order){
    if(!order)return offset
    const token=tokenAt(text,order<0?offset:offset-1)
    return token?token[order<0?0:1]:offset
}

function wordAt(doc,x,y){
    const range=doc.caretRangeFromPoint(x,y)
    const node=range?.startContainer
    if(node?.nodeType!==3||node.parentElement.closest('a,button,input,textarea,[contenteditable=true]'))return
    const offset=range.startOffset
    // A caret identifies a gap. Test both neighboring glyphs against the finger.
    let nearest,dist=Infinity
    for(const index of [offset,offset-1]){
        if(index<0||index>=node.length)continue
        const token=tokenAt(node.data,index)
        if(!token)continue
        range.setStart(node,token[0])
        range.setEnd(node,token[1])
        for(const rect of range.getClientRects()){
            const gap=Math.max(0,rect.left-x,x-rect.right)+Math.max(0,rect.top-y,y-rect.bottom)
            if(gap<=5&&gap<dist){nearest=range.cloneRange();dist=gap}
        }
    }
    return nearest
}

export function selectionBand(first,last,left,right,rtl=false){
    const top=first.top,bottom=last.bottom
    if(last.top<first.bottom-2){
        return [[first.x,top],[last.x,top],[last.x,bottom],[first.x,bottom]]
    }
    const start=rtl?right:left,end=rtl?left:right
    // Join the outer rows across the line and paragraph gaps.
    const inset=Math.min(3,Math.max(0,(last.top-first.bottom)/2))
    const afterFirst=first.bottom+inset,beforeLast=last.top-inset
    return [[first.x,top],[end,top],[end,beforeLast],[last.x,beforeLast],
        [last.x,bottom],[start,bottom],[start,afterFirst],[first.x,afterFirst]]
}

export function toolbarY(top,bottom,min,max){
    const height=48,gap=32
    if(top-min>=height+gap)return top-gap-height
    if(max-bottom>=height+gap)return bottom+gap
    // A passage can occupy the entire viewport. Keep both ends reachable.
    return Math.max(min,Math.min(max-height,(top+bottom-height)/2))
}

function plainText(range){
    if(range.startContainer===range.endContainer)return range.toString()
    const fragment=range.cloneContents()
    for(const el of fragment.querySelectorAll('p,br,li,div,blockquote,h1,h2,h3,h4,h5,h6'))
        el.after('\n')
    return fragment.textContent.replace(/\n{3,}/g,'\n\n').trim()
}

export function selectionSpeed(y,top,bottom){
    const zone=Math.min(56,(bottom-top)/5)
    if(zone<=0)return 0
    const proximity=Math.min(1,Math.max(0,1-Math.min(y-top,bottom-y)/zone))
    return (y<(top+bottom)/2?-1:1)*proximity*(65+510*proximity)
}

export function createPassageSelection(root,stage,saveBookmark,visibilityChanged,enabled,prepareFlow){
    const handles=[...root.querySelectorAll('[data-selection-edge]')]
    const band=document.createElement('div')
    band.className='selection-band'
    root.prepend(band)
    let active,drag
    function dismiss(){
        if(!active)return false
        const {doc,events}=active
        stopTracking()
        active=null
        events.abort()
        root.hidden=true
        doc.getSelection()?.removeAllRanges()
        visibilityChanged()
        return true
    }
    function positionControls(){
        if(!active)return
        const {frame,range}=active
        if(!frame.isConnected||!range.startContainer.isConnected||range.collapsed){dismiss();return}
        const box=frame.getBoundingClientRect(), viewport=stage.getBoundingClientRect()
        let top=viewport.top,bottom=viewport.bottom
        const ends=[]
        for(const handle of handles){
            const start=handle.dataset.selectionEdge==='start'
            const boundary=range.cloneRange()
            boundary.collapse(start)
            const caret=boundary.getBoundingClientRect()
            const rect=caret.height?caret:Array.from(range.getClientRects()).at(start?0:-1)
            if(!rect){handle.hidden=true;continue}
            const x=box.left+(caret.height||start?rect.left:rect.right)
            const edge=box.top+(start?rect.top:rect.bottom)
            ends.push({x,top:box.top+rect.top,bottom:box.top+rect.bottom})
            if(start)top=Math.max(viewport.top,edge)
            else bottom=Math.min(viewport.bottom,edge)
            handle.hidden=x<viewport.left-1||x>viewport.right+1||
                box.top+rect.bottom<viewport.top||box.top+rect.top>viewport.bottom
            const center=Math.max(viewport.top+6,Math.min(viewport.bottom-6,edge+(start?-7:7)))
            handle.style.left=x+'px'
            handle.style.top=center+'px'
            handle.style.setProperty('--stem',Math.max(4,rect.height+(start?edge-center:center-edge))+'px')
            handle.selectionPoint={x,y:box.top+rect.top+rect.height/2}
        }
        if(ends.length===2){
            const [first,last]=ends
            // Use the paragraph box, not the indent or a ragged line's last glyph.
            const block=range.startContainer.parentElement.closest('p,li,blockquote,pre,h1,h2,h3,h4,h5,h6,div')
            const line=Array.from(block?.getClientRects()??[]).find(r=>r.width>0&&
                box.left+r.left<=first.x+1&&box.left+r.right>=first.x-1)
            const inset=Number.parseFloat(getComputedStyle(active.doc.body).paddingLeft)||0
            const left=Math.max(viewport.left,box.left+(line?.left??inset))
            const right=Math.min(viewport.right,box.left+(line?.right??box.width-inset))
            const rtl=getComputedStyle(range.startContainer.parentElement).direction==='rtl'
            const points=selectionBand(first,last,left,right,rtl)
            band.style.clipPath='polygon('+points.map(([x,y])=>x+'px '+(y-viewport.top)+'px').join(',')+')'
            band.style.top=viewport.top+'px'
            band.style.height=viewport.height+'px'
        }
        if(!drag){
            const min=viewport.top+3,max=viewport.bottom-3
            // When the anchor is off screen, leave the moving edge and the
            // text in the middle unobstructed.
            const y=handles[0].hidden?min:handles[1].hidden?max-48:toolbarY(top,bottom,min,max)
            location.href='/reader-selection?width='+innerWidth+'&y='+Math.round(y)
        }
    }
    function paint(range){
        active.range=range
        positionControls()
    }
    function show(doc,range){
        const frame=doc.defaultView?.frameElement
        if(!frame)return
        dismiss()
        const events=new AbortController()
        active={doc,frame,events}
        root.hidden=false
        const tracked={capture:true,passive:true,signal:events.signal}
        doc.addEventListener('scroll',positionControls,tracked)
        document.addEventListener('scroll',positionControls,tracked)
        window.addEventListener('resize',positionControls,tracked)
        visibilityChanged()
        paint(range)
    }
    function stopTracking(){
        if(!drag)return
        const current=drag
        if(active&&current.anchor&&current.side)
            active.adjusted=handles.find(handle=>handle.dataset.selectionEdge===(current.side<0?'start':'end'))
        drag=null
        current.ended=true
        cancelAnimationFrame(current.tick)
        current.release?.()
    }
    function finishDrag(){
        stopTracking()
        positionControls()
    }
    function moveEndpoint(){
        if(!drag||!active||drag.switching)return
        const {doc,frame}=active,box=frame.getBoundingClientRect()
        const viewport=stage.getBoundingClientRect()
        const x=Math.min(viewport.right-2,Math.max(viewport.left+2,drag.clientX-drag.x))
        const y=Math.min(viewport.bottom-4,Math.max(viewport.top+4,drag.clientY-drag.y))
        const caret=doc.caretRangeFromPoint(x-box.left,y-box.top)
        if(caret?.startContainer.nodeType!==3)return
        const range=(drag.anchor??active.range).cloneRange()
        const node=caret.startContainer,offset=caret.startOffset
        const order=range.comparePoint(node,offset)
        // Expand by words even when the user lifts their finger after the
        // long press. Shrinking or reversing the drag switches to exact carets.
        const direction=drag.previous?.comparePoint(node,offset)??0
        if(drag.anchor&&!drag.side&&order)drag.side=order
        const side=drag.anchor?drag.side:(drag.start?-1:1)
        drag.precise=refineBoundary(side??0,direction,drag.precise)
        drag.previous=caret.cloneRange()
        if(!drag.precise){
            if(!drag.anchor&&(drag.start?order>0:order<0))return
            const token=openingTarget(doc,x-box.left,y-box.top)??wordAt(doc,x-box.left,y-box.top)
            if(token){
                if((drag.anchor||drag.start)&&range.comparePoint(token.startContainer,token.startOffset)<0)
                    range.setStart(token.startContainer,token.startOffset)
                if((drag.anchor||!drag.start)&&range.comparePoint(token.endContainer,token.endOffset)>0)
                    range.setEnd(token.endContainer,token.endOffset)
            }else{
                const boundary=wordBoundary(node.data,offset,order)
                if(order<0)range.setStart(node,boundary)
                if(order>0)range.setEnd(node,boundary)
            }
        }else{
            const movingStart=drag.anchor?(order||side)<0:drag.start
            if(movingStart?order>0:order<0)return
            if(movingStart)range.setStart(node,offset)
            else range.setEnd(node,offset)
        }
        if(!range.collapsed)paint(range)
    }
    async function scrollAtEdge(time){
        const current=drag,selection=active
        if(!current||!selection)return
        current.tick=0
        const viewport=stage.getBoundingClientRect()
        const speed=selectionSpeed(current.clientY,viewport.top,viewport.bottom)
        if(!speed){current.edgeSince=0;return}
        if(!current.edgeSince)current.edgeSince=time
        if(time-current.edgeSince>=130){
            let canvas=selection.frame.closest('.scroll')
            if(!canvas){
                current.switching=true
                const mapped=await prepareFlow(current,selection.range,current.anchor)
                current.switching=false
                if(selection!==active)return
                if(!mapped){if(current.selection)dismiss();return}
                current.previous=null
                selection.doc=mapped.doc
                selection.frame=mapped.doc.defaultView.frameElement
                selection.range=mapped.range
                current.anchor=mapped.anchor
                positionControls()
                if(current!==drag)return
                canvas=selection.frame.closest('.scroll')
                if(!canvas)return
            }
            const frame=selection.frame.getBoundingClientRect()
            const available=speed>0?frame.bottom-viewport.bottom:viewport.top-frame.top
            const before=canvas.scrollTop
            if(available<1)return
            const distance=Math.min(available,Math.abs(speed)*Math.min(40,time-current.lastTime)/1000+current.remainder)
            const pixels=Math.floor(distance)
            current.remainder=distance-pixels
            if(pixels>0){
                canvas.scrollTop+=Math.sign(speed)*pixels
                if(canvas.scrollTop===before)return
                moveEndpoint()
            }
        }
        current.lastTime=time
        current.tick=requestAnimationFrame(scrollAtEdge)
    }
    function track(x,y){
        drag.clientX=x
        drag.clientY=y
        moveEndpoint()
        if(drag&&!drag.tick&&!drag.switching){
            drag.lastTime=performance.now()
            drag.remainder=0
            drag.tick=requestAnimationFrame(scrollAtEdge)
        }
    }
    function extend(anchor,x,y){
        if(!active)return
        if(!drag){
            drag={anchor,x:0,y:0}
            location.href='/reader-selection?drag=1&width='+innerWidth
        }
        track(x,y)
    }
    function startDrag(handle,event){
        if(!active||!event.isPrimary)return
        event.preventDefault()
        handle.setPointerCapture(event.pointerId)
        const point=handle.selectionPoint
        const start=handle.dataset.selectionEdge==='start'
        const previous=active.range.cloneRange()
        previous.collapse(start)
        drag={id:event.pointerId,start,previous,precise:active.adjusted===handle,x:event.clientX-point.x,y:event.clientY-point.y}
        location.href='/reader-selection?drag=1&width='+innerWidth+'&dx='+Math.round(drag.x)+'&dy='+Math.round(drag.y)
    }
    for(const handle of handles){
        handle.addEventListener('pointerdown',event=>startDrag(handle,event))
        handle.addEventListener('pointermove',event=>{
            if(!active||event.pointerId!==drag?.id)return
            active.adjusted=handle
            track(event.clientX,event.clientY)
        })
        handle.addEventListener('lostpointercapture',finishDrag)
    }
    // Keep the shield until the tap is complete. Removing it at pointerdown
    // lets WebView retarget its synthetic click to the page underneath.
    root.addEventListener('click',event=>{
        event.preventDefault()
        event.stopPropagation()
        if(event.target===root)dismiss()
    })
    globalThis.selectedPassage=()=>active&&plainText(active.range)
    globalThis.dismissPassage=dismiss
    globalThis.saveSelectedPassage=()=>!!active&&saveBookmark()&&dismiss()
    return {show,dismiss,extend,finishDrag,isActive:()=>!!active,enabled,rangeFor:doc=>active&&active.doc===doc?active.range:null}
}
