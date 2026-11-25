const imageType=name=>({jpg:'jpeg',jpeg:'jpeg',png:'png',webp:'webp',gif:'gif',avif:'avif',bmp:'bmp'}[name.split('.').pop().toLowerCase()])
const byName=new Intl.Collator(undefined,{numeric:true}).compare

export async function imageBook(file,type,entry) {
    if(type==='pdf'){
        const query=entry?'?entry='+encodeURIComponent(entry):''
        const response=await fetch('/pdf/meta'+query)
        if(!response.ok)throw Error('Не удалось открыть PDF. Возможно, он защищён паролем или повреждён.')
        const {count,ratio}=await response.json()
        return {count,ratio,load:index=>'/pdf/page/'+index+query}
    }
    if(type==='djvu'||type==='djv'){
        const {default:DjVuDocument}=await import('./vendor/djvu/DjVuDocument.js')
        const doc=new DjVuDocument(await file.arrayBuffer())
        return {count:doc.getPagesQuantity(),ratio:1.42,load:async index=>{
            const page=await doc.getPage(index+1), data=page.getImageData()
            const canvas=document.createElement('canvas');canvas.width=data.width;canvas.height=data.height
            canvas.getContext('2d').putImageData(data,0,0)
            return URL.createObjectURL(await new Promise((ok,fail)=>canvas.toBlob(blob=>blob?ok(blob):fail(Error('Не удалось прочитать страницу')))))
        }}
    }
    if(type==='cbz'){
        const {ZipReader,BlobReader,BlobWriter,configure}=await import('./vendor/fol/vendor/zip.js')
        configure({useWebWorkers:false})
        const reader=new ZipReader(new BlobReader(file))
        const entries=(await reader.getEntries()).filter(e=>!e.directory&&imageType(e.filename)).sort((a,b)=>byName(a.filename,b.filename))
        return {count:entries.length,ratio:1.45,load:async index=>URL.createObjectURL(await entries[index].getData(new BlobWriter('image/'+imageType(entries[index].filename))))}
    }
    if(type==='cbr'){
        const entries=await readRar(file)
        const images=entries.filter(e=>imageType(e.name)).sort((a,b)=>byName(a.name,b.name))
        return {count:images.length,ratio:1.45,load:async index=>URL.createObjectURL(await images[index].load())}
    }
    throw Error('Неизвестный формат страниц')
}

export async function readRar(file){
        const bytes=await file.arrayBuffer()
        if(new Uint8Array(bytes)[6]===1)throw Error('Архивы RAR5 пока не поддерживаются.')
        const worker=new Worker('./rar-worker.js',{type:'module'}), channel=new MessageChannel(), entries=[]
        const done=new Promise((resolve,reject)=>{
            const timeout=setTimeout(()=>reject(Error('Архив CBR не распакован')),30000)
            const finish=(callback,value)=>{clearTimeout(timeout);callback(value)}
            worker.onerror=()=>finish(reject,Error('Повреждённый или неподдерживаемый архив CBR'))
            channel.port1.onmessage=({data})=>{
                if(data.type==='finish')finish(resolve)
                if(data.type==='error')finish(reject,Error('Не удалось распаковать CBR'))
                if(data.type==='extract'){
                    const {filename,fileData}=data.unarchivedFile
                    const image=imageType(filename),blob=new File([fileData],filename,{type:image?'image/'+image:''})
                    entries.push({name:filename,load:()=>blob})
                }
            }
        })
        worker.postMessage(channel.port2,[channel.port2])
        channel.port1.postMessage({file:bytes},[bytes])
        try{await done}finally{worker.terminate();channel.port1.close()}
        return entries
}
