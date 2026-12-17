// All listeners must choose an axis on the same event, including when
// the scroll guard is installed before the swipe handler in an iframe.
export function swipeAxis(dx,dy){
    if(Math.max(Math.abs(dx),Math.abs(dy))<8)return null
    return Math.abs(dx)>=Math.abs(dy)*1.25?'horizontal':'vertical'
}

// screenX stays fixed relative to the glass while the book iframe moves.
export function bindPageSwipe(target,{enabled,begin,width}){
    let press,drag,last=-Infinity
    const reset=()=>{
        press=null
        if(!drag)return
        const current=drag
        drag=null
        last=performance.now()
        current.release(false)
    }
    const consume=event=>{
        if(event.cancelable)event.preventDefault()
        event.stopImmediatePropagation()
    }
    target.addEventListener('touchstart',event=>{
        reset()
        if(event.touches.length!==1||!enabled(event))return
        const {identifier,screenX,screenY}=event.touches[0]
        press={identifier,screenX,screenY}
    },{capture:true,passive:true})
    function update(event,touch){
        if(!press||!touch||touch.identifier!==press.identifier)return
        const dx=press.screenX-touch.screenX,dy=press.screenY-touch.screenY
        if(!drag){
            const axis=swipeAxis(dx,dy)
            if(!axis)return
            if(axis!=='horizontal'||!enabled(event)||event.defaultPrevented||
                (event.type==='touchmove'&&!event.cancelable)){
                press=null
                return
            }
            press.edge=Math.sign(dx)
            press.width=width()
            // Android can deliver the first useful displacement only on UP.
            // A short, already finished swipe needs neither a preview nor a tap.
            if(event.type==='touchend'&&Math.abs(dx)<press.width*.25){
                consume(event)
                last=performance.now()
                press=null
                return
            }
            press.extreme=0
            press.reversing=false
            drag=begin(press.edge,press.width)
            if(!drag){press=null;return}
        }
        consume(event)
        const distance=Math.max(0,press.edge*dx)
        // Ignore small finger jitter. A deliberate reversal cancels even a long
        // swipe, unless the reader deliberately pulls forward again.
        const tolerance=Math.max(10,Math.min(18,press.width*.03))
        const delta=(distance-press.extreme)*(press.reversing?-1:1)
        if(delta>=0)press.extreme=distance
        else if(delta<=-tolerance){
            press.reversing=!press.reversing
            press.extreme=distance
        }
        drag.move(distance)
        return distance
    }
    target.addEventListener('touchmove',event=>{
        if(event.touches.length!==1){reset();return}
        update(event,event.touches[0])
    },{capture:true,passive:false})
    target.addEventListener('touchend',event=>{
        const distance=update(event,event.changedTouches[0])
        if(distance==null){reset();return}
        const commit=!press.reversing&&distance>=press.width*.25
        const current=drag
        press=drag=null
        last=performance.now()
        current.release(commit)
    },{capture:true,passive:false})
    target.addEventListener('touchcancel',reset,{capture:true})
    return ()=>performance.now()-last<350
}
