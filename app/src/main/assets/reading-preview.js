import {normalizeOptions,readerCss} from './reader-appearance.js'

globalThis.applyReadingPreview=options=>{
    document.getElementById('appearance').textContent=readerCss(normalizeOptions(options),true)
}
globalThis.applyReadingPreview({})
