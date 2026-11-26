const styledDocuments=new WeakSet()
const highlightName='readex-quotes'

export function paintQuoteHighlights(doc,index,bookmarks,resolveCFI){
    const view=doc?.defaultView,registry=view?.CSS?.highlights
    if(!view?.Highlight||!registry||!Number.isInteger(index))return
    const ranges=[]
    for(const bookmark of bookmarks){
        if(!bookmark.quote||bookmark.position.index!==index)continue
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
            if(!range.collapsed)ranges.push(range)
        }catch{}
    }
    if(!ranges.length){registry.delete(highlightName);return}
    if(!styledDocuments.has(doc)){
        const style=doc.createElement('style')
        style.textContent='::highlight(readex-quotes){background-color:rgba(232,162,38,.34)!important}'
        const host=doc.head||doc.documentElement
        host.append(style)
        styledDocuments.add(doc)
    }
    registry.set(highlightName,new view.Highlight(...ranges))
}
