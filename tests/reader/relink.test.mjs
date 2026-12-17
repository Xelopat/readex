import assert from 'node:assert/strict'
import test from 'node:test'
import {linkReadingContent,readBinding,relinkReading,prepareMetadataEdit} from '../../app/src/main/assets/reading-backup.js'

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

test('verified metadata edits preserve the position, elapsed time and notes through multiple saves',()=>{
    for(const entry of ['','book.fb2']){
        const key=oldKey+(entry?':'+entry:'')
        const storage=new Storage()
        linkReadingContent(storage,key,oldHash)
        write(storage,key,anchor)
        write(storage,'bookmarks:'+key,[note])
        write(storage,'elapsed:'+key,2300)
        const last='c'.repeat(64)
        assert.ok(prepareMetadataEdit(storage,oldId,entry,oldHash,newHash))
        assert.ok(prepareMetadataEdit(storage,oldId,entry,newHash,last))
        linkReadingContent(storage,key,last)
        assert.deepEqual(read(storage,key),anchor)
        assert.deepEqual(read(storage,'bookmarks:'+key),[note])
        assert.equal(read(storage,'elapsed:'+key),2300)
        assert.equal(storage.getItem('reading-source:'+oldHash),null)
        assert.equal(storage.getItem('metadata-change:'+key),null)
    }
})

test('an aborted metadata save never authorizes an unrelated file at the same path',()=>{
    const storage=new Storage()
    linkReadingContent(storage,oldKey,oldHash)
    write(storage,oldKey,anchor)
    prepareMetadataEdit(storage,oldId,'',oldHash,newHash)
    linkReadingContent(storage,oldKey,'d'.repeat(64))
    assert.equal(storage.getItem(oldKey),null)
})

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
import {transferSources,readLibraryNotes,exportReadingBackup,importReadingBackup} from '../../app/src/main/assets/reading-backup.js'
class BrowserStorage extends Storage {
    get length(){return this.size}
    key(index){return [...this.keys()][index]}
}

test('relink, scanning a third URI and reimport keep two independent notes, full text and elapsed time',()=>{
    const storage=new BrowserStorage()
    const other='position:11111111-2222-3333-4444-777777777777'
    linkReadingContent(storage,oldKey,oldHash)
    const quote='Текст '.repeat(60)+'📚 конец'
    write(storage,'bookmarks:'+oldKey,[{...note,quote,noteId:'first'},{...note,quote,noteId:'second'}])
    write(storage,'elapsed:'+oldKey,63000)
    const notes=()=>Object.values(readLibraryNotes(storage)).flat()
    relinkReading(storage,oldId,newId,'',oldHash,true,'revision1')
    assert.equal(notes().length,2)
    linkReadingContent(storage,other,oldHash)
    assert.equal(notes().length,2)
    assert.equal(notes()[0].quote,quote)
    const backup=exportReadingBackup(storage)
    assert.equal(backup['elapsed:'+other],63000)
    write(storage,'elapsed:'+other,92000)
    importReadingBackup(storage,backup,'revision2')
    importReadingBackup(storage,backup,'revision3')
    assert.equal(notes().length,2)
    assert.equal(read(storage,'elapsed:'+other),92000)
    write(storage,'bookmarks:'+other,[])
    linkReadingContent(storage,oldKey,oldHash)
    assert.equal(notes().length,0)
})

test('legacy mirrors collapse by digest and anchor, without merging editions or ZIP members',()=>{
    const storage=new BrowserStorage()
    for(const key of [oldKey,newKey,oldKey+':separate.fb2']){
        storage.setItem('reading-content:'+key,oldHash)
        write(storage,'bookmarks:'+key,[{...note,page:key===newKey?37:12}])
    }
    const notes=()=>Object.values(readLibraryNotes(storage)).flat()
    assert.equal(notes().length,2)
    storage.setItem('reading-content:'+newKey,newHash)
    assert.equal(notes().length,3)
})

test('portable backup resolves a renamed book only through a verified content binding',()=>{
    const storage=new BrowserStorage()
    linkReadingContent(storage,oldKey,oldHash)
    relinkReading(storage,oldId,newId,'',oldHash,true,'revision')
    assert.deepEqual(transferSources(storage),{[oldHash]:newKey})
    storage.setItem('reading-content:'+newKey,newHash)
    assert.deepEqual(transferSources(storage),{})
})

test('storage exhaustion keeps the original notes intact',()=>{
    const store=new BrowserStorage()
    linkReadingContent(store,oldKey,oldHash)
    write(store,'bookmarks:'+oldKey,[note])
    const original=store.setItem.bind(store)
    store.setItem=(key,value)=>{
        if(key==='reading-content:'+newKey)throw Error('quota')
        original(key,value)
    }
    assert.throws(()=>linkReadingContent(store,newKey,oldHash),/quota/)
    assert.deepEqual(read(store,'bookmarks:'+oldKey),[note])
    assert.equal(store.has('bookmarks:'+newKey),false)
})


const verifiedCopies={[oldKey]:oldHash,[newKey]:oldHash}
const mirrored=entry=>({['bookmarks:'+oldKey]:[entry],['bookmarks:'+newKey]:[entry]})

test('verified ZIP copies restore once, including after update, deletion and reopening either URI',()=>{
    for(const existing of [null,oldKey,newKey]){
        const storage=new BrowserStorage()
        const quote={...note,noteId:'shared'}
        if(existing){
            linkReadingContent(storage,existing,oldHash)
            write(storage,'bookmarks:'+existing,[{...quote,note:'local'}])
        }
        for(const rev of ['first','again']){
            const count=importReadingBackup(storage,mirrored(quote),rev,true,verifiedCopies)
            const saved=Object.values(readLibraryNotes(storage)).flat()
            assert.equal(saved.length,1)
            assert.equal(saved[0].note,existing?'local':note.note)
            assert.equal(count,1)
            assert.equal(Object.keys(exportReadingBackup(storage)).filter(k=>k.startsWith('bookmarks:')).length,1)
        }
        linkReadingContent(storage,newKey,oldHash)
        write(storage,'bookmarks:'+newKey,[])
        linkReadingContent(storage,oldKey,oldHash)
        assert.deepEqual(readLibraryNotes(storage),{})
    }
})

test('restoring mirrors keeps independent notes, distinct editions, members and per-file positions',()=>{
    const storage=new BrowserStorage()
    const records=mirrored({...note,noteId:'A'})
    records['bookmarks:'+newKey].push({...note,noteId:'B'})
    records[oldKey]=anchor
    records[newKey]={index:0,offset:0}
    records['bookmarks:'+oldKey+':part.fb2']=[note]
    records['bookmarks:'+newKey+':other.fb2']=[note]
    assert.equal(importReadingBackup(storage,records,'r',false,verifiedCopies),4)
    assert.equal(Object.values(readLibraryNotes(storage)).flat().length,4)
    assert.deepEqual(read(storage,newKey),records[newKey])
    assert.deepEqual(read(storage,oldKey),anchor)
    const separate=new BrowserStorage()
    importReadingBackup(separate,mirrored(note),'r',false,{[oldKey]:oldHash,[newKey]:newHash})
    assert.equal(Object.values(readLibraryNotes(separate)).flat().length,2)
})

test('quota failure rolls back aliases, local notes and revision together',()=>{
    const storage=new BrowserStorage()
    write(storage,'bookmarks:'+newKey,[note])
    const before=[...storage]
    const set=storage.setItem.bind(storage)
    storage.setItem=(key,value)=>{if(value==='fail')throw Error('quota');set(key,value)}
    assert.throws(()=>importReadingBackup(storage,mirrored(note),'fail',true,verifiedCopies),/quota/)
    assert.deepEqual([...storage],before)
})

test('only an exact local match may take ownership from a third path',()=>{
    const storage=new BrowserStorage()
    const other='position:11111111-2222-3333-4444-777777777777'
    linkReadingContent(storage,other,oldHash)
    write(storage,'bookmarks:'+other,[{...note,noteId:'local'}])
    importReadingBackup(storage,mirrored({...note,noteId:'backup'}),'r',true,verifiedCopies)
    assert.equal(storage.getItem('bookmarks:'+other),null)
    assert.deepEqual(read(storage,'bookmarks:'+oldKey).map(n=>n.noteId).sort(),['backup','local'])
    assert.equal(storage.getItem('reading-source:'+oldHash),oldKey)
    const before=[...storage]
    assert.throws(()=>importReadingBackup(storage,mirrored(note),'r2',false,
        {...verifiedCopies,[newKey]:newHash}),/destination changed/)
    assert.deepEqual([...storage],before)
})

test('legacy records cannot assert their own content bindings',()=>{
    const storage=new BrowserStorage()
    assert.throws(()=>importReadingBackup(storage,{...mirrored(note),
        ['reading-content:'+oldKey]:oldHash},'ignored'),/Invalid reading record/)
    assert.equal(storage.length,0)
    importReadingBackup(storage,mirrored(note),'legacy')
    assert.equal(Object.values(readLibraryNotes(storage)).flat().length,2)
    assert.deepEqual(transferSources(storage),{})
})
