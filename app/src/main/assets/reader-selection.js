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

export function keepFirstWordSelection(surface,fallback,delay,pageDocument){
    let press,timer
    function cancel(){
        clearTimeout(timer)
        press=null
    }
    function apply(expired){
        if(!press)return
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
        const range=openingTarget(doc,x-(frame?.left??0),y-(frame?.top??0))
        if(!range)return
        press={doc,range,x,y,time:performance.now()}
        // Do not create a scripted range while the finger is down. Samsung
        // treats it as draggable text and suppresses the native handles.
    },{capture:true,passive:true})
    surface.addEventListener('touchmove',event=>{
        if(!press)return
        const point=event.touches[0]
        if(event.touches.length!==1||Math.hypot(point.clientX-press.x,point.clientY-press.y)>8)cancel()
    },{capture:true,passive:true})
    surface.addEventListener('touchcancel',()=>{
        // Chromium takes over a long press just before its selectionchange.
        clearTimeout(timer)
        if(press&&performance.now()-press.time>=delay-40)timer=setTimeout(cancel,240)
        else cancel()
    },{capture:true,passive:true})
    surface.addEventListener('touchend',()=>{
        if(!press||performance.now()-press.time<delay){cancel();return}
        // Wait for WebView to finish its long press before handling a miss.
        timer=setTimeout(()=>apply(true),48)
    },{capture:true,passive:true})
    if(!pageDocument)surface.addEventListener('selectionchange',()=>apply(false))
}

// Chromium can paint a scripted selection starting at punctuation without showing touch handles.
export function createPunctuationSelection(root,stage,saveBookmark,visibilityChanged){
    const handles=[...root.querySelectorAll('[data-selection-edge]')]
    const save=root.querySelector('[data-save-selection]')
    const copy=root.querySelector('[data-copy-selection]')
    const actions=root.querySelector('.selection-actions')
    let active

    function dismiss(){
        if(!active)return false
        const {doc,events}=active
        active=null
        events.abort()
        root.hidden=true
        doc.getSelection()?.removeAllRanges()
        visibilityChanged()
        return true
    }

    function positionControls(){
        if(!active)return
        const {doc,frame}=active,selection=doc.getSelection()
        if(!frame.isConnected||!selection?.rangeCount||selection.isCollapsed){dismiss();return}
        const range=selection.getRangeAt(0)
        const frameRect=frame.getBoundingClientRect(), viewport=stage.getBoundingClientRect()
        let lowest=viewport.top
        for(const handle of handles){
            const start=handle.dataset.selectionEdge==='start'
            const boundary=range.cloneRange()
            boundary.collapse(start)
            const caret=boundary.getBoundingClientRect()
            const rect=caret.height?caret:Array.from(range.getClientRects()).at(start?0:-1)
            if(!rect){handle.hidden=true;continue}
            const x=frameRect.left+(caret.height||start?rect.left:rect.right)
            const y=frameRect.top+rect.bottom
            handle.hidden=y<viewport.top||y>viewport.bottom
            handle.style.left=x+'px'
            handle.style.top=y+'px'
            handle.selectionPoint={x,y:y-rect.height/2}
            if(!handle.hidden)lowest=Math.max(lowest,y)
        }
        const top=frameRect.top+range.getBoundingClientRect().top
        actions.style.top=Math.max(viewport.top+4,Math.min(top-54>=viewport.top?top-54:lowest+34,viewport.bottom-48))+'px'
    }

    function show(doc,range){
        const frame=doc.defaultView?.frameElement
        const selection=doc.getSelection()
        if(!frame||!selection)return
        dismiss()
        const events=new AbortController()
        active={doc,frame,events}
        root.dataset.direction=doc.defaultView.getComputedStyle(range.startContainer.parentElement).direction
        selection.setBaseAndExtent(range.startContainer,range.startOffset,range.endContainer,range.endOffset)
        root.hidden=false
        const tracked={capture:true,passive:true,signal:events.signal}
        doc.addEventListener('selectionchange',positionControls,{signal:events.signal})
        doc.addEventListener('scroll',positionControls,tracked)
        root.ownerDocument.addEventListener('scroll',positionControls,tracked)
        root.ownerDocument.defaultView.addEventListener('resize',positionControls,tracked)
        root.ownerDocument.addEventListener('pointerdown',event=>{
            if(!root.contains(event.target))dismiss()
        },tracked)
        positionControls()
        visibilityChanged()
    }

    for(const handle of handles){
        const start=handle.dataset.selectionEdge==='start'
        let drag
        handle.addEventListener('pointerdown',event=>{
            if(!active||!event.isPrimary)return
            event.preventDefault()
            handle.setPointerCapture(event.pointerId)
            const point=handle.selectionPoint
            drag={id:event.pointerId,x:event.clientX-point.x,y:event.clientY-point.y}
        })
        handle.addEventListener('pointermove',event=>{
            if(!active||event.pointerId!==drag?.id)return
            const {doc,frame}=active, rect=frame.getBoundingClientRect()
            const caret=doc.caretRangeFromPoint?.(event.clientX-drag.x-rect.left,event.clientY-drag.y-rect.top)
            const selection=doc.getSelection()
            if(!caret||!selection?.rangeCount)return
            const range=selection.getRangeAt(0).cloneRange(), node=caret.startContainer, offset=caret.startOffset
            const order=range.comparePoint(node,offset)
            if(start?order>0:order<0)return
            if(start)range.setStart(node,offset)
            else range.setEnd(node,offset)
            if(range.collapsed)return
            selection.setBaseAndExtent(range.startContainer,range.startOffset,range.endContainer,range.endOffset)
            positionControls()
        })
        handle.addEventListener('lostpointercapture',()=>{drag=null})
    }
    actions.addEventListener('pointerdown',event=>event.preventDefault())
    copy.addEventListener('click',async()=>{
        const current=active, text=current?.doc.getSelection()?.toString()
        if(!text)return
        try{
            await navigator.clipboard.writeText(text)
        }catch{
            if(!current.doc.execCommand('copy'))return
        }
        if(active===current)dismiss()
    })
    save.addEventListener('click',()=>{if(saveBookmark())dismiss()})
    return {show,dismiss,isActive:()=>!!active}
}
