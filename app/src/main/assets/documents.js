import { ZipReader, BlobReader, TextWriter, configure } from './vendor/fol/vendor/zip.js'
configure({ useWebWorkers: false })

export function decode(bytes) {
    if (bytes[0] === 255 && bytes[1] === 254) return new TextDecoder('utf-16le').decode(bytes)
    if (bytes[0] === 254 && bytes[1] === 255) return new TextDecoder('utf-16be').decode(bytes)
    try { return new TextDecoder('utf-8', { fatal: true }).decode(bytes) }
    catch { return new TextDecoder('windows-1251').decode(bytes) }
}

function readRTF(bytes) {
    const raw = new TextDecoder('iso-8859-1').decode(bytes)
    const tokens = raw.match(/\\'[0-9a-f]{2}|\\[a-z]+-?\d* ?|\\[\s\S]|[{}]|[^\\{}]+/gi) || []
    const stack = []
    let skip = false, uc = 1, fallback = 0, out = '', decoder = new TextDecoder('windows-1252')
    const hidden = new Set('fonttbl colortbl stylesheet info pict object header footer generator listtable listoverridetable fldinst datastore themedata'.split(' '))
    for (const token of tokens) {
        if (token === '{') { stack.push([skip,uc,decoder]); continue }
        if (token === '}') { if (stack.length) [skip,uc,decoder] = stack.pop(); continue }
        if (token === '\\*') { skip = true; continue }
        if (skip) continue
        const m = /^\\([a-z]+)(-?\d+)? ?$/i.exec(token)
        if (m) {
            const [,key,arg] = m
            if (hidden.has(key)) skip = true
            else if (key === 'ansicpg') { try { decoder = new TextDecoder('windows-'+arg) } catch {} }
            else if (key === 'uc') uc = Math.max(0,Number(arg))
            else if (key === 'u') { out += String.fromCharCode(Number(arg)&65535); fallback = uc }
            else if (key === 'par' || key === 'line' || key === 'row') out += '\n'
            else if (key === 'tab' || key === 'cell') out += '\t'
            else if (key === 'emdash') out += '—'
            else if (key === 'endash') out += '–'
        } else {
            let text
            if (token.startsWith("\\'")) text = decoder.decode(Uint8Array.of(parseInt(token.slice(2),16)))
            else if (token[0] === '\\') text = token[1] === '~' ? ' ' : token[1]
            else text = token.replace(/[\r\n]/g,'')
            const drop = Math.min(fallback,text.length); fallback -= drop
            out += text.slice(drop)
        }
    }
    return out
}

async function word97(bytes) {
    await new Promise((ok,fail) => {
        const s=document.createElement('script'); s.src='./vendor/cfb/cfb.js';s.onload=ok;s.onerror=fail;document.head.append(s)
    })
    const archive=globalThis.CFB.read(bytes,{type:'array'})
    const stream=name=>{ const x=globalThis.CFB.find(archive,name)?.content;if(!x)throw Error('Разновидность DOC не поддерживается');return Uint8Array.from(x) }
    const word=stream('WordDocument'), w=new DataView(word.buffer)
    if(w.getUint16(10,true)&0x100) throw Error('Документ защищён паролем')
    const table=stream(w.getUint16(10,true)&0x200?'1Table':'0Table'), t=new DataView(table.buffer)
    let off=32
    off+=2+w.getUint16(off,true)*2
    const ccpText=w.getUint32(off+2+3*4,true)
    off+=2+w.getUint16(off,true)*4
    if(w.getUint16(off,true)<=33)throw Error('Версия DOC не поддерживается')
    let p=w.getUint32(off+2+33*8,true)
    while(table[p]===1)p+=3+t.getUint16(p+1,true)
    if(table[p]!==2)throw Error('Таблица текста DOC не найдена')
    const count=(t.getUint32(p+1,true)-4)/12
    if(!Number.isInteger(count)||count<=0||count>table.length/12)throw Error('Повреждённая таблица DOC')
    p+=5
    const codepage=w.getUint16(6,true)===0x419?'windows-1251':'windows-1252'
    let text=''
    for(let i=0;i<count;i++){
        const start=t.getUint32(p+i*4,true),end=Math.min(ccpText,t.getUint32(p+(i+1)*4,true))
        if(start>=ccpText)break
        const fc=t.getUint32(p+4*(count+1)+8*i+2,true), compressed=!!(fc&0x40000000)
        const offset=(fc&0x3fffffff)/(compressed?2:1)
        text+=new TextDecoder(compressed?codepage:'utf-16le').decode(word.subarray(offset,offset+(end-start)*(compressed?1:2)))
    }
    return text.replace(/[\r\v\f]/g,'\n').replace(/\x13[^\x14\x15]*(?:\x14|\x15)/g,'').replace(/[\x00-\x08\x0e-\x1f]/g,'')
}

async function office(file,type) {
    const reader=new ZipReader(new BlobReader(file))
    try {
        const entry=(await reader.getEntries()).find(e=>e.filename===(type==='docx'?'word/document.xml':'content.xml'))
        if(!entry)throw Error('В архиве отсутствует документ')
        const doc=new DOMParser().parseFromString(await entry.getData(new TextWriter()),'application/xml')
        return Array.from(doc.getElementsByTagNameNS('*','*')).filter(e=>e.localName==='p'||type==='odt'&&e.localName==='h')
            .map(e=>e.textContent).join('\n')
    } finally {await reader.close()}
}

export function htmlText(text){
    const doc=new DOMParser().parseFromString(text,'text/html')
    doc.querySelectorAll('script,style,noscript,template').forEach(e=>e.remove())
    doc.querySelectorAll('p,br,div,h1,h2,h3,h4,li,tr').forEach(e=>e.append('\n'))
    return doc.body.textContent
}

export async function makeDocument(file,type) {
    let text
    if(type==='docx'||type==='odt')text=await office(file,type)
    else {
        const bytes=new Uint8Array(await file.arrayBuffer())
        if(type==='rtf')text=readRTF(bytes)
        else if(type==='doc' && bytes[0]===0xd0)text=await word97(bytes)
        else {
            text=decode(bytes)
            if(type==='doc'&&text.startsWith('{\\rtf'))text=readRTF(bytes)
            else if(['html','htm','xhtml','doc'].includes(type)) {
                if(type==='doc' && !/<html|<!doctype|<body/i.test(text))throw Error('Разновидность DOC не поддерживается')
                text=htmlText(text)
            }
        }
    }
    if(!text.trim())throw Error('В документе нет доступного текста')
    return {metadata:{title:file.name},sections:textSections(text),splitTOCHref:()=>[],getTOCFragment:()=>null}
}

export function textSections(text,limit=24000) {
    if(!text.trim())return []
    const sections=[]
    let lines=[],size=0
    function flush(){
        if(!lines.length)return
        const markup='<!doctype html><meta charset="utf-8"><body>'+lines.map(s=>'<p>'+s.replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;')+'</p>').join('')
        const blob=new Blob([markup],{type:'text/html'});let url
        sections.push({id:sections.length,size:blob.size,load:()=>url||=URL.createObjectURL(blob),unload:()=>{if(url)URL.revokeObjectURL(url);url=null}})
        lines=[];size=0
    }
    for(const line of text.split(/\r\n?|\n/)){lines.push(line);size+=line.length;if(size>=limit)flush()}
    flush()
    return sections
}
