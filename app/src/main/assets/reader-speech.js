import {sectionDocument} from './reader-search.js'

const silent='script,style,template,noscript,rt,rp,[hidden],[aria-hidden="true"],[role="doc-noteref"]'
const blocks='p,div,h1,h2,h3,h4,h5,h6,li,blockquote,pre,td,th,figcaption,dd,dt,section,article'
const word=/[\p{L}\p{M}\p{N}]/u
const limit=500

function* textNodes(doc){
    const walker=doc.createTreeWalker(doc.body,NodeFilter.SHOW_ELEMENT|NodeFilter.SHOW_TEXT|NodeFilter.SHOW_CDATA_SECTION,{
        acceptNode(node){
            if(node.nodeType!==Node.ELEMENT_NODE)return NodeFilter.FILTER_ACCEPT
            return node.matches(silent)||node.getAttribute('epub:type')==='noteref'
                ?NodeFilter.FILTER_REJECT:NodeFilter.FILTER_SKIP
        },
    })
    for(let node; (node=walker.nextNode());)yield node
}

// Find the first readable line when the top of a scrolling viewport falls in a margin or image.
export function visibleSpeechStart(doc,top,bottom){
    if(!doc?.body)return null
    const range=doc.createRange()
    for(const node of textNodes(doc)){
        if(!node.data.trim())continue
        range.selectNodeContents(node)
        const rect=range.getBoundingClientRect()
        if(rect.bottom<=top||rect.top>=bottom||!rect.width)continue
        let start=0,end=node.length
        while(start<end){
            const middle=(start+end)>>1
            range.setEnd(node,middle+1)
            if(range.getBoundingClientRect().bottom>top)end=middle
            else start=middle+1
        }
        range.setStart(node,start)
        range.collapse(true)
        return range
    }
    return null
}

function* paragraphs(doc,anchor){
    let block, text=''
    for(const node of textNodes(doc)){
        if(anchor?.comparePoint(node,node.length)<0)continue
        const next=node.parentElement?.closest(blocks)??doc.body
        if(block!==next){
            if(text.trim())yield text
            block=next
            text=''
        }
        let start=anchor?.startContainer===node?anchor.startOffset:0
        while(start>0&&word.test(node.data[start]??'')&&word.test(node.data[start-1]))start--
        text+=node.data.slice(start)
    }
    if(text.trim())yield text
}

function* utterances(text,segmenter){
    const clean=text.replace(/\s+/g,' ').trim()
    const sentences=segmenter?Array.from(segmenter.segment(clean),part=>part.segment):[clean]
    for(let sentence of sentences){
        sentence=sentence.trim()
        while(sentence.length>limit){
            const cut=sentence.lastIndexOf(' ',limit)
            let end=cut>0?cut:limit
            if(/[\uD800-\uDBFF]/.test(sentence[end-1]))end--
            yield sentence.slice(0,end)
            sentence=sentence.slice(end).trimStart()
        }
        if(sentence)yield sentence
    }
}

function speechSection(doc,range,setLanguage){
    if(!doc?.body)return null
    const anchor=range?.cloneRange()
    anchor?.collapse(true)
    setLanguage(doc)
    const language=doc.documentElement.getAttribute('lang')||''
    return {language,blocks:Array.from(paragraphs(doc,anchor))}
}

export async function prepareSpeech(createBook,start,setLanguage,send,signal){
    // The rendered document can be released when the reader navigates away.
    const first=speechSection(start.doc,start.range,setLanguage)
    const source=await createBook()
    try{
        for(let index=start.index;index<source.sections.length&&!signal.aborted;index++){
            const section=source.sections[index]
            if(index!==start.index&&section.linear==='no')continue
            const text=index===start.index&&first?first:speechSection(await sectionDocument(section,signal),null,setLanguage)
            if(!text||signal.aborted)continue
            const {language,blocks}=text
            let segmenter
            try{segmenter=new Intl.Segmenter(language||undefined,{granularity:'sentence'})}catch{}
            let batch=[]
            for(const paragraph of blocks){
                for(const part of utterances(paragraph,segmenter)){
                    batch.push(part)
                    if(batch.length<12)continue
                    send({language,parts:batch})
                    batch=[]
                    await new Promise(resolve=>setTimeout(resolve,0))
                    if(signal.aborted)return
                }
            }
            if(batch.length)send({language,parts:batch})
        }
    }finally{source.destroy?.()}
}
