import {t} from './i18n.js'
import { ZipReader, BlobReader, TextWriter, BlobWriter, configure } from './vendor/fol/vendor/zip.js'
import {readRar} from './images.js'
import {decode,htmlText,textSections} from './documents.js'
configure({useWebWorkers:false})

export function fileType(name){
    const lower=name.toLowerCase()
    return lower.endsWith('.fb2.zip')?'fbz':lower.split('.').pop()
}
export async function archiveEntries(file,type){
    if(type==='rar')return readRar(file)
    const reader=new ZipReader(new BlobReader(file))
    return (await reader.getEntries()).filter(x=>!x.directory).map(x=>({
        name:x.filename,
        load:async()=>new File([await x.getData(new BlobWriter())],x.filename.toLowerCase())
    }))
}
function documentsBook(title,chapters){
    const sections=[],toc=[]
    for(const chapter of chapters){
        const index=sections.length
        const items=textSections(chapter.text)
        if(!items.length)continue
        for(const item of items)sections.push({...item,id:sections.length})
        toc.push({href:String(index),label:chapter.label})
    }
    return {metadata:{title},sections,toc,resolveHref:href=>({index:Number(href)}),
        splitTOCHref:href=>[Number(href),null],getTOCFragment:()=>null}
}
export async function fb3Book(file){
    const reader=new ZipReader(new BlobReader(file))
    try{
        const entries=await reader.getEntries()
        const docFor=async entry=>new DOMParser().parseFromString(await entry.getData(new TextWriter()),'application/xml')
        const types=entries.find(x=>x.filename==='[Content_Types].xml')
        let body
        if(types){
            const doc=await docFor(types)
            const part=[...doc.getElementsByTagNameNS('*','Override')].find(e=>/fb3-body/i.test(e.getAttribute('ContentType')))
            if(part)body=entries.find(e=>e.filename===part.getAttribute('PartName').replace(/^\//,''))
        }
        body??=entries.find(e=>/(^|\/)body\.xml$/i.test(e.filename))
        if(!body)throw Error(t('missing_fb3_text'))
        const doc=await docFor(body)
        const children=[...doc.documentElement.children]
        const chapters=(children.length?children:[doc.documentElement]).map(node=>{
            const label=node.getElementsByTagNameNS('*','title')[0]?.textContent?.trim()||t('section')
            const text=[...node.getElementsByTagNameNS('*','p')].map(p=>p.textContent).join('\n')||node.textContent
            return {label,text}
        })
        return documentsBook(file.name,chapters)
    }finally{await reader.close()}
}
export async function chmBook(name){
    const response=await fetch('/chm/index')
    if(!response.ok)throw Error(t('read_chm_failed'))
    const entries=await response.json(), html=entries.filter(e=>/\.html?$/i.test(e))
    const sections=[],toc=[]
    for(const path of html){
        const index=sections.length,label=path.split('/').pop()
        let url
        sections.push({id:index,size:1,async load(){
            if(url)return url
            const r=await fetch('/chm/file?entry='+encodeURIComponent(path))
            if(!r.ok)throw Error(t('chm_section_unavailable'))
            const html=decode(new Uint8Array(await r.arrayBuffer()))
            const fixture=textSections(htmlText(html),Infinity)[0]
            if(!fixture)throw Error(t('empty_section'))
            url=fixture.load()
            return url
        },unload:()=>{if(url)URL.revokeObjectURL(url);url=null}})
        toc.push({href:String(index),label})
    }
    return {metadata:{title:name},sections,toc,resolveHref:href=>({index:Number(href)}),
        splitTOCHref:href=>[Number(href),null],getTOCFragment:()=>null}
}
