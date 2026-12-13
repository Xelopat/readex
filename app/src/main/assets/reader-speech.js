import {sectionDocument} from './reader-search.js'
import * as CFI from './vendor/fol/epubcfi.js'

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
    let block, text='', spans=[]
    for(const node of textNodes(doc)){
        if(anchor?.comparePoint(node,node.length)<0)continue
        const next=node.parentElement?.closest(blocks)??doc.body
        if(block!==next){
            if(text.trim())yield {text,spans}
            block=next
            text=''
            spans=[]
        }
        let start=anchor?.startContainer===node?anchor.startOffset:0
        while(start>0&&word.test(node.data[start]??'')&&word.test(node.data[start-1]))start--
        if(start<node.length){
            spans.push({node,start,offset:text.length})
            text+=node.data.slice(start)
        }
    }
    if(text.trim())yield {text,spans}
}

function* utterances(text,segmenter){
    const sentences=segmenter?segmenter.segment(text):[{segment:text,index:0}]
    for(const {segment,index} of sentences){
        let sentence=segment.trimStart(),offset=index+segment.length-sentence.length
        sentence=sentence.trimEnd()
        while(sentence.length>limit){
            const cut=sentence.slice(0,limit+1).search(/\s\S*$/)
            let end=cut>0?cut:limit
            if(/[\uD800-\uDBFF]/.test(sentence[end-1]))end--
            yield {text:sentence.slice(0,end).replace(/\s+/g,' '),offset}
            const rest=sentence.slice(end).trimStart()
            offset+=sentence.length-rest.length
            sentence=rest
        }
        if(sentence)yield {text:sentence.replace(/\s+/g,' '),offset}
    }
}

function speechSection(doc,range,setLanguage){
    if(!doc?.body)return null
    const anchor=range?.cloneRange()
    anchor?.collapse(true)
    setLanguage(doc)
    const language=doc.documentElement.getAttribute('lang')||''
    return {language,blocks:Array.from(paragraphs(doc,anchor)),doc}
}

function* anchoredParts(paragraph,segmenter,doc,base){
    const range=doc.createRange()
    let spanIndex=0
    for(const {text,offset} of utterances(paragraph.text,segmenter)){
        const {spans}=paragraph
        while(spanIndex+1<spans.length&&spans[spanIndex+1].offset<=offset)spanIndex++
        const {node,start,offset:spanOffset}=spans[spanIndex]
        let cfi=''
        try{
            range.setStart(node,start+offset-spanOffset)
            range.collapse(true)
            cfi=CFI.joinIndir(base,CFI.fromRange(range))
        }catch{}
        yield {text,cfi}
    }
}

// A spine item can contain several TOC targets, or continue a previous chapter.
function chapterBoundaries(doc,targets){
    const markers=new Set()
    let startsChapter=false
    for(const resolve of targets??[]){
        let marker
        try{marker=resolve?.(doc)}catch{}
        if(marker?.nodeType===Node.ELEMENT_NODE)markers.add(marker)
        else startsChapter=true
    }
    const ordered=[...markers].sort((a,b)=>a.compareDocumentPosition(b)&Node.DOCUMENT_POSITION_FOLLOWING?-1:1)
    return {startsChapter,ordered}
}

export async function prepareSpeech(createBook,start,setLanguage,send,signal,chapterTargets){
    // The rendered document can be released when the reader navigates away.
    const first=speechSection(start.doc,start.range,setLanguage)
    const source=await createBook()
    try{
        const targets=await chapterTargets
        let chapter=0
        for(let index=start.index;index<source.sections.length&&!signal.aborted;index++){
            const section=source.sections[index]
            if(index!==start.index&&section.linear==='no')continue
            const text=index===start.index&&first?first:speechSection(await sectionDocument(section,signal),null,setLanguage)
            if(!text||signal.aborted)continue
            const {language,blocks,doc}=text
            const {startsChapter,ordered}=chapterBoundaries(doc,targets?.get(index))
            if(startsChapter||!targets?.size)chapter++
            let marker=0
            const base=section.cfi??CFI.fake.fromIndex(index)
            let segmenter
            try{segmenter=new Intl.Segmenter(language||undefined,{granularity:'sentence'})}catch{}
            let batch=[]
            for(const paragraph of blocks){
                const firstNode=paragraph.spans[0].node
                while(marker<ordered.length&&ordered[marker].compareDocumentPosition(firstNode)&Node.DOCUMENT_POSITION_FOLLOWING){
                    if(batch.length)send({language,index,chapter,parts:batch})
                    batch=[]
                    chapter++
                    marker++
                }
                for(const part of anchoredParts(paragraph,segmenter,doc,base)){
                    batch.push(part)
                    if(batch.length<12)continue
                    send({language,index,chapter,parts:batch})
                    batch=[]
                    await new Promise(resolve=>setTimeout(resolve,0))
                    if(signal.aborted)return
                }
            }
            if(batch.length)send({language,index,chapter,parts:batch})
        }
    }finally{source.destroy?.()}
}
