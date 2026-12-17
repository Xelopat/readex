import {swipeAxis} from './page-swipe.js'

export function scrollGuard(surface,enabled,onInput,turning=()=>false){
    let gesture
    function connect(target){
        target.addEventListener('wheel',onInput,{passive:true})
        target.addEventListener('touchstart',event=>{
            if(event.touches.length!==1){gesture=null;return}
            const touch=event.touches[0]
            gesture={id:touch.identifier,x:touch.screenX,y:touch.screenY,last:touch.screenY,travel:0,dragging:false}
        },{capture:true,passive:true})
        target.addEventListener('touchmove',event=>{
            if(!gesture||event.touches.length!==1){gesture=null;return}
            const touch=event.touches[0]
            if(touch.identifier!==gesture.id)return
            const dx=touch.screenX-gesture.x,dy=touch.screenY-gesture.y
            if(!gesture.dragging){
                const axis=swipeAxis(dx,dy)
                if(!axis)return
                if(axis!=='vertical'||event.target.ownerDocument?.getSelection()?.toString()){
                    gesture=null;return
                }
                gesture.dragging=true
            }
            // A new vertical gesture may arrive during the release animation.
            // Resume from this finger position when the previous turn lands.
            if(turning()){
                if(event.cancelable)event.preventDefault()
                gesture.last=touch.screenY
                return
            }
            onInput()
            if(!enabled()||!event.cancelable)return
            event.preventDefault()
            const limit=surface.clientHeight*.95
            const travel=Math.max(-limit,Math.min(limit,gesture.travel+gesture.last-touch.screenY))
            surface.scrollTop+=travel-gesture.travel
            gesture.travel=travel
            gesture.last=touch.screenY
        },{capture:true,passive:false})
        for(const name of ['touchend','touchcancel'])
            target.addEventListener(name,()=>{gesture=null},{capture:true,passive:true})
    }
    connect(surface)
    return connect
}
