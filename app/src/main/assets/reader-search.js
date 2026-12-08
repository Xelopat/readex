import {t} from './i18n.js'
import {searchMatcher} from './vendor/fol/search.js'
import {textWalker} from './vendor/fol/text-walker.js'

const matcher=searchMatcher(textWalker,{})

export async function sectionDocument(section,signal){
    if(section.createDocument)return section.createDocument()
    const url=await section.load()
    try{
        const response=await fetch(url,{signal})
        if(!response.ok)throw Error(t('section_unavailable'))
        const mime=response.headers.get('content-type')?.includes('xhtml')?'application/xhtml+xml':'text/html'
        return new DOMParser().parseFromString(await response.text(),mime)
    }finally{section.unload?.()}
}

export async function* searchBook(createBook,query,signal){
    const book=await createBook()
    const navigation=document.createElement('foliate-view')
    navigation.book=book
    try{
        for(const [index,section] of book.sections.entries()){
            if(signal.aborted)return
            const doc=await sectionDocument(section,signal)
            if(!doc?.body||signal.aborted)continue
            for(const {range,excerpt} of matcher(doc,query)){
                if(signal.aborted)return
                yield {index,cfi:navigation.getCFI(index,range),before:excerpt.pre,match:range.toString(),after:excerpt.post}
            }
            await new Promise(resolve=>setTimeout(resolve,0))
        }
    }finally{book.destroy?.()}
}
