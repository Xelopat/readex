import en from './i18n/en.js'
import ru from './i18n/ru.js'

const bundles={en,ru}
const language=new URLSearchParams(globalThis.location?.search).get('lang')??globalThis.navigator?.language
export const locale=language?.split('-')[0]==='ru'?'ru':'en'

export function t(key,...values){
    const message=bundles[locale][key]??en[key]??key
    return message.replace(/\{(\d+)\}/g,(_,index)=>String(values[index]??''))
}

export function localizeDocument(){
    document.documentElement.lang=locale
    for(const element of document.querySelectorAll('[data-i18n]'))element.textContent=t(element.dataset.i18n)
    for(const attribute of ['aria-label','aria-description','placeholder','title']){
        const source='data-i18n-'+attribute
        for(const element of document.querySelectorAll('['+source+']'))element.setAttribute(attribute,t(element.getAttribute(source)))
    }
}
