// Keep the live reader in place. The preview has its own renderer and never
// reports a location, even when it must open another spine item.
export function adjacentPage(sections,index,local,count,direction,alignment=0){
    const page=local+direction
    if(page>=0&&page<count)return {index,offset:page/(count-1),alignment}
    for(let i=index+direction;i>=0&&i<sections.length;i+=direction){
        if(sections[i].linear!=='no')return {index:i,offset:direction>0?0:1,alignment:0}
    }
    return null
}

// One reusable sheet. Foliate ignores goTo calls during a pending load,
// so serialize loads and discard obsolete prefetches before they start.
export function previewQueue(load){
    let tail=Promise.resolve(),current
    return (key,target)=>{
        if(current?.key===key)return current.ready
        const job=current={key}
        job.ready=tail=tail.then(async()=>{
            if(current!==job)return false
            try{
                await load(target)
                return current===job
            }catch(error){
                if(current===job)current=null
                console.warn(error)
                return false
            }
        })
        return job.ready
    }
}

// A recognised swipe has a single owner. Until Android confirms the
// cover is in place the live text stays visible, even on a quick release.
export function coveredTurn({start,show,restore,commit,release,done,fallback}){
    let state='waiting',accepted,distance=0,other
    const timer=setTimeout(()=>cover(false),240)
    function close(){
        clearTimeout(timer)
        if(state==='closed')return
        const previous=state
        state='closed'
        if(other)other.close()
        else{
            if(previous==='covered')restore()
            done()
        }
    }
    function finish(){
        if(state!=='covered'||accepted==null)return
        if(accepted){
            state='committed'
            try{commit()}finally{restore();release(true)}
        }else release(false)
    }
    function cover(ok){
        if(state!=='waiting')return false
        clearTimeout(timer)
        if(!ok){
            state='fallback'
            other=fallback()
            other.move(distance)
            if(accepted!=null)other.release(accepted)
            return false
        }
        state='covered'
        show()
        finish()
        return true
    }
    start()
    return {cover,close,
        move(x){distance=x;other?.move(x)},
        release(ok){
            if(accepted!=null||state==='closed')return
            accepted=ok
            if(other)other.release(ok)
            else finish()
        }
    }
}

export function slidePage({leaf,sheet,shade},width,edge,ready,commit,done,quick=false){
    let distance=0,released=false,visible=false,closed=false,animation,light,timeout,expired=false
    const density=globalThis.devicePixelRatio||1
    const shift=x=>'translate3d('+(-edge*Math.round(x*density)/density)+'px,0,0)'
    const dim=x=>.30*(1-x/width)
    const paint=()=>{
        leaf.style.transform=shift(distance)
        shade.style.opacity=dim(distance)
    }
    const close=()=>{
        if(closed)return
        closed=true
        clearTimeout(timeout)
        animation?.cancel()
        light?.cancel()
        shade.style.opacity=''
        sheet.style.visibility='hidden'
        leaf.style.transform=''
        leaf.classList.remove('turning','from-left')
        done()
    }
    const show=ready.then(ok=>{
        if(!ok||closed||expired)return false
        visible=true
        leaf.classList.add('turning')
        if(edge<0)leaf.classList.add('from-left')
        paint()
        sheet.style.visibility='visible'
        return true
    })
    async function release(accepted){
        if(closed||released)return
        released=true
        if(!accepted&&!visible){close();return}
        try{
            // Slow chapters must not block navigation. Once the live reader
            // takes over, ignore the eventual completion of this preview.
            const loaded=visible||await Promise.race([show,new Promise(resolve=>{
                timeout=setTimeout(()=>{expired=true;resolve(false)},350)
            })])
            clearTimeout(timeout)
            if(closed)return
            if(loaded){
                const end=accepted?width:0
                if(distance!==end&&!matchMedia('(prefers-reduced-motion: reduce)').matches){
                    const remaining=Math.abs(end-distance)/width
                    const timing={duration:quick?45+85*remaining:Math.min(230,85+155*remaining),
                        easing:'cubic-bezier(.2,.65,.3,1)',fill:'forwards'}
                    animation=leaf.animate([{transform:shift(distance)},{transform:shift(end)}],timing)
                    light=shade.animate([{opacity:dim(distance)},{opacity:dim(end)}],timing)
                    await animation.finished
                }else{
                    distance=end
                    paint()
                }
            }
            if(accepted&&!closed){
                await commit(loaded)
                // Keep the live reader offscreen until its first paint.
                await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)))
            }
        }catch(error){
            if(!closed)console.warn(error)
        }finally{close()}
    }
    return {
        move(pixels){
            if(closed||released)return
            distance=Math.min(pixels,width)
            if(visible)paint()
        },
        release,close
    }
}
