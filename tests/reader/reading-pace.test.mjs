import test from 'node:test'
import {locale} from '../../app/src/main/assets/i18n.js'
import assert from 'node:assert/strict'
import {elapsedLabel,ActiveReadingTime,ReadingPace,typicalReadingSpeed,countReadingWords} from '../../app/src/main/assets/reading-pace.js'

test('reading time pauses with the menu and background, resumes without adding the break',()=>{
    const clock=new ActiveReadingTime()
    clock.update(0,true)
    assert.equal(clock.update(9000,false),9000)
    assert.equal(clock.update(109000,false),9000)
    clock.update(110000,true)
    assert.equal(clock.update(121000,false),20000)
    const reopened=new ActiveReadingTime(clock.elapsed)
    reopened.update(10,true)
    assert.equal(reopened.update(2010,false),22000)
})

test('timer flushes cannot reset idle limit and input resumes without counting the gap',()=>{
    const clock=new ActiveReadingTime()
    clock.update(5000,true)
    for(let i=1;i<=8;i++)clock.update(5000+15000*i,true)
    assert.equal(clock.elapsed,60000)
    clock.update(200000,true,true)
    assert.equal(clock.update(206000,false),66000)
})

test('speed counts the range rather than the chapter fraction, excludes jumps and long pauses',()=>{
    const pace=new ReadingPace()
    const doc={}
    const point={startContainer:{ownerDocument:doc},startOffset:0,cloneRange:()=>({
        setEnd(){},cloneContents:()=>({textContent:'слово '.repeat(100),querySelectorAll:()=>[]})
    })}
    pace.observe(0,0,false,0,null,point)
    assert.equal(pace.observe(1,20000,true,60,null,point).speed,300)
    assert.equal(pace.observe(8,21000,true,1600,300),false)
    assert.equal(pace.observe(9,91000,true,1650,300),false)
    assert.equal(pace.observe(10,101000,true,1700,300).speed,300)
    assert.equal(typicalReadingSpeed([290,300,305,50,310]),300)
    assert.equal(countReadingWords('Кто-то здесь. Время — 12 минут.'),5)
})

test('total time displays whole minutes and hours only',()=>{
    assert.equal(elapsedLabel(59000),locale==='ru'?'Меньше минуты':'Less than a minute')
    assert.equal(elapsedLabel(61000),locale==='ru'?'1 мин':'1 min')
    assert.equal(elapsedLabel(3600000),locale==='ru'?'1 ч':'1 h')
    assert.equal(elapsedLabel(3901000),locale==='ru'?'1 ч 05 мин':'1 h 05 min')
})
