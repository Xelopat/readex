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

export function slidePage({leaf,sheet,shade},width,edge,ready,commit,done){
    let distance=0,released=false,visible=false,closed=false,animation,light,timeout,expired=false
    const shift=x=>'translate3d('+(-edge*x)+'px,0,0)'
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
                    const timing={duration:Math.min(230,85+155*Math.abs(end-distance)/width),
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
