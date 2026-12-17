const fineStep=10,holdDelay=450

// The native range jumps on pointerdown, before Android decides whether
// a swipe belongs to Home. Its wrapper handles pointers, while the range
// itself keeps keyboard and accessibility actions.
export function bindPageSlider(slider,preview,finish,cancel,showFine=()=>{},strip){
    let hideTimer
    const hide=()=>{
        clearTimeout(hideTimer)
        if(strip)showFine(null)
    }
    function linger(){
        if(!strip)return
        clearTimeout(hideTimer)
        showFine(Number(slider.value),Number(slider.max))
        hideTimer=setTimeout(hide,5000)
    }
    const track=slider.parentElement
    let drag=null
    function clear(){
        clearTimeout(drag.timer)
        if(drag.fine||drag.strip)showFine(null)
        drag=null
    }
    function abort(){
        if(!drag)return
        clear()
        cancel()
    }
    function pageAt(x){
        const fraction=Math.max(0,Math.min(1,(x-drag.left)/drag.width))
        return 1+Math.round(fraction*(drag.total-1))
    }
    function select(page){
        slider.value=page
        preview(page)
        if(drag.fine||drag.strip)showFine(page,drag.total)
    }
    function waitForPause(x,y){
        if(drag.width>=(drag.total-1)*fineStep)return
        drag.lastX=x
        if(Math.hypot(x-drag.pauseX,y-drag.pauseY)<4)return
        drag.pauseX=x
        drag.pauseY=y
        clearTimeout(drag.timer)
        drag.timer=setTimeout(()=>{
            // Holding the thumb should keep the current page even if the
            // finger landed slightly off centre in a very long book.
            const current=Number(slider.value)
            const thumb=drag.left+drag.width*(current-1)/(drag.total-1)
            const page=drag.moving||Math.abs(drag.x-thumb)<=10?current:pageAt(drag.lastX)
            drag.fine={x:drag.lastX,page}
            select(page)
        },drag.dense?320:holdDelay)
    }
    function move(event,released){
        if(!drag||event.pointerId!==drag.id)return
        if(!released&&!drag.fine)waitForPause(event.clientX,event.clientY)
        const dx=Math.abs(event.clientX-drag.x),dy=Math.abs(event.clientY-drag.y)
        // Lock to the horizontal axis once scrolling starts. Crossing the
        // starting X again must not turn a small vertical drift into Home.
        if(!drag.moving){
            if(dy>=10&&dy>dx*1.25){abort();return}
            if(!released&&dx<8&&!drag.fine)return
            drag.moving=true
        }
        drag.reach=Math.max(drag.reach,dx)
        // Allow a short initial wobble on a genuine upward swipe.
        if(drag.reach<24&&drag.y-event.clientY>48){abort();return}
        // The finger rolls slightly on lift. On a 5,000 page volume even
        // two CSS pixels can otherwise displace the last preview by 50 pages.
        const stable=drag.dense&&released&&Math.abs(event.clientX-drag.sampleX)<3
        drag.sampleX=event.clientX
        if(!stable){
            if(drag.fine){
                const {page,x}=drag.fine
                const target=Math.max(1,Math.min(drag.total,page+Math.round((event.clientX-x)/fineStep)))
                if(target!==Number(slider.value))select(target)
            }else if(!drag.dense||!released||dx>=8||!drag.onThumb)select(pageAt(event.clientX))
        }
        if(released){
            const dense=drag.dense
            clear()
            finish()
            if(dense)linger()
        }
    }
    track.addEventListener('contextmenu',event=>event.preventDefault())
    track.addEventListener('pointerdown',event=>{
        if(slider.disabled||!event.isPrimary||event.button!==0)return
        event.preventDefault()
        if(drag)abort()
        const {left,width}=slider.getBoundingClientRect()
        // Account for the 12px thumb and the matching chapter track insets.
        drag={id:event.pointerId,x:event.clientX,y:event.clientY,moving:false,reach:0,
            left:left+6,width:Math.max(1,width-12),total:Number(slider.max)}
        hide()
        drag.dense=drag.total-1>=drag.width*2
        drag.onThumb=Math.abs(drag.x-drag.left-drag.width*(Number(slider.value)-1)/Math.max(1,drag.total-1))<=10
        track.setPointerCapture(event.pointerId)
        waitForPause(drag.x,drag.y)
    })
    track.addEventListener('pointermove',event=>move(event,false))
    track.addEventListener('pointerup',event=>move(event,true))
    for(const type of ['pointercancel','lostpointercapture'])track.addEventListener(type,event=>{
        if(event.pointerId===drag?.id)abort()
    })
    slider.addEventListener('input',()=>preview(Number(slider.value)))
    slider.addEventListener('change',()=>{preview(Number(slider.value));finish()})
    if(strip){
        // A separate local scale leaves the main track available for long
        // jumps. Start anywhere on the strip to get room near either edge.
        strip.addEventListener('pointerdown',event=>{
            if(slider.disabled||!event.isPrimary||event.button!==0||drag)return
            event.preventDefault()
            clearTimeout(hideTimer)
            drag={id:event.pointerId,x:event.clientX,y:event.clientY,strip:true,
                page:Number(slider.value),total:Number(slider.max),tap:Number(event.target.textContent)}
            strip.setPointerCapture(event.pointerId)
        })
        function adjust(event,released){
            if(!drag?.strip||event.pointerId!==drag.id)return
            const dx=event.clientX-drag.x,dy=event.clientY-drag.y
            if(!drag.moving&&Math.abs(dy)>10&&Math.abs(dy)>Math.abs(dx)){abort();return}
            if(Math.abs(dx)>=6)drag.moving=true
            if(drag.moving){
                // Initially one page per 8 px. Longer drags can cover the
                // distance between two adjacent coarse positions.
                const delta=Math.abs(dx)
                const steps=Math.round(delta/8+Math.max(0,delta-32)**2/240)
                const page=Math.max(1,Math.min(drag.total,drag.page+Math.sign(dx)*steps))
                const stable=released&&Math.abs(dx-drag.lastDx)<3
                if(!stable&&page!==Number(slider.value))select(page)
                drag.lastDx=dx
                clearTimeout(drag.timer)
                if(delta>32&&!released)drag.timer=setTimeout(()=>{
                    drag.x=event.clientX
                    drag.lastDx=0
                    drag.page=Number(slider.value)
                },220)
            }else if(released&&drag.tap>=1&&drag.tap<=drag.total)select(drag.tap)
            if(released){
                clearTimeout(drag.timer)
                drag=null
                finish()
                linger()
            }
        }
        strip.addEventListener('pointermove',event=>adjust(event,false))
        strip.addEventListener('pointerup',event=>adjust(event,true))
        for(const type of ['pointercancel','lostpointercapture'])strip.addEventListener(type,event=>{
            if(drag?.strip&&event.pointerId===drag.id)abort()
        })
        strip.addEventListener('click',event=>{
            const page=Number(event.target.textContent)
            if(event.detail||drag||!(page>=1&&page<=Number(slider.max)))return
            slider.value=page
            preview(page)
            finish()
            linger()
        })
    }
    return ()=>{abort();hide()}
}
