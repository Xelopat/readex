import test from 'node:test'
import assert from 'node:assert/strict'
import {PageNumbers,readPageLayout,savePageLayout} from '../../app/src/main/assets/pagination.js'

test('unknown section, non-linear content and changed chapter lengths invalidate only affected page offsets',()=>{
    const pages=new PageNumbers([{}, {linear:'no'}, {}, {}],false)
    pages.update(3,3)
    pages.update(0,2)
    assert.equal(pages.total,null)
    assert.equal(pages.locate(3),null)
    assert.deepEqual(pages.locate(2),{index:0,local:1,count:2})
    pages.words[0]=100
    assert.equal(pages.totalWords,null)
    pages.words[2]=250
    pages.words[3]=90
    assert.equal(pages.totalWords,440)
    assert.equal(pages.wordsAt(2,.5),225)
    pages.update(2,5)
    assert.equal(pages.total,10)
    pages.update(0,1)
    assert.equal(pages.total,9)
    assert.equal(pages.number(3,1),8)
    assert.deepEqual(pages.locate(2),{index:2,local:0,count:5})
    assert.equal(pages.locate(10),null)
})

test('reloading a saved layout replaces both page and word offsets',()=>{
    const previous=globalThis.localStorage
    let raw
    globalThis.localStorage={getItem:()=>raw,setItem:(key,value)=>{raw=value}}
    try{
        const book=new PageNumbers([{},{}],false,[100,200])
        book.update(0,10);book.update(1,11)
        savePageLayout('test',book,null,new Map())
        const different=new PageNumbers([{},{}],false,[10,20])
        different.update(0,4);different.update(1,3)
        assert.equal(different.total,7)
        assert.equal(different.totalWords,30)
        assert.ok(readPageLayout('test',different,false))
        assert.equal(different.total,21)
        assert.equal(different.totalWords,300)
        assert.deepEqual(different.locate(11),{index:1,local:0,count:11})
    }finally{globalThis.localStorage=previous}
})

test('page lookup agrees with a linear walk after repeated partial reflows',()=>{
    const sections=Array.from({length:300},(_,i)=>i%5?{}:{linear:'no'})
    const book=new PageNumbers(sections,false)
    for(let i=0;i<sections.length;i++)book.update(i,i%11+1)
    for(let i=0;i<60;i++){
        book.update(i*37%300,1+i%19)
        let page=0
        for(const [index,count] of book.counts.entries()){
            for(let local=0;local<count;local++){
                ++page
                assert.equal(book.number(index,local),page)
                assert.deepEqual(book.locate(page),{index,local,count})
            }
        }
        assert.equal(book.total,page)
    }
})
