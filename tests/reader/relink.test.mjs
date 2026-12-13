import assert from 'node:assert/strict'
import test from 'node:test'
import {linkReadingContent,readBinding,relinkReading} from '../../app/src/main/assets/reading-backup.js'

const oldId='11111111-2222-3333-4444-555555555555'
const newId='11111111-2222-3333-4444-666666666666'
const oldKey='position:'+oldId
const newKey='position:'+newId
const oldHash='a'.repeat(64)
const newHash='b'.repeat(64)
const anchor={index:2,offset:0.4,cfi:'epubcfi(/6/6!/4/2/1:8)'}
const note={position:anchor,quote:'A quoted passage',note:'Keep this',color:'blue',page:12,highlightCfi:anchor.cfi}
const bookmark={position:anchor,page:12}
const write=(storage,key,value)=>storage.setItem(key,JSON.stringify(value))
const read=(storage,key)=>JSON.parse(storage.getItem(key))

class Storage extends Map {
    getItem(key){return this.get(key)??null}
    setItem(key,value){this.set(key,String(value))}
    removeItem(key){this.delete(key)}
}

test('a renamed file resumes the original anchor and merges annotations without duplicates',()=>{
    const storage=new Storage()
    linkReadingContent(storage,oldKey,oldHash)
    write(storage,oldKey,anchor)
    write(storage,'bookmarks:'+oldKey,[note,bookmark])
    write(storage,'bookmarks:'+newKey,[{...note,note:'Already on destination'}])
    assert.deepEqual(readBinding(storage,oldId),{entry:'',digest:oldHash})
    for(let i=0;i<2;i++)relinkReading(storage,oldId,newId,'',oldHash,true,'revision')
    assert.deepEqual(read(storage,newKey),anchor)
    assert.equal(read(storage,'bookmarks:'+newKey).length,3)
    assert.deepEqual(readBinding(storage,newId),{entry:'',digest:oldHash})
})

test('an archive resumes the previously selected entry and leaves other entries alone',()=>{
    const storage=new Storage()
    const entry='folder/Part 2.fb2'
    storage.setItem('archive-entry:'+oldId,entry)
    linkReadingContent(storage,oldKey+':'+entry,oldHash)
    write(storage,oldKey+':'+entry,anchor)
    write(storage,oldKey+':Part 1.fb2',{index:1,offset:0})
    relinkReading(storage,oldId,newId,entry,oldHash,true,'revision')
    assert.deepEqual(readBinding(storage,newId),{entry,digest:oldHash})
    assert.deepEqual(read(storage,newKey+':'+entry),anchor)
    assert.equal(read(storage,newKey+':Part 1.fb2'),null)
})

test('an edition replaced at the same path keeps note text and archives the old anchors',()=>{
    const storage=new Storage()
    linkReadingContent(storage,oldKey,oldHash)
    write(storage,oldKey,anchor)
    write(storage,'bookmarks:'+oldKey,[note,bookmark])
    relinkReading(storage,oldId,oldId,'',newHash,false,'revision')
    assert.equal(read(storage,oldKey),null)
    const [transferred]=read(storage,'bookmarks:'+oldKey)
    assert.equal(transferred.unlocated,'search')
    assert.equal(transferred.note,note.note)
    assert.equal(transferred.highlightCfi,undefined)
    assert.equal(read(storage,'bookmarks:'+oldKey).length,1)
    const original=storage.getItem('reading-source:'+oldHash)
    assert.deepEqual(read(storage,original),anchor)
    assert.deepEqual(read(storage,'bookmarks:'+original),[note,bookmark])
})
