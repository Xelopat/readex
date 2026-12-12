// Chromium can paint a scripted selection starting at punctuation without showing touch handles.
export function createPunctuationSelection(root,stage,saveBookmark,visibilityChanged){
    const handles=[...root.querySelectorAll('[data-selection-edge]')]
    const save=root.querySelector('[data-save-selection]')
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
        save.style.top=Math.max(viewport.top+4,Math.min(lowest+34,viewport.bottom-48))+'px'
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
    save.addEventListener('pointerdown',event=>event.preventDefault())
    save.addEventListener('click',()=>{if(saveBookmark())dismiss()})
    return {show,dismiss,isActive:()=>!!active}
}
