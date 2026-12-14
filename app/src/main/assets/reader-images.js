import {t} from './i18n.js'

const wrappers='a,p,picture,figure,div,center,section,span'

function containsOnlyIllustration(parent,child){
    return [...parent.childNodes].every(node=>node===child||node.nodeName.toLowerCase()==='source'||
        node.nodeName.toLowerCase()==='figcaption'||node.nodeType===8||node.nodeType===3&&!node.textContent.trim())
}

export function prepareIllustrations(doc){
    for(const image of doc.body.querySelectorAll('img,svg')){
        let container=image
        const containers=[]
        while(container.parentElement?.matches(wrappers)&&containsOnlyIllustration(container.parentElement,container)){
            container=container.parentElement
            containers.push(container)
        }
        // Keep inline symbols and illustrations placed beside a passage in the text flow.
        if(container===image&&!image.parentElement?.matches('body,section,article,main'))continue
        if(container.matches('a,span')&&!container.parentElement?.matches('body,section,article,main'))continue
        image.classList.add('readex-illustration')
        for(const wrapper of containers)wrapper.classList.add('readex-illustration-line')
        if(!image.closest('a[href]')&&(image.localName==='img'||image.querySelector('image'))){
            image.setAttribute('tabindex','0')
            image.setAttribute('role','button')
            image.setAttribute('aria-label',image.alt?t('open_illustration_named',image.alt):t('open_illustration'))
        }
    }
}

export async function settleVisibleIllustrations(viewport,documents){
    const screen=viewport.getBoundingClientRect()
    const decodes=[]
    for(const doc of documents){
        const frame=doc?.defaultView?.frameElement
        if(!frame?.clientWidth||!frame.clientHeight)continue
        const bounds=frame.getBoundingClientRect()
        if(bounds.right<=screen.left||bounds.left>=screen.right||
            bounds.bottom<=screen.top||bounds.top>=screen.bottom)continue
        const scaleX=bounds.width/frame.clientWidth,scaleY=bounds.height/frame.clientHeight
        const left=Math.max(0,(screen.left-bounds.left)/scaleX)
        const top=Math.max(0,(screen.top-bounds.top)/scaleY)
        const right=Math.min(frame.clientWidth,(screen.right-bounds.left)/scaleX)
        const bottom=Math.min(frame.clientHeight,(screen.bottom-bounds.top)/scaleY)
        for(const img of doc.images){
            const rect=img.getBoundingClientRect()
            if(rect.right<left||rect.left>=right||rect.bottom<top||rect.top>=bottom||
                (!rect.width&&!rect.height&&!img.getClientRects().length))continue
            if(img.loading==='lazy')img.loading='eager'
            decodes.push(img.decode())
        }
    }
    if(!decodes.length)return false
    let timer
    try{
        // A missing or unusually slow image must not hold the opening screen indefinitely.
        await Promise.race([Promise.allSettled(decodes),new Promise(resolve=>{timer=setTimeout(resolve,500)})])
    }finally{clearTimeout(timer)}
    return true
}

export function connectImageViewer(dialog,showDialog){
    const viewport=dialog.querySelector('.image-viewport')
    const image=viewport.querySelector('img')
    const zoomButton=dialog.querySelector('[data-image-zoom]')
    const status=dialog.querySelector('[role="status"]')
    const pointers=new Map()
    const minScale=.5,maxScale=6,tapSlop=10
    let scale=1,x=0,y=0,width=0,height=0,lastTap=null,tappedOutside=false

    function atFit(){return scale===1&&x===0&&y===0}
    function panLimit(viewSize,imageSize){
        // Keep enough of the illustration on screen to pull it back after panning.
        return (viewSize+imageSize)/2-Math.min(48,viewSize/2,imageSize/2)
    }
    function paint(){
        const limitX=panLimit(viewport.clientWidth,width*scale)
        const limitY=panLimit(viewport.clientHeight,height*scale)
        x=Math.max(-limitX,Math.min(limitX,x))
        y=Math.max(-limitY,Math.min(limitY,y))
        image.style.transform=`translate(-50%, -50%) translate(${x}px, ${y}px) scale(${scale})`
        const canReset=!atFit()
        if(zoomButton.hasAttribute('data-can-reset')!==canReset){
            zoomButton.toggleAttribute('data-can-reset',canReset)
            zoomButton.setAttribute('aria-label',t(canReset?'fit_illustration':'zoom_in'))
        }
        zoomButton.disabled=!width
    }
    function fit(){
        if(!dialog.open||!image.naturalWidth||!viewport.clientWidth||!viewport.clientHeight)return
        const ratio=Math.min(viewport.clientWidth/image.naturalWidth,viewport.clientHeight/image.naturalHeight)
        width=image.naturalWidth*ratio
        height=image.naturalHeight*ratio
        image.style.width=width+'px'
        image.style.height=height+'px'
        paint()
    }
    function zoom(next,from={x:0,y:0},to=from){
        if(!width)return
        next=Math.max(minScale,Math.min(maxScale,next))
        const ratio=next/scale
        x=to.x-(from.x-x)*ratio
        y=to.y-(from.y-y)*ratio
        scale=next
        paint()
    }
    function toggleZoom(point){
        if(atFit())zoom(2.5,point)
        else{
            scale=1;x=0;y=0
            paint()
        }
    }
    function containsPoint(rect,x,y){
        return x>=rect.left&&x<rect.right&&y>=rect.top&&y<rect.bottom
    }
    function onImage(x,y){
        return !image.hidden&&containsPoint(viewport.getBoundingClientRect(),x,y)&&
            containsPoint(image.getBoundingClientRect(),x,y)
    }
    function geometry(){
        const [a,b]=pointers.values()
        const rect=viewport.getBoundingClientRect()
        return {x:(a.x+b.x)/2-rect.left-rect.width/2,y:(a.y+b.y)/2-rect.top-rect.height/2,
            distance:Math.hypot(a.x-b.x,a.y-b.y)}
    }
    dialog.addEventListener('pointerdown',event=>{
        tappedOutside=false
        if(event.button!==0||event.target.closest('button')||pointers.size>=2)return
        const first=!pointers.size
        const inside=onImage(event.clientX,event.clientY)
        if(!first){
            for(const pointer of pointers.values()){
                pointer.tap=false
                pointer.pan=true
            }
            lastTap=null
        }
        pointers.set(event.pointerId,{x:event.clientX,y:event.clientY,
            startX:event.clientX,startY:event.clientY,time:event.timeStamp,tap:first,inside,pan:inside||!first})
        event.target.setPointerCapture(event.pointerId)
    })
    dialog.addEventListener('pointermove',event=>{
        const previous=pointers.get(event.pointerId)
        if(!previous)return
        const before=pointers.size===2?geometry():null
        const wasTap=previous.tap
        const dx=event.clientX-(wasTap?previous.startX:previous.x)
        const dy=event.clientY-(wasTap?previous.startY:previous.y)
        previous.x=event.clientX
        previous.y=event.clientY
        if(wasTap&&Math.hypot(dx,dy)>tapSlop)previous.tap=false
        if(before){
            const after=geometry()
            if(before.distance>0)zoom(scale*after.distance/before.distance,before,after)
        }else if(width&&previous.pan&&!previous.tap){
            x+=dx
            y+=dy
            paint()
        }
    })
    dialog.addEventListener('pointerup',event=>{
        const pointer=pointers.get(event.pointerId)
        pointers.delete(event.pointerId)
        if(!pointer?.tap||event.timeStamp-pointer.time>275||
            Math.hypot(event.clientX-pointer.startX,event.clientY-pointer.startY)>tapSlop){lastTap=null;return}
        const tap={x:event.clientX,y:event.clientY,time:event.timeStamp}
        const inside=onImage(tap.x,tap.y)
        if(!pointer.inside||!inside){
            lastTap=null
            tappedOutside=!pointer.inside&&!inside
            return
        }
        if(lastTap&&tap.time-lastTap.time<=325&&Math.hypot(tap.x-lastTap.x,tap.y-lastTap.y)<=32){
            const rect=viewport.getBoundingClientRect()
            toggleZoom({x:tap.x-rect.left-rect.width/2,y:tap.y-rect.top-rect.height/2})
            lastTap=null
        }else lastTap=tap
    })
    function dismiss(event){
        if(!tappedOutside||event.target.closest('button'))return
        // Consume the tap before revealing the reading page underneath it.
        tappedOutside=false
        event.preventDefault()
        event.stopPropagation()
        dialog.close()
    }
    dialog.addEventListener('touchend',dismiss,{passive:false})
    dialog.addEventListener('click',dismiss)
    for(const event of ['pointercancel','lostpointercapture']){
        dialog.addEventListener(event,e=>{if(pointers.delete(e.pointerId))lastTap=null})
    }
    zoomButton.onclick=()=>{lastTap=null;toggleZoom()}
    image.onload=()=>{status.hidden=true;image.hidden=false;fit()}
    image.onerror=()=>{if(dialog.open){status.textContent=t('illustration_unavailable');status.hidden=false}}
    new ResizeObserver(fit).observe(viewport)
    dialog.addEventListener('close',()=>{
        if(dialog.open)return
        pointers.clear()
        image.removeAttribute('src')
    })

    return (source,initialScale=1)=>{
        const embedded=source.localName==='svg'?source.querySelector('image'):null
        const src=source.currentSrc||source.src||embedded?.href?.baseVal
        if(dialog.open||!src)return false
        let url
        try{url=new URL(src,source.baseURI)}catch{return false}
        if(url.origin!==location.origin&&!['blob:','data:'].includes(url.protocol))return false
        scale=initialScale;x=0;y=0;width=0;height=0
        pointers.clear()
        lastTap=null
        tappedOutside=false
        image.hidden=true
        image.alt=source.alt||''
        status.textContent=t('opening_illustration')
        status.hidden=false
        paint()
        showDialog(dialog)
        image.src=url.href
        return true
    }
}
