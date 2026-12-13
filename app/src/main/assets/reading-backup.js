// The reader keeps these records in the shared WebView origin.
export const readingBackupRevision='reading-backup-revision'
const positionKey=/^(position:|bookmarks:position:)[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}(?::[\s\S]+)?$/
const archiveKey=/^archive-entry:[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/
const object=value=>value!==null&&typeof value==='object'&&!Array.isArray(value)
const position=value=>object(value)&&Number.isSafeInteger(value.index)&&value.index>=0&&
    Number.isFinite(value.offset)&&(!('cfi' in value)||typeof value.cfi==='string'||value.cfi===null)&&
    ['anchorInset','scrollHeight','scrollY'].every(key=>value[key]==null||Number.isFinite(value[key]))&&
    (value.scrollLayout==null||typeof value.scrollLayout==='string')&&
    (value.layout==null||value.layout==='pages'||value.layout==='scroll')
const bookmark=value=>object(value)&&position(value.position)&&
    ['note','quote','highlightCfi','color','bookTitle','bookAuthor'].every(key=>value[key]==null||typeof value[key]==='string')&&
    (value.page==null||(Number.isSafeInteger(value.page)&&value.page>0))

function isReadingKey(key){return positionKey.test(key)||archiveKey.test(key)}
function valid(key,value){
    if(archiveKey.test(key))return typeof value==='string'&&value.length>0
    if(!positionKey.test(key))return false
    return key.startsWith('bookmarks:')?Array.isArray(value)&&value.every(bookmark):position(value)
}

export function linkReadingContent(storage,key,digest){
    if(!/^position:/.test(key)||!positionKey.test(key)||!/^[a-f0-9]{64}$/.test(digest))return
    const binding='reading-content:'+key
    const previousDigest=storage.getItem(binding)
    if(previousDigest&&previousDigest!==digest){
        const detached='position:'+previousDigest.replace(/^(.{8})(.{4})(.{4})(.{4})(.{12}).*$/,'$1-$2-$3-$4-$5')
        for(const prefix of ['', 'bookmarks:']){
            const value=storage.getItem(prefix+key)
            if(value!==null)storage.setItem(prefix+detached,value)
        }
        storage.setItem('reading-source:'+previousDigest,detached)
        storage.removeItem(key)
        storage.removeItem('bookmarks:'+key)
    }
    const source=storage.getItem('reading-source:'+digest)
    if(source&&source!==key&&positionKey.test(source)){
        for(const prefix of ['', 'bookmarks:']){
            const value=storage.getItem(prefix+source)
            if(value!==null&&storage.getItem(prefix+key)===null)storage.setItem(prefix+key,value)
        }
    }
    storage.setItem(binding,digest)
    storage.setItem('reading-source:'+digest,key)
}

export function readBinding(storage,id){
    const entry=storage.getItem('archive-entry:'+id)??''
    const key='position:'+id+(entry?':'+entry:'')
    return {entry,digest:storage.getItem('reading-content:'+key)??''}
}

export function relinkReading(storage,previous,replacement,entry,digest,exact,revision){
    const suffix=entry?':'+entry:''
    const from='position:'+previous+suffix
    const to='position:'+replacement+suffix
    if(!positionKey.test(from)||!positionKey.test(to)||digest&&!/^[a-f0-9]{64}$/.test(digest))
        throw new Error('Invalid reading binding')
    const bookmarks='bookmarks:'
    const binding='reading-content:'+to
    const targetDigest=storage.getItem(binding)
    const different=!!(digest&&targetDigest&&targetDigest!==digest)
    const read=key=>JSON.parse(storage.getItem(key))
    const previousPosition=read(from)
    const previousNotes=read(bookmarks+from)??[]
    const linked=digest?storage.getItem('reading-source:'+digest):null
    const alternate=linked&&linked!==to&&positionKey.test(linked)?linked:null
    const targetPosition=(different?null:read(to))??(alternate?read(alternate):null)
    const currentNotes=(different?null:read(bookmarks+to))??(alternate?read(bookmarks+alternate):null)??[]
    const changes=new Map([[readingBackupRevision,revision]])
    if(different){
        const detached='position:'+targetDigest.replace(/^(.{8})(.{4})(.{4})(.{4})(.{12}).*$/,'$1-$2-$3-$4-$5')
        for(const prefix of ['',bookmarks]){
            const value=storage.getItem(prefix+to)
            if(value!==null)changes.set(prefix+detached,value)
            changes.set(prefix+to,null)
        }
        changes.set('reading-source:'+targetDigest,detached)
    }
    const resume=exact&&position(previousPosition)?previousPosition:targetPosition
    if(position(resume))changes.set(to,JSON.stringify(resume))
    const notes=exact?previousNotes:previousNotes.filter(note=>note.quote?.trim()||note.note?.trim()).map(note=>{
        const {page,highlightCfi,...copy}=note
        return {...copy,position:{index:0,offset:0},
            transferId:note.transferId??JSON.stringify(['relink',from,note]),
            unlocated:note.quote?.trim()?'search':'missing'}
    })
    if(notes.length||currentNotes.length)changes.set(bookmarks+to,JSON.stringify(mergeBookmarks(notes,currentNotes,false)))
    if(entry)changes.set('archive-entry:'+replacement,entry)
    if(digest){
        changes.set(binding,digest)
        changes.set('reading-source:'+digest,to)
    }
    writeChanges(storage,changes)
}

export function exportReadingBackup(storage){
    const records={}
    for(let i=0;i<storage.length;i++){
        const key=storage.key(i)
        if(!isReadingKey(key))continue
        const value=JSON.parse(storage.getItem(key))
        if(!valid(key,value))throw new Error('Invalid reading record')
        records[key]=value
    }
    return records
}

export function readLibraryNotes(storage){
    const records={}
    for(let i=0;i<storage.length;i++){
        const key=storage.key(i)
        if(!key?.startsWith('bookmarks:position:')||!positionKey.test(key))continue
        try{
            const values=JSON.parse(storage.getItem(key))
            if(!Array.isArray(values))continue
            const notes=values.filter(value=>bookmark(value)&&(value.note?.trim()||value.quote?.trim()))
            if(notes.length)records[key]=notes
        }catch{}
    }
    return records
}

function mergeBookmarks(incoming,existing,preferLocal){
    const signature=bookmark=>bookmark.transferId||JSON.stringify([bookmark.position.index,bookmark.position.offset,bookmark.position.cfi,
        bookmark.page,bookmark.note,bookmark.quote,bookmark.highlightCfi])
    const remaining=new Map()
    for(let i=incoming.length-1;i>=0;i--){
        const key=signature(incoming[i])
        if(!remaining.has(key))remaining.set(key,[])
        remaining.get(key).push(i)
    }
    const merged=[...incoming]
    for(const entry of existing){
        const index=remaining.get(signature(entry))?.pop()
        if(index==null)merged.push(entry)
        else{
            const current=preferLocal||entry.transferId?{...merged[index],...entry}:{...merged[index]}
            for(const field of ['color','bookTitle','bookAuthor'])
                if(current[field]==null&&entry[field]!=null)current[field]=entry[field]
            merged[index]=current
        }
    }
    return merged
}

export function validateReadingBackup(records){
    if(!object(records))throw new Error('Invalid reading backup')
    for(const [key,value] of Object.entries(records))
        if(!valid(key,value))throw new Error('Invalid reading record')
    return true
}

export function importReadingBackup(storage,records,revision,preferLocal=false){
    validateReadingBackup(records)
    const changes=new Map()
    for(const [key,value] of Object.entries(records)){
        const previous=storage.getItem(key)
        let current
        if(key.startsWith('bookmarks:')||preferLocal){
            try{current=JSON.parse(previous)}catch{}
        }
        let merged=value
        if(valid(key,current)){
            if(key.startsWith('bookmarks:'))merged=mergeBookmarks(value,current,preferLocal)
            else if(preferLocal)merged=current
        }
        const next=JSON.stringify(merged)
        if(previous!==next)changes.set(key,next)
    }
    changes.set(readingBackupRevision,revision)
    writeChanges(storage,changes)
}

function writeChanges(storage,changes){
    const previous=new Map()
    try{
        for(const [key,value] of changes){
            const old=storage.getItem(key)
            if(value===null)storage.removeItem(key)
            else storage.setItem(key,value)
            previous.set(key,old)
        }
    }catch(error){
        // Free the space occupied by new values before restoring the old ones.
        for(const key of previous.keys())storage.removeItem(key)
        for(const [key,value] of previous)if(value!==null)storage.setItem(key,value)
        throw error
    }
}
