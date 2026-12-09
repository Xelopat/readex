export const oneHandTapScale={next:.75,previous:.5625}

export function tapPageDirection(x,scheme,rtl=false,leftWidth=.32,rightWidth=leftWidth){
    if(scheme==='left'||scheme==='right'){
        const edge=scheme==='left'?x:1-x
        const next=rightWidth*oneHandTapScale.next
        if(edge<next)return 1
        if(edge<next+leftWidth*oneHandTapScale.previous)return -1
        return 0
    }
    const direction=x<leftWidth?-1:x>1-rightWidth?1:0
    return rtl?-direction:direction
}

export function visibleLineAnchor(doc,top,bottom,direction){
    if(!doc?.body||typeof doc.caretRangeFromPoint!=='function')return null
    const width=doc.documentElement.clientWidth
    const xs=[.07,.18,.35,.5,.65,.82,.93].map(x=>x*width)
    const depth=Math.min(bottom-top,160)
    for(let step=1;step<depth;step+=3){
        const y=direction>0?bottom-step:top+step
        for(const x of xs){
            const caret=doc.caretRangeFromPoint(x,y),node=caret?.startContainer
            if(node?.nodeType!==3||!node.data.trim())continue
            const offset=Math.min(caret.startOffset,node.length-1)
            const letter=doc.createRange()
            letter.setStart(node,offset)
            letter.setEnd(node,offset+1)
            const rect=letter.getBoundingClientRect()
            // Font metrics can extend beyond the visible glyphs at the viewport edge.
            const tolerance=Math.max(.5,rect.height*.22)
            if(rect.width&&rect.top>=top-tolerance&&rect.bottom<=bottom+tolerance&&y>=rect.top&&y<rect.bottom){
                letter.collapse(true)
                return letter
            }
        }
    }
    return null
}

export function fastScrollReturn(surface,snapshot,remember,{threshold=()=>1.5,now=()=>performance.now()}={}){
    const motionGap=260,fastWindow=620,minimumScreensPerSecond=1.65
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
            const elapsed=time-origin.start
            const distance=Math.abs(surface.scrollTop-origin.top)/surface.clientHeight
            if(!origin.saved&&surface.clientHeight>0&&elapsed<=fastWindow&&distance>=threshold()&&
                distance>=minimumScreensPerSecond*elapsed/1000){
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
