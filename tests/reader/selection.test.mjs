import test from 'node:test'
import assert from 'node:assert/strict'
import {paintQuoteHighlights,quoteAtPoint} from '../../app/src/main/assets/reader-highlights.js'
import {tapPageDirection} from '../../app/src/main/assets/reader-navigation.js'
import {vocabularyExample,openingTokens,tokenAt,toolbarY,selectionBand,selectionSpeed,wordBoundary,refineBoundary,signedQuote,quoteParts,quoteDrafts} from '../../app/src/main/assets/reader-selection.js'

test('vocabulary keeps the selected sentence, including words split by inline markup',()=>{
    assert.equal(vocabularyExample('Он встал. Где мой ','ключ',' от двери? Я опаздываю.'),'Где мой ключ от двери?')
    assert.equal(vocabularyExample('Лесной\n','ключ',' бил из-под земли.'),'Лесной ключ бил из-под земли.')
    const example=vocabularyExample('текст '.repeat(100),'ключ',' текст'.repeat(100))
    assert.ok(example.length<280&&example.startsWith('…')&&example.endsWith('…')&&example.includes('ключ'))
})

test('a quote card saves the original location once after leaving for the photo picker',()=>{
    const drafts=quoteDrafts(),saved=[]
    const bookmark={quote:'Книга',position:{index:4,offset:.12},highlightCfi:'range'}
    const id=drafts.capture('A',bookmark)
    const write=item=>saved.push(item)
    assert.equal(drafts.save(id,'B',write),false)
    assert.equal(drafts.save(id,'A',write),true)
    assert.equal(drafts.save(id,'A',write),true)
    assert.deepEqual(saved,[bookmark])
    const next=drafts.capture('A',null)
    assert.equal(drafts.save(id,'A',write),false)
    assert.equal(drafts.save(next,'A',write),false)
})

test('quote cards preserve dialogue breaks and omit missing attribution',()=>{
    const text='— Неужели?\n\n— Именно.'
    assert.deepEqual(quoteParts(text,'  Моя\n книга ','Имя\tФамилия'),{text,source:'Имя Фамилия, Моя книга'})
    assert.deepEqual(quoteParts(text,null,''),{text,source:''})
    assert.equal(quoteParts('  \n','Книга','Автор'),null)
})

test('shared quotes keep their lines and omit missing source fields',()=>{
    assert.equal(signedQuote('Один.\nДва.','Моя книга','Иван\nИванов'),'Один.\nДва.\n\n— Иван Иванов, Моя книга')
    assert.equal(signedQuote('слово','','Автор'),'слово\n\n— Автор')
    assert.equal(signedQuote('слово','Книга','   '),'слово\n\n— Книга')
    assert.equal(signedQuote('слово',null,''),'слово')
    assert.equal(signedQuote('  ','Книга','Автор'),'')
})

test('pressing inside a word preserves hyphens, accents and punctuation boundaries',()=>{
    for(const text of ['Привет','кое-кто','Книга','читатель','e\u0301lan','📚','по\u00adчитай']){
        const line='Я — '+text+'!'
        for(let i=4;i<4+text.length;i++)assert.deepEqual(tokenAt(line,i),[4,4+text.length])
        assert.deepEqual(tokenAt(line,2),[2,3])
        assert.equal(tokenAt(line,3),undefined)
        assert.deepEqual(tokenAt(line,line.length-1),[line.length-1,line.length])
    }
})

test('toolbar moves below the top line, above the bottom line and between distant handles',()=>{
    assert.equal(toolbarY(24,46,24,730),78)
    assert.equal(toolbarY(705,730,24,730),625)
    assert.equal(toolbarY(100,120,24,730),152)
    const y=toolbarY(25,729,24,730)
    assert.ok(y>80&&y+48<675)
})

test('tap boundaries use actual screen percentages in both orientations and hand layouts',()=>{
    for(const width of [320,360,411,720,1080,1440,2340]){
        const direction=(x,scheme)=>tapPageDirection(x/width,scheme,false,.65,.15,.24,.18)
        for(const x of [Math.floor(width*.24)-1,Math.ceil(width*.24)+1,Math.floor(width*.42)-1,Math.ceil(width*.42)+1]){
            const expected=x<width*.24?1:x<width*.42?-1:0
            assert.equal(direction(x,'left'),expected)
            assert.equal(direction(width-x,'right'),expected)
        }
        assert.equal(direction(.65*width-1,'standard'),-1)
        assert.equal(direction(.65*width+1,'standard'),0)
        assert.equal(direction(.85*width-1,'standard'),0)
        assert.equal(direction(.85*width+1,'standard'),1)
    }
})

test('continuous selection fills the line endings and paragraph gap in either direction',()=>{
    const first={x:57,top:40,bottom:63},last={x:110,top:175,bottom:198}
    assert.deepEqual(selectionBand(first,last,12,348),[
        [57,40],[348,40],[348,172],[110,172],[110,198],[12,198],[12,66],[57,66]])
    const rtl=selectionBand(first,last,12,348,true)
    assert.equal(rtl[1][0],12)
    assert.equal(rtl[5][0],348)
    assert.deepEqual(selectionBand(first,{...first,x:62},12,348),[[57,40],[62,40],[62,63],[57,63]])
})

test('edge scrolling is symmetric, accelerates and stops away from either edge',()=>{
    assert.equal(Math.abs(selectionSpeed(300,24,704)),0)
    assert.equal(selectionSpeed(670,24,704),-selectionSpeed(58,24,704))
    assert.ok(selectionSpeed(695,24,704)>selectionSpeed(670,24,704))
    assert.equal(selectionSpeed(770,24,704),selectionSpeed(704,24,704))
})

test('initial sweep snaps the moving boundary outward without including adjacent punctuation',()=>{
    const line='— Кто-то, прочитай!'
    assert.equal(wordBoundary(line,4,-1),2)
    assert.equal(wordBoundary(line,4,1),8)
    assert.equal(wordBoundary(line,13,1),18)
    assert.equal(wordBoundary(line,13,-1),10)
    assert.equal(wordBoundary(line,1,1),1)
    assert.equal(wordBoundary(line,8,1),8)
})

test('fast reversal stays on words, deliberate correction selects characters in both directions',()=>{
    for(const side of [-1,1]){
        const motion={x:0,y:0,time:0}
        const move=(x,t,back=true)=>refineBoundary(motion,x*side,0,t,back)
        assert.equal(move(48,55,false),false)
        assert.equal(move(32,78),false)
        assert.equal(move(31,83),false)
        assert.equal(move(28,114),false)
        assert.equal(move(21,167),true)
        assert.equal(move(24,184,false),true)
        assert.equal(move(57,213,false),false)
        assert.equal(move(52,314),true)
        assert.equal(refineBoundary(motion,52*side,0,320,false,true),false)
    }
})

test('precision ignores micro jitter and resets on a new line',()=>{
    const m={x:24,y:12,time:0}
    assert.equal(refineBoundary(m,25,12,240,true),false)
    assert.equal(refineBoundary(m,32,12,335,false),true)
    assert.equal(refineBoundary(m,33,40,535,false),false)
})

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
