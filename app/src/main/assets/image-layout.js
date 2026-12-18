// Image pages keep their physical page numbers even when one scan spans two screens.
export function detectMode(manga,ratios){
    if(ratios.filter(r=>r>=2.6).length>ratios.length/2)return 'strip'
    return ['yesandrighttoleft','yes'].includes(manga)?'manga':'comic'
}

export function pagePart(rect,split,rtl,part){
    const halves=!!split&&rect.w>rect.h*1.14
    const second=halves&&(part===1||part===-1)
    const w=halves?rect.w/2:rect.w
    return {...rect,x:rect.x+(halves&&rtl!==second?w:0),w,halves,part:second?1:0}
}

export function pageStep(index,count,part,halves,step){
    if(halves&&(step>0?part===0:part===1))return {image:index,part:1-part}
    const image=index+step
    return image<0||image>=count?null:{image,part:step>0?0:-1}
}

// Ignore isolated dust, retain a small safety margin and never cut deep into a page.
export function contentBounds(data,w,h){
    const rows=new Uint16Array(h),cols=new Uint16Array(w)
    for(let i=0;i<w*h;i++){
        const j=i*4
        if(data[j+3]>100&&Math.min(data[j],data[j+1],data[j+2])<228){
            rows[Math.floor(i/w)]++
            cols[i%w]++
        }
    }
    const edge=(line,size,reverse)=>{
        let i=0
        while(i<line.length*.16&&line[reverse?line.length-1-i:i]<Math.max(2,size*.012))i++
        return i>=line.length*.16?0:Math.max(0,i-2)
    }
    const x=edge(cols,h,false),y=edge(rows,w,false)
    return {x,y,w:w-x-edge(cols,h,true),h:h-y-edge(rows,w,true)}
}

function bounds(img){
    const w=img.naturalWidth,h=img.naturalHeight
    const canvas=document.createElement('canvas'),s=Math.min(1,420/Math.max(w,h))
    const width=canvas.width=Math.max(1,Math.round(w*s)),height=canvas.height=Math.max(1,Math.round(h*s))
    const ctx=canvas.getContext('2d',{willReadFrequently:true})
    ctx.drawImage(img,0,0,width,height)
    const box=contentBounds(ctx.getImageData(0,0,width,height).data,width,height)
    return {x:box.x*w/width,y:box.y*h/height,w:box.w*w/width,h:box.h*h/height}
}

export function pageImages(source){
    const cache=new Map()
    const release=url=>{if(url?.startsWith('blob:'))URL.revokeObjectURL(url)}
    function get(index){
        if(cache.has(index))return cache.get(index).promise
        const entry={}
        cache.set(index,entry)
        entry.promise=(async()=>{
            const img=new Image()
            const url=entry.url=await source.load(index)
            if(cache.get(index)!==entry){release(url);return null}
            img.src=url
            await img.decode()
            if(cache.get(index)!==entry)return null
            const entire={x:0,y:0,w:img.naturalWidth,h:img.naturalHeight}
            let trimmed
            return {img,rect:trim=>trim?(trimmed??=bounds(img)):entire}
        })().catch(error=>{
            if(cache.get(index)===entry){cache.delete(index);release(entry.url)}
            console.warn(error)
            return null
        })
        return entry.promise
    }
    function retain(keep){
        for(const [index,entry] of cache)if(!keep(index)){
            cache.delete(index)
            release(entry.url)
        }
    }
    return {get,retain}
}

// Place a cropped region within a clipping box without duplicating decoded pixels.
export function drawRegion(el,img,box,source=img){
    img.style.cssText='position:absolute;max-width:none;left:'+(-100*box.x/box.w)+'%;top:'+(-100*box.y/box.h)+
        '%;width:'+(100*source.naturalWidth/box.w)+'%;height:'+(100*source.naturalHeight/box.h)+'%'
    el.style.overflow='hidden'
    el.replaceChildren(img)
}

export function pinch(target,begin){
    let active
    const point=touches=>{
        const [a,b]=touches
        return {x:(a.clientX+b.clientX)/2,y:(a.clientY+b.clientY)/2,d:Math.max(1,Math.hypot(a.clientX-b.clientX,a.clientY-b.clientY))}
    }
    const options={capture:true,passive:false}
    target.addEventListener('touchstart',event=>{
        if(event.touches.length!==2)return
        const start=point(event.touches)
        const gesture=begin(start)
        if(!gesture)return
        active={start,gesture}
        if(event.cancelable)event.preventDefault()
    },options)
    target.addEventListener('touchmove',event=>{
        if(!active)return
        if(event.cancelable)event.preventDefault()
        if(event.touches.length!==2)return
        const p=point(event.touches)
        active.gesture.move(p.d/active.start.d,p)
    },options)
    for(const name of ['touchend','touchcancel'])target.addEventListener(name,event=>{
        if(!active||event.touches.length>=2)return
        if(event.cancelable)event.preventDefault()
        active.gesture.end(name==='touchcancel')
        active=null
    },options)
}

// WebView locks native scrolling to the first axis. Keep native inertia at
// fit width, then move both axes ourselves for the duration of a zoom.
export function imageGestures(surface,{enabled,prepare,apply,tap,turnOnTap,vertical,swiped}){
    let scale=1,press,last,timer,ignore=0
    const zoom=value=>{
        scale=value
        surface.style.touchAction=scale>1?'none':''
    }
    const reset=()=>{
        clearTimeout(timer)
        last=press=null
        zoom(1)
        apply(1,0,0)
    }
    const startZoom=start=>{
        if(!enabled())return
        clearTimeout(timer)
        last=press=null
        const base=scale
        const change=prepare(start,base)
        return {
            move(ratio,p){
                zoom(Math.min(6,Math.max(1,base*ratio)))
                change(scale,p)
            },
            end(cancelled){
                ignore=performance.now()+360
                if(scale<1.04||cancelled)reset()
            }
        }
    }
    function toggle(p){
        if(scale>1){reset();return}
        const rect=surface.getBoundingClientRect()
        const point=p??{x:rect.left+rect.width/2,y:rect.top+rect.height/2}
        const change=prepare(point,1)
        zoom(2.5)
        change(scale,point)
    }
    pinch(surface,startZoom)
    const startPress=({clientX:x,clientY:y})=>{
        press={x,y,pan:scale>1?prepare({x,y},scale):null}
    }
    surface.addEventListener('touchstart',e=>{
        clearTimeout(timer)
        if(e.touches.length!==1||!enabled()||e.target.closest('button')){press=null;return}
        startPress(e.touches[0])
    },{passive:true})
    surface.addEventListener('touchmove',e=>{
        if(!press||e.touches.length!==1)return
        const {clientX:x,clientY:y}=e.touches[0]
        if(Math.hypot(x-press.x,y-press.y)>8){press.drag=true;last=null}
        if(press.pan){
            if(e.cancelable)e.preventDefault()
            press.pan(scale,{x,y})
        }
    },{passive:false})
    surface.addEventListener('touchcancel',()=>{press=last=null})
    surface.addEventListener('touchend',e=>{
        const start=press
        press=null
        // Continue panning with the finger left on the glass after a pinch.
        if(e.touches.length===1&&scale>1&&enabled()){startPress(e.touches[0]);return}
        if(!start?.drag||e.touches.length||(!start.pan&&!vertical)||swiped())return
        ignore=performance.now()+300
        if(e.cancelable)e.preventDefault()
        const dx=start.x-e.changedTouches[0].clientX,dy=start.y-e.changedTouches[0].clientY
        if(scale===1&&Math.abs(dy)>Math.max(58,surface.clientHeight*.14,Math.abs(dx)*1.3))vertical?.(Math.sign(dy))
    },{passive:false})
    surface.addEventListener('click',e=>{
        if(e.target.closest('button')||!enabled()||swiped()||performance.now()<ignore)return
        const point={x:e.clientX,y:e.clientY},now=performance.now()
        clearTimeout(timer)
        if(last&&now-last.time<300&&Math.hypot(point.x-last.x,point.y-last.y)<36){
            last=null
            toggle(point)
            return
        }
        const x=scale>1 ? .5 : (point.x-surface.getBoundingClientRect().left)/surface.clientWidth
        if(scale===1&&turnOnTap?.(x)){last=null;return}
        last={...point,time:now}
        timer=setTimeout(()=>{
            last=null
            if(enabled()&&surface.isConnected)tap(x)
        },280)
    })
    return {toggle,reset,zoomed:()=>scale>1,close:()=>clearTimeout(timer)}
}
