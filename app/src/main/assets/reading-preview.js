import {normalizeOptions,readerCss} from './reader-appearance.js'
import {localizeDocument} from './i18n.js'

localizeDocument()
globalThis.applyReadingPreview=options=>{
    document.getElementById('appearance').textContent=readerCss(normalizeOptions(options),true,true)
}
let initial={}
try{initial=JSON.parse(decodeURIComponent(location.hash.slice(1)))}catch{}
globalThis.applyReadingPreview(initial)
location.href='/reading-preview-ready'
