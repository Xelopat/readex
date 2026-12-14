import test from 'node:test'
import assert from 'node:assert/strict'
import {paintQuoteHighlights,quoteAtPoint} from '../../app/src/main/assets/reader-highlights.js'
import {openingTokens} from '../../app/src/main/assets/reader-selection.js'

const targets=text=>openingTokens(text).map(([start,end])=>text.slice(start,end))

test('the first glyph and word have distinct targets, with or without a space',()=>{
    for(const dash of ['—','–','-','«','“']){
        for(const space of ['',' ','\u00a0','\u2009']){
            assert.deepEqual(targets(dash+space+'Привет, мир!'),[dash,'Привет'])
        }
    }
    assert.deepEqual(targets('—'),['—'])
    assert.deepEqual(targets('Я здесь.'),['Я'])
    assert.deepEqual(targets('123 страницы'),['123'])
})

test('retain original UTF-16 offsets including markup splits, accents and discretionary hyphens',()=>{
    assert.deepEqual(openingTokens('  Ж'+'изнь продолжается'),[[2,7]])
    assert.deepEqual(targets('\u200b А\u0301ист пролетел.'),['А\u0301ист'])
    assert.deepEqual(targets('кто-то тут'),['кто-то'])
    assert.deepEqual(targets('по\u00adчитай книгу'),['по\u00adчитай'])
    assert.deepEqual(targets('l’amour existe'),['l’amour'])
    assert.deepEqual(openingTokens('📚 Книга'),[[0,2],[3,8]])
    assert.deepEqual(targets('\n\u200b\u00ad\u00a0'),[])
})

test('tapping only the painted portion of a multi-line quote finds it until removed',()=>{
    class Range {
        getClientRects(){
            return [{left:80,right:280,top:10,bottom:32,width:200,height:22},
                {left:12,right:60,top:32,bottom:54,width:48,height:22}]
        }
    }
    const doc={defaultView:{Range,Highlight:class {},CSS:{highlights:new Map()}},
        createElement:()=>({}),head:{append(){}}}
    const note={position:{index:0},quote:'Пример',highlightCfi:'example'}
    const resolve=()=>({index:0,anchor:()=>new Range()})
    paintQuoteHighlights(doc,0,[note],resolve)
    assert.equal(quoteAtPoint(doc,100,20),note)
    assert.equal(quoteAtPoint(doc,12,34),note)
    assert.equal(quoteAtPoint(doc,55,20),undefined)
    assert.equal(quoteAtPoint(doc,100,39),undefined)
    paintQuoteHighlights(doc,0,[],resolve)
    assert.equal(quoteAtPoint(doc,100,20),undefined)
})
