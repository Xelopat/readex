import {transferSources,validateReadingBackup,writeChanges,readingBackupRevision} from './reading-backup.js'

// A device only replaces its own document. Clocks are per item, so unrelated
// changes (including a position and a note on that page) never conflict.
const cache='tapex-cloud-v1'
const device=/^[a-f0-9]{32}$/
const hash=/^[a-f0-9]{64}$/
const sample='position:00000000-0000-0000-0000-000000000000'
const dict=x=>x!==null&&typeof x==='object'&&!Array.isArray(x)
const check=x=>{if(!x)throw Error('Invalid sync data')}
const stringify=JSON.stringify
const equal=(a,b)=>stringify(a)===stringify(b)
// A different page size, title or scroll layout is not a new reading position.
const samePlace=(a,b)=>!!a&&!!b&&a.index===b.index&&!!a.pdfText===!!b.pdfText&&
    (a.cfi&&b.cfi?a.cfi===b.cfi:a.offset===b.offset)&&
    (a.progress===100)===(b.progress===100)
const fields=(...objects)=>[...new Set(objects.flatMap(x=>Object.keys(x??{})))].sort()
const noteKey=n=>'n:'+(n.noteId||n.transferId||stringify([n.position.index,n.position.cfi||n.position.offset,n.quote,n.note,n.highlightCfi]))
const safeNote=n=>dict(n)&&['noteId','transferId'].every(k=>n[k]==null||typeof n[k]==='string')
function validate(doc){
    check(doc?.version===1&&device.test(doc.id)&&dict(doc.books))
    for(const [digest,items] of Object.entries(doc.books)){
        check(hash.test(digest)&&dict(items))
        for(const [key,row] of Object.entries(items)){
            check((key==='pos'||key.startsWith('n:'))&&dict(row)&&dict(row.clock)&&Object.keys(row.clock).length)
            for(const [id,n] of Object.entries(row.clock))
                check(device.test(id)&&Number.isSafeInteger(n)&&n>0&&n<1e12)
            if(key==='pos'){
                validateReadingBackup({[sample]:row.value})
                check(row.value.bookTitle==null||typeof row.value.bookTitle==='string')
                const p=row.value.progress
                check(p==null||Number.isInteger(p)&&p>=0&&p<=100)
            }else if(row.value!==null){
                check(safeNote(row.value)&&key===noteKey(row.value))
                validateReadingBackup({['bookmarks:'+sample]:[row.value]})
            }
        }
    }
    return doc
}
function localBook(storage,key){
    const read=k=>JSON.parse(storage.getItem(k))
    const pos=read(key), notes=read('bookmarks:'+key)??[]
    const items={}
    if(pos!=null){
        validateReadingBackup({[key]:pos})
        items.pos=pos
    }
    validateReadingBackup({['bookmarks:'+key]:notes})
    for(const n of notes){
        check(safeNote(n))
        const id=noteKey(n)
        check(!Object.hasOwn(items,id))
        items[id]=n
    }
    return items
}
function covers(a,b){
    return Object.entries(b).every(([d,n])=>(a[d]??0)>=n)
}
function combine(rows){
    const clock={}
    for(const row of rows)for(const [d,n] of Object.entries(row.clock))clock[d]=Math.max(clock[d]??0,n)
    return clock
}
function update(value,rows,id){
    const clock=combine(rows)
    clock[id]=(clock[id]??0)+1
    return {clock,value}
}
function mergeItem(local,remote,id,choices,conflicts,digest,name){
    let rows=local?[local,...remote]:remote
    rows=rows.filter((a,i)=>!rows.some((b,j)=>i!==j&&covers(b.clock,a.clock)&&
        (!covers(a.clock,b.clock)||j<i&&equal(a.value,b.value))))
    if(rows.every(r=>equal(r.value,rows[0].value)))return {clock:combine(rows),value:rows[0].value}
    if(name==='pos'&&rows.every(r=>samePlace(r.value,rows[0].value))){
        const value=rows.map(r=>r.value).sort((a,b)=>stringify(a)<stringify(b)?-1:1)[0]
        return {clock:combine(rows),value}
    }
    // The choice is valid only for the exact revisions shown to the reader.
    const token=stringify([digest,name,rows])
    const selected=choices[token]
    if(!Number.isInteger(selected)||!rows[selected]){
        conflicts.push({token,digest,position:name==='pos',values:rows.map(r=>r.value),local:rows.indexOf(local)})
        return null
    }
    return update(rows[selected].value,rows,id)
}
function stage(storage,key,items,changes){
    const notes=JSON.parse(storage.getItem('bookmarks:'+key))??[]
    // Keep local ordering. New entries go first.
    const known=new Set(notes.map(noteKey))
    const incoming=Object.entries(items).filter(([k,r])=>k!=='pos'&&r.value!==null&&!known.has(k)).map(([,r])=>r.value)
    const list=[...incoming,...notes.map(n=>items[noteKey(n)]?.value).filter(Boolean)]
    if(!equal(notes,list))changes.set('bookmarks:'+key,stringify(list))
    if(items.pos&&!samePlace(JSON.parse(storage.getItem(key)),items.pos.value))changes.set(key,stringify(items.pos.value))
}

// A downloaded position can arrive before the first local open. Only use it
// after the reader has hashed the actual bytes and established the binding.
export function firstOpen(storage,key,digest){
    if(storage.getItem(key)||storage.getItem('bookmarks:'+key))return
    const raw=storage.getItem(cache)
    if(!raw)return
    const items=JSON.parse(raw).books[digest]
    if(!items)return
    const changes=new Map()
    stage(storage,key,items,changes)
    writeChanges(storage,changes)
}

export function sync(storage,id,documents,revision,choice=''){
    if(!id){storage.removeItem(cache);return {cleared:true}}
    check(device.test(id)&&Array.isArray(documents))
    const previous=JSON.parse(storage.getItem(cache))
    const base=previous?.id===id?validate(previous).books:{}
    const sources=transferSources(storage)
    const peers=documents.map(validate).sort((a,b)=>a.id.localeCompare(b.id))
    const own=peers.find(d=>d.id===id)
    const books={}, changes=new Map(),progress={}
    const choices=choice?JSON.parse(choice):{}, conflicts=[]
    for(const digest of fields(sources,base,...peers.map(d=>d.books))){
        const key=sources[digest], before=base[digest]??{}
        const local=key?localBook(storage,key):{}
        const others=peers.map(d=>d.books[digest]).filter(Boolean)
        const book={}
        for(const name of fields(before,local,...others)){
            let current=before[name]
            if(key&&(name in local||current&&name!=='pos')){
                const value=local[name]??null
                if(!equal(value,current?.value)&&!(name==='pos'&&samePlace(value,current?.value)))
                    current=update(value,current?[current]:[],id)
            }
            const remote=others.map(b=>b[name]).filter(Boolean)
            const item=mergeItem(current,remote,id,choices,conflicts,digest,name)
            if(item)book[name]=item
        }
        if(!Object.keys(book).length)continue
        books[digest]=book
        if(key&&!conflicts.length){
            stage(storage,key,book,changes)
            if(changes.has(key)&&book.pos?.value.progress!=null)
                progress[key.slice(9,45)]=book.pos.value.progress
        }
    }
    if(conflicts.length)return {conflicts}
    const doc=validate({version:1,id,books})
    const data=stringify(doc)
    check(new TextEncoder().encode(data).length<=4*1024*1024)
    const changed=changes.size>0
    if(changed)changes.set(readingBackupRevision,revision)
    if(storage.getItem(cache)!==data)changes.set(cache,data)
    writeChanges(storage,changes)
    return {changed,progress,count:Object.keys(books).length,
        upload:!equal(doc,own)&&Object.keys(books).length?doc:null}
}
