export class PageNumbers {
    constructor(sections, fixed) {
        this.counts = sections.map(section => section.linear === 'no' && !fixed ? 0 : fixed ? 1 : null)
    }
    update(index, count) {
        if (this.counts[index] !== 0 && Number.isInteger(count) && count > 0) this.counts[index] = count
    }
    prefix(index) {
        let sum = 0
        for (let i = 0; i < index; i++) {
            if (this.counts[i] == null) return null
            sum += this.counts[i]
        }
        return sum
    }
    get total() { return this.prefix(this.counts.length) }
    number(index, local) {
        const before = this.prefix(index)
        return before == null || !this.counts[index] ? null : before + Math.min(local, this.counts[index] - 1) + 1
    }
    locate(number) {
        if (!Number.isInteger(number) || number < 1) return null
        let left = number - 1
        for (const [index, count] of this.counts.entries()) {
            if (count == null) return null
            if (left < count) return { index, local: left, count }
            left -= count
        }
        return null
    }
}

const maxTextWidth = 780

export function configurePaginator(renderer, style, width, insets) {
    renderer.setAttribute('margin', insets.block+'px')
    renderer.setAttribute('gap', (100*insets.inline/Math.max(160,width))+'%')
    renderer.setAttribute('max-column-count', '1')
    renderer.setStyles(style)
}

const nextFrame = () => new Promise(resolve => requestAnimationFrame(resolve))
const timeout = (promise, ms) => {
    let timer
    return Promise.race([promise, new Promise((_, reject) => {
        timer = setTimeout(() => reject(new Error('Не удалось рассчитать страницу')), ms)
    })]).finally(() => clearTimeout(timer))
}

export async function measurePages({ numbers, mode, createBook, style, width, height, insets, prepare, changed, signal, chapterTargets=new Map() }) {
    const host = document.createElement('div')
    host.className = 'measurement'
    host.inert = true
    host.setAttribute('aria-hidden', 'true')
    const pageWidth=Math.min(maxTextWidth,width)
    Object.assign(host.style, { width: pageWidth + 'px', height: height + 'px' })
    document.body.append(host)
    let book, renderer, measuring = false
    try {
        book = await createBook()
        if (signal.aborted) return
        if (mode === 'pages') {
            await import('./vendor/fol/paginator.js')
            renderer = document.createElement('foliate-paginator')
            renderer.open(book)
            configurePaginator(renderer,style,pageWidth,insets)
            renderer.addEventListener('load',({detail})=>prepare(detail.doc))
            host.append(renderer)
        }
        for (const index of numbers.counts.keys()) {
            if (signal.aborted) break
            const targets = chapterTargets.get(index) ?? []
            const needsCount = numbers.counts[index] == null
            if (numbers.counts[index] === 0 || !needsCount && !targets.some(a => typeof a === 'function')) continue
            let count, sectionHeight, chapterPages
            if (renderer) {
                measuring = true
                await timeout(renderer.goTo({ index }), 8000)
                measuring = false
                if (signal.aborted) break
                const content = renderer.getContents()[0]
                if (content?.index !== index) throw Error('Раздел недоступен')
                await timeout(content.doc.fonts.ready, 1500).catch(() => {})
                await nextFrame()
                count = renderer.textPages
                chapterPages = measureChapterAnchors(targets, content.doc, anchor => renderer.pageForAnchor(anchor))
            } else {
                ({sectionHeight,chapterPages}=await measureScrollChapter(host, book.sections[index], style, width, height, prepare, targets))
                count = Math.max(1, Math.ceil(sectionHeight / height))
            }
            if (signal.aborted) break
            if (!count) throw Error('Пустой раздел')
            if (needsCount) numbers.update(index, count)
            changed(index, needsCount ? sectionHeight : undefined, chapterPages)
        }
    } finally {
        host.remove()
        if (!measuring) renderer?.destroy()
        book?.destroy?.()
    }
}

function measureChapterAnchors(targets, doc, locate) {
    return targets.flatMap(resolve=>{
        if(typeof resolve!=='function')return [0]
        try{
            const page=locate(resolve(doc))
            return Number.isFinite(page)?[page]:[]
        }catch{return []}
    })
}

async function measureScrollChapter(host, section, style, width, height, prepare, targets) {
    const frame = document.createElement('iframe')
    frame.setAttribute('sandbox', 'allow-same-origin')
    Object.assign(frame.style, { width: Math.min(maxTextWidth,width) + 'px', height: '1px', border: '0' })
    const src = await section.load()
    try {
        const loaded = new Promise(resolve => frame.addEventListener('load', resolve, { once: true }))
        frame.src = src
        host.append(frame)
        await timeout(loaded, 8000)
        const doc = frame.contentDocument
        if (!doc?.body) throw Error('Раздел недоступен')
        prepare(doc)
        const css = doc.createElement('style')
        css.textContent = style
        doc.head?.append(css)
        await timeout(doc.fonts.ready, 1500).catch(() => {})
        await nextFrame()
        const sectionHeight = Math.max(60, doc.body.getBoundingClientRect().height)
        const chapterPages = measureChapterAnchors(targets, doc, anchor=>{
            const top=typeof anchor==='number'?anchor*sectionHeight:anchor?.getBoundingClientRect?.().top
            return Number.isFinite(top)?Math.floor(Math.max(0,top)/height):null
        })
        return {sectionHeight,chapterPages}
    } finally {
        frame.remove()
        section.unload?.()
    }
}
