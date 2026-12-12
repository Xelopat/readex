const styledDocuments=new WeakSet()
export const bookmarkColors=Object.freeze({
    yellow:'#e8a226',green:'#56a65d',blue:'#49a6d3',pink:'#dc7195',purple:'#a584de',
})
export const defaultBookmarkColor='yellow'
export const bookmarkColor=value=>typeof value==='string'&&Object.hasOwn(bookmarkColors,value)?value:defaultBookmarkColor
const highlightName=color=>'readex-quotes-'+color

export function paintQuoteHighlights(doc,index,bookmarks,resolveCFI){
    const view=doc?.defaultView,registry=view?.CSS?.highlights
    if(!view?.Highlight||!registry||!Number.isInteger(index))return
    const groups=new Map()
    for(const bookmark of bookmarks){
        if(bookmark.unlocated||!bookmark.quote||bookmark.position.index!==index)continue
        try{
            const target=resolveCFI(bookmark.highlightCfi||bookmark.position.cfi)
            if(target?.index!==index)continue
            const range=target.anchor?.(doc)
            if(!(range instanceof view.Range))continue
            if(range.collapsed&&!bookmark.highlightCfi){
                const node=range.startContainer,start=range.startOffset
                if(node.nodeType===3&&node.data.startsWith(bookmark.quote,start))
                    range.setEnd(node,start+bookmark.quote.length)
            }
            if(!range.collapsed){
                const color=bookmarkColor(bookmark.color)
                if(!groups.has(color))groups.set(color,[])
                groups.get(color).push(range)
            }
        }catch{}
    }
    if(groups.size&&!styledDocuments.has(doc)){
        const style=doc.createElement('style')
        style.textContent=Object.entries(bookmarkColors).map(([color,value])=>
            '::highlight('+highlightName(color)+'){background-color:'+value+'57!important}').join('\n')
        const host=doc.head||doc.documentElement
        host.append(style)
        styledDocuments.add(doc)
    }
    for(const color of Object.keys(bookmarkColors)){
        const ranges=groups.get(color)
        if(ranges)registry.set(highlightName(color),new view.Highlight(...ranges))
        else registry.delete(highlightName(color))
    }
}
