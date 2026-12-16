import test from 'node:test'
import assert from 'node:assert/strict'
import {noteContainer} from '../../app/src/main/assets/reader-navigation.js'

function element(attributes,parentElement){
    return {parentElement,getAttribute:key=>attributes[key]??null}
}

test('a fragment inside a note selects the full note, including namespaced EPUB types',()=>{
    const note=element({'epub:type':'annotation footnote'})
    assert.equal(noteContainer(element({},note)),note)
    const namespaced={...element({}),getAttributeNS:(ns,key)=>
        ns==='http://www.idpf.org/2007/ops'&&key==='type'?'endnote':null}
    assert.equal(noteContainer(namespaced),namespaced)
    const role=element({role:'doc-footnote'})
    assert.equal(noteContainer(role),role)
})

test('chapter links, note collections and missing fragments retain chapter context',()=>{
    for(const marker of [null,0,element({'epub:type':'footnotes'}),element({role:'doc-noteref'}),
        element({'epub:type':'chapter'}),element({},element({role:'doc-endnotes'}))])
        assert.equal(noteContainer(marker),null)
})
