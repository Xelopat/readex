import {makeBook} from './vendor/fol/view.js'
import {makeDocument} from './documents.js'
import {sectionDocument} from './reader-search.js'

async function open(index,type){
    const response=await fetch('/edition/'+index)
    if(!response.ok)throw Error('Missing book')
    const file=new File([await response.blob()],'book.'+type)
    const nav=document.createElement('foliate-view')
    nav.book=await ('txt md html htm xhtml rtf doc docx odt'.split(' ').includes(type)
        ?makeDocument(file,type):makeBook(file))
    if(!nav.book.sections.length)throw Error('Missing sections')
    return nav
}

// Preserve UTF-16 offsets while ignoring line wraps, discretionary hyphens and spacing.
const compact=s=>s.replace(/[\s\u00ad\u200b]+/gu,'')
function textIndex(doc){
    const walker=doc.createTreeWalker(doc.body,NodeFilter.SHOW_TEXT)
    const rows=[]
    let text=''
    for(let node;node=walker.nextNode();){
        const part=compact(node.data)
        if(!part)continue
        rows.push({node,start:text.length,end:text.length+part.length})
        text+=part
    }
    function boundary(n,after=false){
        let lo=0,hi=rows.length
        while(lo<hi){
            const mid=(lo+hi)>>1
            if(rows[mid].end<=n)lo=mid+1
            else hi=mid
        }
        const {node,start}=rows[lo]
        let offset=n-start
        for(let i=0;i<node.length;i++){
            if(!compact(node.data[i]))continue
            if(!offset--)return [node,i+(after?1:0)]
        }
        throw Error('Bad text index')
    }
    return {text,range(start,length){
        const range=doc.createRange()
        range.setStart(...boundary(start))
        range.setEnd(...boundary(start+length-1,true))
        return range
    }}
}

async function sourceContext(nav,items){
    const groups=new Map()
    for(const item of items){
        if(!item.at?.cfi)continue
        try{
            const {index,anchor}=nav.resolveCFI(item.at.cfi)
            if(!groups.has(index))groups.set(index,[])
            groups.get(index).push({item,anchor})
        }catch{}
    }
    for(const [index,list] of groups){
        const doc=await sectionDocument(nav.book.sections[index])
        const {text}=textIndex(doc)
        for(const {item,anchor} of list){
            try{
                const point=anchor(doc)
                const prefix=doc.createRange()
                prefix.selectNodeContents(doc.body)
                prefix.setEnd(point.startContainer,point.startOffset)
                const start=compact(prefix.toString()).length
                if(!item.query){
                    const left=Math.max(0,start-42)
                    item.query=text.slice(left,start+72)
                    item.inset=start-left
                    if(item.query.length<20||start===text.length)item.query=''
                }
                if(item.query&&text.startsWith(item.query,start)){
                    item.before=text.slice(Math.max(0,start-36),start)
                    item.after=text.slice(start+item.query.length,start+item.query.length+36)
                }
            }catch{}
        }
    }
}

export async function locateEdition(files,position,notes){
    const items=[{at:position,query:''},...notes.map(n=>({
        at:n.unlocated?null:n.highlightCfi?{cfi:n.highlightCfi}:n.position,query:compact(n.quote??'')
    }))]
    if(items.some(item=>item.at?.cfi)){
        const old=await open(1,files[1].type)
        try{await sourceContext(old,items)}finally{old.book.destroy?.()}
    }
    const nav=await open(0,files[0].type)
    try{
        const needles=items.filter(item=>item.query)
        for(const [index,section] of nav.book.sections.entries()){
            if(!needles.length)break
            const doc=await sectionDocument(section)
            if(!doc?.body)throw Error('Cannot inspect section')
            const {text,range}=textIndex(doc)
            for(const item of needles){
                const {query,before,after,inset}=item
                if(item.ambiguous&&!before&&!after)continue
                for(let start=text.indexOf(query);start>=0;start=text.indexOf(query,start+1)){
                    const end=start+query.length
                    const context=(before?.length>=16&&text.slice(start-before.length,start)===before)||
                        (after?.length>=16&&text.slice(end,end+after.length)===after)
                    if(item.hit)item.ambiguous=true
                    if(!item.hit||context&&!item.best){
                        const selection=inset==null?range(start,query.length):range(start+inset,1)
                        if(inset!=null)selection.collapse(true)
                        const hit={index,offset:0,cfi:nav.getCFI(index,selection)}
                        if(context)item.best=hit
                        item.hit=hit
                    }else if(context)item.tied=true
                    if(item.tied||item.ambiguous&&!before&&!after)break
                }
            }
        }
        const [resume,...mapped]=items.map(item=>item.tied?null:item.best??(item.ambiguous?null:item.hit??null))
        return {position:resume,notes:mapped}
    }finally{nav.book.destroy?.()}
}
