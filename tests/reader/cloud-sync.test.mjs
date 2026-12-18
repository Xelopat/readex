import test from 'node:test'
import assert from 'node:assert/strict'
import {linkReadingContent,readingBackupRevision} from '../../app/src/main/assets/reading-backup.js'
import {sync,firstOpen} from '../../app/src/main/assets/cloud-sync.js'

class Storage extends Map {
    get length(){return this.size}
    key(i){return [...this.keys()][i]}
    getItem(k){return this.get(k)??null}
    setItem(k,v){this.set(k,String(v))}
    removeItem(k){this.delete(k)}
}
const digest='a'.repeat(64), a='1'.repeat(32),b='2'.repeat(32),c='3'.repeat(32)
const path='position:12345678-1234-1234-1234-123456789012'
const other=path.replace('12345678-','12345679-')
const place=n=>({index:n,offset:.12,progress:n,bookTitle:'Demo'})
const note=n=>({noteId:String(n),position:place(n),quote:'test',tags:['blue']})
const store=(key=path)=>{
    const s=new Storage()
    linkReadingContent(s,key,digest)
    return s
}
const read=(s,k=path)=>JSON.parse(s.getItem(k))
const write=(s,v,k=path)=>s.setItem(k,JSON.stringify(v))
const marks='bookmarks:'+path

test('same bytes across paths, no local identifiers, no repeated upload or reload',()=>{
    const s=store(),t=store(other)
    write(s,place(25));write(s,[note(1)],marks)
    s.setItem('settings','private')
    const A=sync(s,a,[],'1').upload
    assert.ok(!JSON.stringify(A).includes('12345678'))
    assert.ok(!JSON.stringify(A).includes('private'))
    const result=sync(t,b,[A],'2')
    assert.deepEqual(read(t,other),place(25))
    assert.deepEqual(read(t,'bookmarks:'+other),[note(1)])
    assert.equal(result.progress[other.slice(9)],25)
    assert.equal(sync(t,b,[A,result.upload],'3').upload,null)
    assert.equal(t.getItem(readingBackupRevision),'2')
    assert.equal(sync(s,a,[A,result.upload],'4').changed,false)
})
test('concurrent notes and a backwards position survive, tombstones do not resurrect',()=>{
    const s=store(),t=store()
    write(s,place(70));write(s,[note(1)],marks)
    const A=sync(s,a,[],'1').upload,B=sync(t,b,[A],'2').upload
    write(s,place(10));write(t,[note(2),note(1)],marks)
    const A2=sync(s,a,[A,B],'3').upload,B2=sync(t,b,[A,B],'4').upload
    const both=sync(s,a,[A2,B2],'5').upload
    assert.equal(read(s,marks).length,2)
    assert.equal(read(s).index,10)
    write(s,[note(2)],marks)
    const A3=sync(s,a,[both,B2],'6').upload
    const B3=sync(t,b,[A3,B2],'7').upload
    assert.deepEqual(read(t,marks),[note(2)])
    assert.equal(read(t).index,10)
    assert.equal(sync(t,b,[B3,A3,A],'8').changed,false)
})
test('edit against deletion and simultaneous progress remain untouched until individually decided',()=>{
    const s=store(),t=store()
    write(s,place(10));write(s,[note(1)],marks)
    const A=sync(s,a,[],'1').upload,B=sync(t,b,[A],'2').upload
    write(s,place(22));write(s,[],marks)
    write(t,place(33));write(t,[{...note(1),tags:['new']}],marks)
    const A2=sync(s,a,[A,B],'3').upload
    const saved=[...t]
    const {conflicts}=sync(t,b,[A2,B],'4')
    assert.equal(conflicts.length,2)
    assert.deepEqual([...t],saved)
    const choices=Object.fromEntries(conflicts.map(x=>[x.token,x.position?1:x.local]))
    const B2=sync(t,b,[A2,B],'5',JSON.stringify(choices)).upload
    assert.equal(read(t).index,22)
    sync(s,a,[A2,B2],'6')
    assert.deepEqual(read(s,marks)[0].tags,['new'])
})
test('book not opened yet only attaches on exact hash, disconnect keeps materialized notes',()=>{
    const s=store(),t=new Storage()
    write(s,place(21));write(s,[note(5)],marks)
    const doc=sync(s,a,[],'1').upload
    sync(t,b,[doc],'2')
    firstOpen(t,path,'b'.repeat(64))
    assert.equal(read(t),null)
    linkReadingContent(t,path,digest)
    firstOpen(t,path,digest)
    assert.equal(read(t).index,21)
    sync(t,'',[],'3')
    assert.equal(t.getItem('tapex-cloud-v1'),null)
    assert.equal(read(t,marks).length,1)
})
test('invalid input and local quota failure do not partially import',()=>{
    const s=store(),t=store()
    write(s,place(25));write(s,[note(2)],marks)
    const A=sync(s,a,[],'1').upload
    const invalid=structuredClone(A)
    invalid.books[digest].pos.value.index=-1
    const snapshot=[...t]
    assert.throws(()=>sync(t,c,[invalid],'2'))
    assert.deepEqual([...t],snapshot)
    t.setItem=(k,v)=>{if(k==='tapex-cloud-v1')throw Error('quota');t.set(k,v)}
    assert.throws(()=>sync(t,b,[A],'3'))
    assert.deepEqual([...t],snapshot)
})
test('reopening at the same text on a different screen does not rewind the cloud',()=>{
    const s=store(),t=store()
    write(s,{...place(24),cfi:'anchor',scrollHeight:4096})
    const A=sync(s,a,[],'1').upload,B=sync(t,b,[A],'2').upload
    write(s,place(31))
    write(t,{...place(24),cfi:'anchor',scrollHeight:5000,layout:'pages',progress:22})
    const next=sync(s,a,[A,B],'3').upload
    assert.ok(!sync(t,b,[next,B],'4').conflicts)
    assert.equal(read(t).index,31)
})
test('failed upload retries unchanged data even with an empty server',()=>{
    const s=store()
    write(s,place(11))
    const A=sync(s,a,[],'1').upload
    assert.deepEqual(sync(s,a,[],'2').upload,A)
})
