import {mergeBookmarks,readingBackupRevision,validateReadingBackup,writeChanges} from './reading-backup.js'

// A backup can contain two independently edited versions of the same note.
// Retain the conflicting version as its own record, with a stable identity on retry.
function combine(incoming,existing){
    const id=n=>n.transferId||n.noteId
    const byId=new Map(existing.filter(id).map(n=>[id(n),n]))
    return mergeBookmarks(incoming.map(n=>{
        const old=byId.get(id(n))
        if(!old||((old.note??'')===(n.note??'')&&(old.quote??'')===(n.quote??'')))return n
        const variant=JSON.stringify(['variant',id(n),n.note,n.quote])
        return {...n,noteId:variant,transferId:variant}
    }),existing,true)
}

// The destination is always first. Preview holds only a snapshot, never a partial import.
export async function planEdition(storage,files,locate){
    const snapshot=new Map()
    const get=key=>{
        if(!snapshot.has(key))snapshot.set(key,storage.getItem(key))
        return snapshot.get(key)
    }
    const read=key=>{
        const raw=get(key)
        if(raw===null)return null
        const value=JSON.parse(raw)
        validateReadingBackup({[key]:value})
        return value
    }
    const exact=files.every(file=>file.hash===files[0].hash)
    if(files.length<2||new Set(files.map(f=>f.id)).size!==files.length||!exact&&files.length!==2)
        throw Error('Invalid selection')
    get(readingBackupRevision)
    const keys=new Set()
    const books=files.map(({id,hash,title,author})=>{
        const key='position:'+id
        if(!/^[a-f0-9]{64}$/.test(hash))throw Error('Invalid digest')
        validateReadingBackup({[key]:{index:0,offset:0}})
        const bound=get('reading-content:'+key)
        if(bound&&bound!==hash&&get('metadata-change:'+key)!==bound+':'+hash)
            throw Error('File changed since last open')
        keys.add(key)
        return {key,hash,bound,title,author,position:read(key),notes:read('bookmarks:'+key)??[],elapsed:read('elapsed:'+key)??0}
    })
    for(const book of books){
        const owner=get('reading-source:'+book.hash)
        if(!owner||keys.has(owner)||!/^position:[a-f0-9-]{36}$/.test(owner))continue
        const bound=get('reading-content:'+owner)
        if(bound&&bound!==book.hash)continue
        keys.add(owner)
        book.notes=combine(read('bookmarks:'+owner)??[],book.notes)
        book.elapsed=Math.max(book.elapsed,read('elapsed:'+owner)??0)
        book.position??=read(owner)
        book.owner=owner
    }
    const [target,source]=books
    let notes=target.notes,missed=0
    const positions=books.map(b=>b.position)
    if(exact){
        for(const book of books.slice(1))notes=combine(book.notes,notes)
    }else{
        const matches=await locate(source.position,source.notes)
        positions[1]=matches.position
        const incoming=[]
        for(const [i,note] of source.notes.entries()){
            const hit=matches.notes[i]
            const {page,highlightCfi,unlocated,...copy}=note
            const entry={...copy,bookTitle:target.title,bookAuthor:target.author,
                transferId:note.transferId??note.noteId??JSON.stringify(['edition',source.key,note])}
            if(hit){
                entry.position=hit
                if(note.quote)entry.highlightCfi=hit.cfi
            }else{
                missed++
                if(!note.note?.trim()&&!note.quote?.trim()&&!note.tags?.length)continue
                entry.position={index:0,offset:0}
                entry.unlocated='missing'
            }
            incoming.push(entry)
        }
        notes=combine(incoming,notes)
    }
    const preview={exact,missed,total:notes.length,books:books.map((b,i)=>({
        count:b.notes.length,position:!!positions[i],hadPosition:!!b.position,
        examples:b.notes.slice(0,3).map(n=>(n.note||n.quote||'').slice(0,88))
    }))}
    function commit(choice,revision){
        if(!Number.isInteger(choice)||choice<0||choice>=books.length||choice!==0&&!positions[choice])return false
        for(const [key,value] of snapshot)if(storage.getItem(key)!==value)return false
        const changes=new Map()
        for(const b of exact?books:[target]){
            if(b.bound&&b.bound!==b.hash&&get('reading-source:'+b.bound)===b.key)
                changes.set('reading-source:'+b.bound,null)
            changes.set('metadata-change:'+b.key,null)
            changes.set('reading-content:'+b.key,b.hash)
            if(b!==target)changes.set('bookmarks:'+b.key,null)
            if(b.owner)changes.set('bookmarks:'+b.owner,null)
        }
        if(positions[choice]){
            changes.set(target.key,JSON.stringify(positions[choice]))
            changes.set('return:'+target.key,null)
        }
        changes.set('reading-source:'+target.hash,target.key)
        if(notes.length)changes.set('bookmarks:'+target.key,JSON.stringify(notes))
        const elapsed=Math.max(...(exact?books:[target]).map(b=>b.elapsed))
        if(elapsed)changes.set('elapsed:'+target.key,String(elapsed))
        changes.set(readingBackupRevision,revision)
        writeChanges(storage,changes)
        return true
    }
    return {preview,commit}
}
