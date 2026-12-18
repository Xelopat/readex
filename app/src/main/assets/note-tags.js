// Stored independently of note text. A multi-word tag is one label.
export const tagKey=value=>value.trim().replace(/\s+/gu,' ').normalize('NFC').toLowerCase().replaceAll('ё','е')
export function tagsOf(labels){
    const unique=new Map()
    for(const value of Array.isArray(labels)?labels:[]){
        if(typeof value!=='string')continue
        const tag=value.replace(/^[\s#]+/u,'').trim().replace(/\s+/gu,' ').normalize('NFC')
        if(tag&&!unique.has(tagKey(tag)))unique.set(tagKey(tag),tag)
    }
    return [...unique.values()]
}
export const parseTags=text=>tagsOf(text.split(/[,;#\n]+/u))
export const tagged=(entry,key)=>!key||tagsOf(entry.tags).some(name=>tagKey(name)===key)
export const tagText=tags=>tagsOf(tags).map(name=>'#'+name).join('  ')
export function collectTags(entries){
    const tags=new Map()
    for(const item of entries){
        for(const label of tagsOf(item.tags)){
            const key=tagKey(label)
            if(!tags.has(key))tags.set(key,{key,label,count:0})
            tags.get(key).count++
        }
    }
    return [...tags.values()].sort((a,b)=>b.count-a.count||a.label.localeCompare(b.label))
}
