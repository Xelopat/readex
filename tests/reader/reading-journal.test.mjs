import test from 'node:test'
import assert from 'node:assert/strict'
import {ActiveReadingTime} from '../../app/src/main/assets/reading-pace.js'
import {ReadingJournal,dayKey,periodBounds,summarize,goalProgress,goalKey,annualReading} from '../../app/src/main/assets/reading-journal.js'
import {readingYears,exportReadingBackup,importReadingBackup,validateReadingBackup} from '../../app/src/main/assets/reading-backup.js'

class Storage extends Map {
    get length(){return this.size}
    key(i){return [...this.keys()][i]}
    getItem(k){return this.get(k)??null}
    setItem(k,v){this.set(k,String(v))}
    removeItem(k){this.delete(k)}
}
const local=s=>new Date(s+'T12:00:00')
test('midnight, idle cutoff and foreground changes use only newly accrued book time',()=>{
    const storage=new Storage(),journal=new ReadingJournal(storage)
    const clock=new ActiveReadingTime(123456,journal)
    const start=+new Date('2026-12-31T23:59:45')
    clock.update(0,true,false,start)
    clock.update(999999,false,false,start+999999)
    clock.update(1000000,true,false,start+1000000)
    clock.update(1000100,false,false,start+1000100)
    journal.flush()
    const days=journal.snapshot()
    assert.equal(days.get('2026-12-31').ms,15000)
    assert.equal(days.get('2027-01-01').ms,45100)
    assert.equal(clock.elapsed,123456+60100)
    assert.equal(summarize(days,local('2027-01-01'),'week').ms,60100)
    assert.equal(summarize(days,local('2027-01-01'),'month').ms,45100)
    assert.equal(summarize(days,local('2027-01-01'),'month',-1).ms,15000)
})
test('new books share the same day and elapsed milliseconds are not rounded per event',()=>{
    const storage=new Storage()
    for(let i=0;i<2;i++){
        const journal=new ReadingJournal(storage),clock=new ActiveReadingTime(0,journal)
        for(let j=0;j<=100;j++)clock.update(j*.55,true,false,+local('2026-11-30')+j)
        journal.flush()
        journal.flush()
    }
    assert.equal(new ReadingJournal(storage).day('2026-11-30').ms,110)
})
test('speed needs two valid samples and period speed uses all readings across days',()=>{
    const journal=new ReadingJournal(new Storage())
    const a=local('2024-02-28'),b=local('2024-02-29')
    journal.interval(+a,30000)
    journal.interval(+b,45000)
    journal.sample(180,a)
    for(const n of [null,NaN,5000,10])journal.sample(n,a)
    journal.sample(210,b)
    journal.sample(300,b)
    journal.flush()
    const days=journal.snapshot()
    assert.equal(summarize(days,a,'day').speed,null)
    assert.equal(summarize(days,b,'day').speed,255)
    const month=summarize(days,a,'month')
    assert.equal(month.speed,230)
    assert.equal(month.active,2)
    assert.equal(month.ms,75000)
    assert.deepEqual(periodBounds(b,'month').map(dayKey),['2024-02-01','2024-03-01'])
    assert.deepEqual(periodBounds(local('2027-01-03'),'week').map(dayKey),['2026-12-28','2027-01-04'])
})
test('backup merge preserves newer local totals, adds other devices once, and rejects invalid records',()=>{
    const date=local('2026-12-15')
    const source=new Storage(),target=new Storage()
    const a=new ReadingJournal(source),b=new ReadingJournal(target)
    a.interval(+date,2000)
    a.sample(200,date)
    a.flush()
    const old=exportReadingBackup(source)
    assert.deepEqual(Object.keys(old),['reading-day:2026-12-15'])
    b.interval(+date,4000)
    b.sample(300,date)
    b.flush()
    a.interval(+date,5000)
    a.sample(250,date)
    a.flush()
    const recent=exportReadingBackup(source)
    for(const records of [old,recent,recent,old])importReadingBackup(target,records,'revision',true)
    const day=summarize(b.snapshot(),date,'day')
    assert.equal(day.ms,11000)
    assert.equal(day.speed,250)
    const invalid={'reading-day:2026-02-30':recent['reading-day:2026-12-15']}
    assert.throws(()=>validateReadingBackup(invalid))
    for(const row of [[-1,0,0],[100,10000,1],[0,20,0],['0',0,0],[0,0,0,0]]){
        assert.throws(()=>validateReadingBackup({'reading-day:2026-02-28':{['a'.repeat(24)]:row}}))
    }
})
test('time zone change preserves civil dates and a DST transition changes the length of a day',()=>{
    const previous=process.env.TZ
    try{
        process.env.TZ='America/New_York'
        const journal=new ReadingJournal(new Storage())
        const start=+new Date('2026-03-08T00:00:00')
        journal.interval(start,86400000)
        journal.flush()
        process.env.TZ='Asia/Tokyo'
        const days=journal.snapshot()
        assert.equal(days.get('2026-03-08').ms,23*3600000)
        assert.equal(days.get('2026-03-09').ms,3600000)
    }finally{
        if(previous==null)delete process.env.TZ
        else process.env.TZ=previous
    }
})

test('one daily goal counts time from both books and starts over at midnight',()=>{
    const storage=new Storage()
    const first=new ReadingJournal(storage)
    assert.equal(first.goal,0)
    assert.equal(goalProgress(300000,first.goal),null)
    first.goal=25
    const clock=new ActiveReadingTime(9000000,first)
    const start=+new Date('2026-12-15T23:35:00')
    clock.update(0,true,false,start)
    for(let i=1;i<=10;i++)clock.update(i*60000,true,true,start+i*60000)
    first.flush()
    const second=new ReadingJournal(storage)
    assert.equal(second.goal,25)
    const progress=date=>goalProgress(second.day(date).ms,second.goal)
    assert.deepEqual(progress('2026-12-15'),{minutes:10,fraction:.4,complete:false})
    const other=new ActiveReadingTime(0,second)
    for(let i=10;i<=26;i++)other.update(i*60000,true,true,start+i*60000)
    second.flush()
    assert.deepEqual(progress('2026-12-15'),{minutes:25,fraction:1,complete:true})
    assert.deepEqual(progress('2026-12-16'),{minutes:1,fraction:.04,complete:false})
    second.goal=15
    assert.deepEqual(progress('2026-12-15'),{minutes:25,fraction:1,complete:true})
    assert.equal(goalProgress(899999,15).complete,false)
    second.goal=0
    assert.equal(first.goal,0)
    assert.equal(second.day('2026-12-15').ms,1500000)
})
test('goal settings validate whole minutes, support disabling and survive backup',()=>{
    const storage=new Storage(),journal=new ReadingJournal(storage)
    for(const n of [-1,0.5,NaN,1441,'15',null]){
        assert.throws(()=>{journal.goal=n})
        assert.throws(()=>validateReadingBackup({[goalKey]:n}))
    }
    for(const n of [1,37,1440,0]){
        journal.goal=n
        const destination=new Storage()
        importReadingBackup(destination,exportReadingBackup(storage),'revision')
        assert.equal(new ReadingJournal(destination).goal,n)
        importReadingBackup(destination,{[goalKey]:99},'next',true)
        assert.equal(new ReadingJournal(destination).goal,n)
    }
})

test('annual cards include only totals per year, no titles, future data or inactive days',()=>{
    const days=new Map([
        ['2024-12-31',{ms:70000,title:'private'}],
        ['2025-01-01',{ms:30000}],
        ['2025-06-02',{ms:0}],
        ['2025-12-30',{ms:40000,count:6}],
        ['2025-12-31',{ms:999}],
    ])
    assert.deepEqual(annualReading(days,local('2025-12-30')),{
        2024:{ms:70000,days:1},2025:{ms:70000,days:2}
    })
    assert.deepEqual(annualReading(new Map()),{})
})

test('legacy totals include a moved book only once, without double counting calendar time',()=>{
    const s=new Storage()
    for(const [id,digest,ms] of [['a','f',90000],['b','f',100000],['c','e',80000]]){
        const book='position:'+id.repeat(8)+'-0000-0000-0000-000000000000'
        s.setItem('elapsed:'+book,ms)
        s.setItem('reading-content:'+book,digest.repeat(64))
    }
    s.setItem('reading-day:2026-12-15',JSON.stringify({['a'.repeat(24)]:[60000,0,0]}))
    const first={2026:{days:1,ms:180000,incomplete:true}}
    assert.deepEqual(readingYears(s,local('2026-12-16')),first)
    assert.deepEqual(readingYears(s,local('2026-12-16')),first)
    s.setItem('reading-day:2027-01-03',JSON.stringify({['a'.repeat(24)]:[46000,0,0]}))
    assert.deepEqual(readingYears(s,local('2027-02-01')),{...first,2027:{days:1,ms:46000}})
})
