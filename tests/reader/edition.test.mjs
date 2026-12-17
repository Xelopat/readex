import test from 'node:test'
import assert from 'node:assert/strict'
import {planEdition} from '../../app/src/main/assets/edition.js'
import {linkReadingContent,prepareMetadataEdit} from '../../app/src/main/assets/reading-backup.js'

class Storage extends Map {
    getItem(k){return this.get(k)??null}
    setItem(k,v){this.set(k,String(v))}
    removeItem(k){this.delete(k)}
}
const files=[1,2,3].map(n=>({id:'aaaaaaaa-2222-3333-4444-55555555555'+n,hash:'a'.repeat(64),title:'Tom '+n,author:'Writer'}))
const [a,b,c]=files.map(f=>'position:'+f.id)
const pos={index:1,offset:.31,cfi:'origin'}
const other={index:5,offset:.66,cfi:'target'}
const note={position:pos,noteId:'x',note:'remember',quote:'line',highlightCfi:'old',page:54}
const store=(s,k,v)=>s.setItem(k,JSON.stringify(v))
const get=(s,k)=>JSON.parse(s.getItem(k))
const newEdition=[{...files[0],hash:'b'.repeat(64)},files[1]]
test('three identical copies, independent primary and resume choice, repeat does not multiply notes or time',async()=>{
    const s=new Storage()
    store(s,a,other);store(s,b,pos)
    store(s,'bookmarks:'+a,[note])
    store(s,'bookmarks:'+b,[note,{position:other,note:'new'}])
    store(s,'bookmarks:'+c,[{position:pos,page:3}])
    store(s,'elapsed:'+a,12000);store(s,'elapsed:'+c,19000)
    const snapshot=[...s]
    const plan=await planEdition(s,files)
    assert.equal(plan.preview.total,3)
    assert.deepEqual([...s],snapshot)
    assert.equal(plan.commit(2,'invalid'),false)
    assert.equal(plan.commit(1,'revision'),true)
    assert.deepEqual(get(s,a),pos)
    assert.equal(get(s,'elapsed:'+a),19000)
    assert.equal(get(s,'bookmarks:'+a).length,3)
    assert.equal(get(s,'bookmarks:'+b),null)
    assert.equal((await planEdition(s,files)).commit(0,'again'),true)
    assert.equal(get(s,'bookmarks:'+a).length,3)
})
test('new edition takes only confirmed matches, preserves both originals and unlocated text',async()=>{
    const s=new Storage()
    store(s,b,pos)
    const notes=[note,{position:pos,quote:'ambiguous',page:12},{position:pos,page:12}]
    store(s,'bookmarks:'+b,notes)
    const locate=async()=>({position:other,notes:[other,null,null]})
    for(const revision of ['first','second']){
        const plan=await planEdition(s,newEdition,locate)
        assert.equal(plan.preview.missed,2)
        assert.equal(plan.commit(1,revision),true)
        const result=get(s,'bookmarks:'+a)
        assert.equal(result.length,2)
        assert.equal(result[0].highlightCfi,other.cfi)
        assert.equal(result[1].unlocated,'missing')
        assert.equal(result[1].page,undefined)
        assert.deepEqual(get(s,a),other)
        assert.deepEqual(get(s,'bookmarks:'+b),notes)
        assert.deepEqual(get(s,b),pos)
    }
})
test('no passage match keeps existing position, stale preview and mismatched digest are rejected',async()=>{
    const s=new Storage()
    store(s,a,other);store(s,b,pos)
    const locate=async()=>({position:null,notes:[]})
    const plan=await planEdition(s,newEdition,locate)
    assert.equal(plan.commit(1,'bad'),false)
    assert.ok(plan.commit(0,'ok'))
    assert.deepEqual(get(s,a),other)
    const second=await planEdition(s,newEdition,locate)
    store(s,'bookmarks:'+b,[note])
    assert.equal(second.commit(0,'stale'),false)
    await assert.rejects(planEdition(s,files))
})
test('prior metadata save is accepted only for its intended new digest',async()=>{
    const s=new Storage()
    linkReadingContent(s,a,'c'.repeat(64))
    store(s,'bookmarks:'+a,[note])
    prepareMetadataEdit(s,files[0].id,'','c'.repeat(64),files[0].hash)
    assert.ok((await planEdition(s,files)).commit(0,'verified'))
    assert.equal(get(s,'bookmarks:'+a).length,1)
    assert.equal(s.getItem('reading-source:'+'c'.repeat(64)),null)
})
test('conflicting edits to a shared note survive and remain distinct on retry',async()=>{
    const s=new Storage()
    store(s,'bookmarks:'+a,[note])
    for(let i=0;i<2;i++){
        store(s,'bookmarks:'+b,[{...note,note:'different'}])
        assert.ok((await planEdition(s,files)).commit(0,String(i)))
        const notes=get(s,'bookmarks:'+a)
        assert.deepEqual(notes.map(n=>n.note).sort(),['different','remember'])
        assert.notEqual(notes[0].noteId,notes[1].noteId)
    }
})
test('storage quota failure rolls the entire merge back',async()=>{
    const s=new Storage()
    store(s,b,pos);store(s,'bookmarks:'+b,[note])
    const plan=await planEdition(s,files)
    const before=new Map(s)
    s.setItem=(key,value)=>{
        if(key==='reading-backup-revision')throw Error('quota')
        s.set(key,String(value))
    }
    assert.throws(()=>plan.commit(1,'revision'))
    assert.deepEqual(new Map(s),before)
})
