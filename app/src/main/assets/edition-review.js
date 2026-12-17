import {planEdition} from './edition.js'

globalThis.prepareEdition=async files=>{
    try{
        const {preview,commit}=await planEdition(localStorage,files,async (position,notes)=>{
            const {locateEdition}=await import('./edition-text.js')
            return locateEdition(files,position,notes)
        })
        globalThis.commitEdition=commit
        globalThis.editionResult=preview
    }catch(error){
        console.warn(error)
        globalThis.editionResult=false
    }
}
