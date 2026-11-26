export function tapPageDirection(x,scheme,rtl=false){
    if(scheme==='left'||scheme==='right'){
        const edge=scheme==='left'?x:1-x
        if(edge<.24)return 1
        if(edge<.42)return -1
        return 0
    }
    const direction=x<.32?-1:x>.68?1:0
    return rtl?-direction:direction
}

export function fastScrollReturn(surface,snapshot,remember,now=()=>performance.now()){
    const motionGap=280,fastWindow=1200,minimumScreens=2.5
    let origin
    return {
        input(){
            const time=now()
            if(!origin||time-origin.last>motionGap||!origin.saved&&time-origin.start>fastWindow){
                const place=snapshot()
                origin=place?{place,top:surface.scrollTop,start:time,last:time,saved:false}:null
            }
            if(origin)origin.last=time
        },
        move(){
            if(!origin)return
            const time=now()
            if(time-origin.last>motionGap){origin=null;return}
            origin.last=time
            if(!origin.saved&&time-origin.start<=fastWindow&&surface.clientHeight>0&&
                Math.abs(surface.scrollTop-origin.top)>=surface.clientHeight*minimumScreens){
                origin.saved=true
                remember(origin.place)
            }
        },
        reset(){origin=null},
    }
}

export async function collectChapterTargets(book){
    const targets=new Map(),seen=new Set()
    async function collect(items){
        for(const {href,subitems} of items){
            if(href&&!seen.has(href)){
                seen.add(href)
                try{
                    const {index,anchor}=await book.resolveHref(href)??{}
                    if(Number.isInteger(index)&&book.sections[index]){
                        if(!targets.has(index))targets.set(index,[])
                        targets.get(index).push(anchor)
                    }
                }catch{}
            }
            if(subitems?.length)await collect(subitems)
        }
    }
    await collect(book.toc??[])
    return targets
}

export function chapterMarkRatios(numbers,chapterPages){
    const total=numbers?.total
    if(!(total>1))return []
    const pages=new Set()
    for(const [index,locations] of chapterPages){
        for(const local of locations){
            const page=numbers.number(index,local)
            if(page>1&&page<=total)pages.add(page)
        }
    }
    const marks=[]
    for(const page of [...pages].sort((a,b)=>a-b)){
        const ratio=(page-1)/(total-1)
        if(!marks.length||ratio-marks.at(-1)>=.012)marks.push(ratio)
    }
    return marks
}
