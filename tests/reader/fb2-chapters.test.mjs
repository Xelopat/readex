import test from 'node:test'
import assert from 'node:assert/strict'
import {openPreparedFB2} from '../../app/src/main/assets/vendor/fol/fb2.js'
import {PageNumbers,readPageLayout,savePageLayout} from '../../app/src/main/assets/pagination.js'
import {chapterSeconds,ReadingPace,readingDuration} from '../../app/src/main/assets/reading-pace.js'
import {addChapterStarts,chapterMarkRatios,chapterSegments,chapterTimeline,currentChapter,collectChapterTargets} from '../../app/src/main/assets/reader-navigation.js'

test('FB2 section links mark all twelve chapter starts even with an old empty layout',async()=>{
    const book=openPreparedFB2({sectionData:Array.from({length:12},(_,i)=>({
        title:'Chapter '+(i+1),ids:[],html:'',size:10
    }))})
    const targets=await collectChapterTargets(book)
    const pages=new Map()
    addChapterStarts(pages,targets)
    assert.equal(pages.size,12)
    const numbers={total:120,counts:Array(12).fill(10)}
    const marks=chapterMarkRatios(chapterTimeline(numbers,pages),numbers.total,230)
    assert.equal(marks.length,11) // page 1 already coincides with the left endpoint
    assert.equal(marks[0],10/119)
    assert.equal(marks.at(-1),110/119)
})

test('repair preserves measured nested chapter pages and internal note links',async()=>{
    const book=openPreparedFB2({sectionData:[{title:'Part',ids:['note'],html:'',size:10,
        titles:[{index:0,title:'Inside'}]}]})
    const targets=await collectChapterTargets(book)
    const pages=new Map([[0,[4]]])
    addChapterStarts(pages,targets)
    addChapterStarts(pages,targets)
    assert.deepEqual(pages.get(0),[0,4])
    assert.equal(book.resolveHref('0#0').anchor({querySelector:s=>s}),'[data-foliate-id="0"]')
    assert.equal(book.resolveHref('#note').anchor({getElementById:id=>id}),'note')
})

test('thin chapters keep their real boundaries as the slider changes width',()=>{
    const numbers={total:101,counts:[101],words:[10100]}
    const chapters=new Map([[0,[0,1,2,12,13,14,30,98,99,100]]])
    const starts=chapterTimeline(numbers,chapters)
    const expected=[.01,.02,.12,.13,.14,.30,.98,.99]
    assert.deepEqual(chapterMarkRatios(starts,101,250),expected)
    assert.deepEqual(chapterMarkRatios(starts,101,600),expected)
    assert.deepEqual(chapterMarkRatios(starts,101,0),[])
    assert.deepEqual(chapterMarkRatios([],101,600),[])
    assert.equal(chapterSeconds(starts,12,1200,200,new ReadingPace(),2600),30)
    assert.equal(chapterSeconds(starts,13,1300,200,new ReadingPace(),2600),30)
    for(const width of [80,160,260,480,1000]){
        const parts=chapterSegments(chapterMarkRatios(starts,101,width),width)
        assert.deepEqual(parts.map(s=>s.start),[0,...expected])
        assert.equal(parts[0].left.gap,0)
        assert.equal(parts.at(-1).right.gap,0)
        for(const [i,s] of parts.entries()){
            if(i)assert.deepEqual(parts[i-1].right,s.left)
            assert.ok(s.length*width-s.left.gap-s.right.gap>=.699*s.length*width)
        }
    }
    const narrow=chapterSegments(expected,250),wide=chapterSegments(expected,1000)
    assert.deepEqual(narrow[0].right,{gap:.375,radius:.5})
    assert.deepEqual(wide[0].right,{gap:1.5,radius:2})
    assert.deepEqual(narrow[5].right,wide[5].right)
    assert.deepEqual(chapterMarkRatios([0,5,5,100,101].map(page=>({page})),101,80),[.05])
})

test('chapter time uses full sections, skips notes and changes exactly at a heading',()=>{
    const pages=new Map([[0,[0]],[2,[0]],[3,[0,4,4]],[4,[0]]])
    const numbers={counts:[4,3,0,8,2],words:[400,300,0,800,200],total:17}
    const starts=chapterTimeline(numbers,pages)
    assert.deepEqual(starts,[{page:0,word:0},{page:7,word:700},{page:11,word:1100},{page:15,word:1500}])
    const pace=new ReadingPace()
    assert.equal(chapterSeconds(starts,3,300,200,pace,420),120)
    assert.equal(chapterSeconds(starts,7,700,200,pace,300),120)
    assert.equal(chapterSeconds(starts,15,1500,200,pace,60),60)
    assert.equal(chapterSeconds(starts,16,1600,200,pace,30),30)
})

test('do not invent times with no chapters or no samples, use page pace if available',()=>{
    const pace=new ReadingPace([20,40])
    const starts=[{page:1},{page:3}]
    assert.equal(chapterSeconds(starts,0,null,null,pace,100),null)
    assert.equal(chapterSeconds([],1,null,null,pace,100),null)
    assert.equal(chapterSeconds([starts[0]],1,null,null,pace,100),null)
    assert.equal(chapterSeconds(starts,1,null,null,new ReadingPace(),null),null)
    assert.equal(chapterSeconds(starts,1.5,null,null,pace,100),45)
    assert.equal(chapterSeconds(starts,1.5,null,null,pace,25),25)
    assert.notEqual(readingDuration(59),readingDuration(60))
})

test('scrolling preserves two headings on one screen across cached openings',()=>{
    const old=globalThis.localStorage
    let storage
    globalThis.localStorage={getItem:()=>storage,setItem:(_,data)=>{storage=data}}
    try{
        const numbers=new PageNumbers([{}],false,[1000])
        numbers.update(0,3)
        savePageLayout('test',numbers,[2500],new Map([[0,[0,.25,.5]]]))
        const fresh=new PageNumbers([{}],false)
        const entry=readPageLayout('test',fresh,true)
        const starts=chapterTimeline(fresh,new Map(entry.marks),entry.heights,1000)
        assert.deepEqual(starts,[{page:0,word:0},{page:.25,word:100},{page:.5,word:200}])
        assert.equal(chapterSeconds(starts,.3,120,200,new ReadingPace(),264),24)
    }finally{
        if(old===undefined)delete globalThis.localStorage
        else globalThis.localStorage=old
    }
})

test('TOC follows real nested anchors, including chapters closer than a slider mark',async()=>{
    const links=new Map()
    const book={sections:[{}, {}, {}, {}],toc:[{href:'first'},{href:'part',subitems:[
        {href:'a'},{href:'b'},{href:'missing'}]}],resolveHref:href=>({
        index:href==='first'?0:2,anchor:href==='part'?undefined:()=>({first:0,a:12,b:13})[href]})}
    await collectChapterTargets(book,links)
    assert.equal(currentChapter(links,0,anchor=>anchor()),'first')
    assert.equal(currentChapter(links,1,anchor=>anchor()),'first')
    assert.equal(currentChapter(links,2,anchor=>anchor()),'part')
    assert.equal(currentChapter(links,2,anchor=>anchor()-12),'a')
    assert.equal(currentChapter(links,2,anchor=>anchor()-13),'b')
    assert.equal(currentChapter(links,undefined,()=>0),undefined)
})
