const STORE='books'
const MAX_CHARS=8_000_000

function openCache(){
    return new Promise((resolve,reject)=>{
        const request=indexedDB.open('pochitay-prepared-fb2',1)
        request.onupgradeneeded=()=>request.result.createObjectStore(STORE)
        request.onsuccess=()=>resolve(request.result)
        request.onerror=()=>reject(request.error)
    })
}

async function transaction(mode,action){
    let db
    try{
        db=await openCache()
        return await new Promise((resolve,reject)=>{
            const tx=db.transaction(STORE,mode)
            const request=action(tx.objectStore(STORE))
            tx.oncomplete=()=>resolve(request.result)
            tx.onabort=()=>reject(tx.error)
        })
    }catch{
        // The source book remains available if storage is disabled or full.
        return null
    }finally{db?.close()}
}

export function readPreparedBook(key){
    return transaction('readonly',store=>store.get(key))
}

export function savePreparedBook(key,book){
    const size=book.sectionData.reduce((sum,section)=>sum+section.html.length,book.cover?.length??0)
    if(size>MAX_CHARS||!book.sectionData.length)return
    return transaction('readwrite',store=>{
        store.clear()
        return store.put(book,key)
    })
}
