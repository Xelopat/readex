import assert from 'node:assert/strict'
import test from 'node:test'

// Only the ordered text walker and element positions are needed for batch boundaries.
globalThis.NodeFilter={SHOW_ELEMENT:1,SHOW_TEXT:4,SHOW_CDATA_SECTION:8}
globalThis.Node={ELEMENT_NODE:1,DOCUMENT_POSITION_FOLLOWING:4}
const {prepareSpeech}=await import('../../app/src/main/assets/reader-speech.js')

function documentWith(...lines){
    const nodes=lines.map((data,order)=>({data,order,length:data.length,parentElement:{closest:()=>({})}}))
    return {
        body:{},documentElement:{getAttribute:()=> 'en'},
        createRange:()=>({}),
        createTreeWalker:()=>{
            let i=0
            return {nextNode:()=>nodes[i++]}
        },
        marker:order=>({nodeType:1,order,compareDocumentPosition:node=>node.order>=order?4:2}),
    }
}

async function batches(docs,targets){
    const result=[]
    const sections=docs.map(doc=>({createDocument:()=>doc}))
    await prepareSpeech(async()=>({sections}),{doc:docs[0],index:0},()=>{},batch=>{
        result.push({chapter:batch.chapter,lines:batch.parts.map(part=>part.text)})
    },new AbortController().signal,Promise.resolve(targets))
    return result
}

test('a TOC anchor inside a section flushes the batch before the new chapter',async()=>{
    const doc=documentWith('One','Two','Three','Four')
    const marker=doc.marker(2)
    const result=await batches([doc],new Map([[0,[()=>marker,()=>doc.marker(0),()=>marker]]]))
    assert.deepEqual(result.map(b=>b.lines),[['One','Two'],['Three','Four']])
    assert.notEqual(result[0].chapter,result[1].chapter)
})

test('a chapter can span several spine items',async()=>{
    const docs=['One','Two','Three'].map(line=>documentWith(line))
    const result=await batches(docs,new Map([[0,[()=>0]],[2,[()=>0]]]))
    assert.equal(result[0].chapter,result[1].chapter)
    assert.notEqual(result[1].chapter,result[2].chapter)
})

test('without a TOC each section is a chapter, even across a 12-utterance batch',async()=>{
    const first=documentWith(...Array.from({length:13},(_,i)=>'Line '+i))
    const result=await batches([first,documentWith('Next')])
    assert.deepEqual(result.map(b=>b.lines.length),[12,1,1])
    assert.equal(result[0].chapter,result[1].chapter)
    assert.notEqual(result[1].chapter,result[2].chapter)
})
