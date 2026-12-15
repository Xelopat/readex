const fineStep=10,holdDelay=450

// The native range jumps on pointerdown, before Android decides whether
// a swipe belongs to Home. Its wrapper handles pointers, while the range
// itself keeps keyboard and accessibility actions.
export function bindPageSlider(slider,preview,finish,cancel,showFine=()=>{}){
    const track=slider.parentElement
    let drag=null
    function clear(){
        clearTimeout(drag.timer)
        if(drag.fine)showFine(null)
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
        if(drag.fine)showFine(page,drag.total)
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
        },holdDelay)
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
        if(drag.fine){
            const {page,x}=drag.fine
            const target=Math.max(1,Math.min(drag.total,page+Math.round((event.clientX-x)/fineStep)))
            if(target!==Number(slider.value))select(target)
        }else select(pageAt(event.clientX))
        if(released){
            clear()
            finish()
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
    return abort
}
