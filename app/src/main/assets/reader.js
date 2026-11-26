import {makeBook} from './vendor/fol/view.js'
import {makeDocument} from './documents.js'
import {imageBook} from './images.js'
import {fileType,archiveEntries,chmBook,fb3Book} from './containers.js'
import {PageNumbers,configurePaginator,measurePages} from './pagination.js'
import {ReadingPace,readingTimeLabel} from './reading-pace.js'
import {scrollGuard} from './scroll-guard.js'
import {defaults,appearanceCatalog,normalizeOptions,layoutSettings,readerCss,backgroundStyle,darkTheme} from './reader-appearance.js'
import {searchBook} from './reader-search.js'

const $=id=>document.getElementById(id)
const [encodedName,id,encodedTitle,encodedAuthor,resuming,encodedOptions,initialOrientation,initialInset,metadataEdited,nextVolumeName,wasRead]=location.hash.slice(1).split('&')
const filename=decodeURIComponent(encodedName||'')
const titleFromLibrary=decodeURIComponent(encodedTitle||'')
const authorFromLibrary=decodeURIComponent(encodedAuthor||'')
const nextVolume=decodeURIComponent(nextVolumeName||'')
let readMarked=wasRead==='1'
const type=fileType(filename)
const imageTypes=new Set('pdf djvu djv cbz cbr'.split(' '))
const docTypes=new Set('txt md htm html xhtml doc docx odt rtf'.split(' '))
const stored=(key,def)=>{try{return JSON.parse(localStorage.getItem(key))??def}catch{return def}}
const save=(key,value)=>localStorage.setItem(key,JSON.stringify(value))
function launchOptions(){
    try{return JSON.parse(decodeURIComponent(encodedOptions||''))}catch{return {}}
}
const settings=normalizeOptions({...stored('settings',{}),...launchOptions()})
const pageInsets=()=>({inline:settings.inline,block:settings.block})
let key='position:'+id
let book, createBook, fixed, controller, requestedFlow, queuedFlow, position=stored(key,{index:0,offset:0})
let lastSave=0, saveTimer
let numbers, measurement, located, measuringFailed=false
let stageSize='', resizeTimer
let pace,paceLayout,lastInput=-Infinity,foreground=true
let overlayOpen=false, screenOrientation=initialOrientation||'system', activeSearch
let activePanel

function report(next,local=0,count){
    position=next
    located={index:next.index,local:Math.floor(local),fraction:local-Math.floor(local)}
    if(count)numbers?.update(next.index,count)
    paintPages()
    const wait=250-(Date.now()-lastSave)
    if(wait<=0)persistReadingPosition()
    else if(!saveTimer)saveTimer=setTimeout(persistReadingPosition,wait)
}
function elapsedProgress(){
    const page=located&&numbers?.number(located.index,located.local)
    return page==null?null:page-1+located.fraction
}
function pageNumber(){return located?numbers?.number(located.index,located.local):null}
function atEnd(){return numbers?.total>0&&pageNumber()===numbers.total}
globalThis.readingProgress=()=>{
    const page=pageNumber(),total=numbers?.total
    return page&&total?Math.min(99,Math.floor(100*(page-1)/Math.max(1,total-1))):null
}
function noteReadingInput(){lastInput=performance.now()}
function trackReading(){
    const at=elapsedProgress()
    if(!pace||at==null||numbers.total==null||!foreground||document.hidden||!document.body.classList.contains('reading')||document.querySelector('dialog[open]'))return
    const now=performance.now()
    if(pace.observe(at,now,now-lastInput<1600))save('pace:'+key,{layout:paceLayout,samples:pace.samples})
}
function resetReadingInterval(){
    pace?.reset()
    lastInput=-Infinity
    trackReading()
}
function paintReadingTime(){
    const info=$('reading-time')
    info.hidden=!pace||document.body.classList.contains('reading')
    if(!info.hidden)info.textContent=readingTimeLabel(pace.remaining(elapsedProgress(),numbers?.total))
}
function paintPages(){
    if(!numbers)return
    const page=located?numbers.number(located.index,located.local):null, total=numbers.total
    const badge=$('position')
    badge.textContent=page?(total?page+' / '+total:'Стр. '+page):measuringFailed?'Страницы недоступны':'Считаем страницы…'
    badge.ariaLabel=page?(total?'Страница '+page+' из '+total+'. Перейти к странице':'Страница '+page):badge.textContent
    $('position').disabled=$('page-slider').disabled=!total
    $('jump-menu').disabled=!total
    $('next').ariaLabel=atEnd()&&nextVolume?'Следующий том':'Следующая страница'
    $('last-page-next').hidden=!(nextVolume&&atEnd())
    $('compact-track').hidden=!$('last-page-next').hidden
    $('page-slider').max=total||1
    $('compact-page').textContent=page?(total?page+' / '+total:'Стр. '+page):''
    $('compact-track').max=Math.max(1,(total||1)-1)
    $('compact-track').value=total===1&&page?1:total&&page?page-1:0
    if(!$('page-slider').matches(':active')){
        $('page-slider').value=page||1
        paintTrack(page||1)
    }
    trackReading()
    paintReadingTime()
}
function paintTrack(page){
    const total=numbers?.total||1
    const completion=100*(page-1)/Math.max(1,total-1)
    $('page-slider').style.setProperty('--completion',completion+'%')
}
function syncDialogState(){
    resetReadingInterval()
    const visible=!!document.querySelector('dialog[open]')
    if(visible===overlayOpen)return
    overlayOpen=visible
    location.href='/reader-overlay?open='+Number(visible)
}
function showDialog(dialog){
    dismissPanel()
    dialog.showModal()
    syncDialogState()
}
function dismissPanel(){
    if(!activePanel)return false
    activePanel.hidden=true
    if(activePanel.id==='navigation'){
        activeSearch?.abort()
        $('word-query').blur()
    }
    document.querySelector('[aria-controls="'+activePanel.id+'"]').setAttribute('aria-expanded','false')
    activePanel=null
    return true
}
function togglePanel(button){
    const panel=$(button.getAttribute('aria-controls'))
    const wasOpen=panel===activePanel
    dismissPanel()
    if(wasOpen)return
    activePanel=panel
    panel.hidden=false
    button.setAttribute('aria-expanded','true')
    if(panel.id==='navigation'){
        $('word-form').hidden=!createBook
        if(!createBook)$('word-status').textContent='Поиск доступен в книгах с текстом.'
    }
}
function nativeMenuAction(path){
    dismissPanel()
    overlayOpen=false
    document.querySelector('dialog[open]')?.close()
    persistReadingPosition()
    location.href=path
}
function updateReadMark(){
    $('read-mark').textContent=readMarked?'Снять отметку «Прочитано»':'Отметить прочитанной'
}
function markRead(read){
    readMarked=read
    updateReadMark()
    nativeMenuAction('/reader-read?read='+Number(read))
}
function openSeriesEnd(){
    const finished=atEnd()
    $('series-end-title').textContent=finished?'Конец книги':'Следующий том'
    $('series-end-book').hidden=!nextVolume
    $('series-end-book').textContent=nextVolume
    const action=$('series-end-action')
    action.textContent=nextVolume?'Открыть следующий том':'Отметить прочитанной'
    action.onclick=()=>nextVolume?nativeMenuAction('/reader-next-volume?finished='+Number(finished)):markRead(true)
    showDialog($('series-end'))
}
function showBookmarks(){
    $('bookmark-note').value=''
    paintBookmarks()
    showDialog($('bookmarks'))
}
const bookmarkKey=()=>'bookmarks:'+key
function paintBookmarks(){
    const bookmarks=stored(bookmarkKey(),[])
    $('bookmarks-empty').hidden=bookmarks.length>0
    const entries=$('bookmark-entries')
    entries.replaceChildren()
    bookmarks.forEach((bookmark,i)=>{
        const row=document.createElement('div'), jump=document.createElement('button'), remove=document.createElement('button')
        row.className='bookmark-entry'
        const place=bookmark.page?'Страница '+bookmark.page:'Раздел '+(bookmark.position.index+1)
        const description=bookmark.note||bookmark.quote||place
        jump.textContent=description
        if(description!==place){
            const detail=document.createElement('small')
            detail.textContent=place
            jump.append(detail)
        }
        jump.onclick=()=>{
            $('bookmarks').close()
            setControlsVisible(false)
            void controller?.goToPosition(bookmark.position)
        }
        remove.textContent='×';remove.ariaLabel='Удалить закладку: '+description
        remove.onclick=()=>{
            bookmarks.splice(i,1)
            save(bookmarkKey(),bookmarks)
            paintBookmarks()
        }
        row.append(jump,remove);entries.append(row)
    })
}
function storeBookmark(bookmark){
    const bookmarks=stored(bookmarkKey(),[])
    bookmarks.unshift(bookmark)
    save(bookmarkKey(),bookmarks)
}
function addBookmark(){
    if(!controller||!located)return
    const note=$('bookmark-note')
    storeBookmark({position:{...position},page:pageNumber(),note:note.value.trim()})
    note.value='';note.blur()
    paintBookmarks()
}
function selectedExcerpt(doc){
    const selection=doc?.getSelection()
    if(!selection?.rangeCount||selection.isCollapsed)return
    const text=selection.toString().trim().replace(/\s+/g,' ')
    if(!text)return
    const anchor=selection.getRangeAt(0).cloneRange()
    anchor.collapse(true)
    return {anchor,quote:text.length>200?text.slice(0,200)+'…':text}
}
function excerptBookmark(nav,index,excerpt,offset,local){
    let cfi
    try{cfi=nav.getCFI(index,excerpt.anchor)}catch{}
    return {position:{index,offset,cfi},page:local==null?null:numbers?.number(index,local),quote:excerpt.quote}
}
globalThis.bookmarkSelectedText=()=>{
    const bookmark=controller?.selectedBookmark?.()
    if(!bookmark)return false
    storeBookmark(bookmark)
    return true
}
function jumpToPage(page){
    const target=numbers?.locate(Number(page))
    if(!target||!controller)return false
    resetReadingInterval()
    controller.goToPage(target)
    return true
}
function openJump(){
    const total=numbers?.total
    if(!total)return
    $('page-error').textContent=''
    $('page-description').textContent='Номер от 1 до '+total
    $('page-number').value=located?numbers.number(located.index,located.local)||'':''
    showDialog($('jump'))
    $('page-number').focus()
    $('page-number').select()
}
function persistReadingPosition(){
    clearTimeout(saveTimer)
    saveTimer=null
    save(key,position)
    lastSave=Date.now()
}
globalThis.persistReadingPosition=persistReadingPosition
globalThis.setReaderForeground=visible=>{foreground=visible;resetReadingInterval()}
addEventListener('pagehide',globalThis.persistReadingPosition)
document.addEventListener('visibilitychange',()=>{
    resetReadingInterval()
    if(document.hidden)persistReadingPosition()
})

function setTextLanguage(doc){
    const root=doc.documentElement
    const declared=root.getAttribute('lang')||root.getAttribute('xml:lang')
    const languages=[declared,...[book?.metadata?.language].flat()]
    for(const language of languages){
        if(typeof language!=='string'||!language.trim()||language==='und')continue
        let value=language.trim().replaceAll('_','-').toLowerCase()
        if(value==='rus')value='ru'
        if(value==='eng')value='en'
        try{
            root.setAttribute('lang',Intl.getCanonicalLocales(value)[0])
            return
        }catch{}
    }
    const sample=[...doc.querySelectorAll('p')].slice(0,6).map(p=>p.textContent.slice(0,300)).join(' ')
    if(/[А-Яа-яЁё]{4}/.test(sample))root.setAttribute('lang','ru')
}
const css=scroll=>readerCss(settings,scroll,true)
globalThis.setReadingInset=pixels=>{
    document.documentElement.style.setProperty('--status-inset',Math.max(0,Number(pixels)||0)/devicePixelRatio+'px')
}
globalThis.setReadingInset(initialInset)
function toggleControls(){
    setControlsVisible(document.body.classList.contains('reading'))
}
function setControlsVisible(visible){
    dismissPanel()
    document.body.classList.toggle('reading',!visible)
    syncReadingBars()
    resetReadingInterval()
    paintReadingTime()
}
function requestTurn(direction){
    if(!controller)return
    if(direction>0&&atEnd()&&(nextVolume||!readMarked)){openSeriesEnd();return}
    noteReadingInput()
    if(settings.flow==='scroll'&&!bookFixed){controller.step(direction);return}
    const stage=$('stage').getBoundingClientRect(), footer=document.querySelector('footer').getBoundingClientRect()
    const portion=Math.max(0,Math.min(stage.bottom,footer.top)-stage.top)/innerHeight
    const edge=book?.dir==='rtl'?-direction:direction
    location.href='/reader-turn?step='+direction+'&edge='+edge+'&height='+portion.toFixed(4)
}
globalThis.completePageTurn=async(direction,token)=>{
    const before=position.index+':'+located?.local
    try{await controller?.step(direction)}
    finally{
        if(token){
            await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)))
            const changed=before!==position.index+':'+located?.local
            location.href='/reader-turn-ready?token='+token+'&changed='+Number(changed)
        }
    }
}
function applyTheme(remember=false){
    const {paper,ink,image,size,repeat,dark}=backgroundStyle(settings.theme)
    const root=document.documentElement
    root.dataset.dark=String(dark)
    for(const [key,value] of Object.entries({paper,ink,texture:image,'texture-size':size,'texture-repeat':repeat}))
        root.style.setProperty('--'+key,value)
    $('night').setAttribute('aria-pressed',String(dark))
    syncReadingBars(remember)
}
function syncReadingBars(remember=false){
    const {paper}=backgroundStyle(settings.theme)
    const menu=Number(!document.body.classList.contains('reading'))
    location.href='/reader-bars?paper='+encodeURIComponent(paper)+'&menu='+menu+(remember?'&save=1':'')
}
function toggleNight(){
    settings.theme=darkTheme(settings.theme)?settings.dayTheme:settings.nightTheme
    applyTheme(true)
    controller?.style?.()
}
globalThis.readingOptions=()=>({options:settings,defaults,catalog:appearanceCatalog,flow:!bookFixed,typography:!fixed&&!bookFixed})
globalThis.setReadingOrientation=mode=>{screenOrientation=mode}
globalThis.applyReadingOptions=values=>{
    const next=normalizeOptions({...settings,...values})
    const reflow=['flow','face','align',...layoutSettings].some(key=>next[key]!==settings[key])
    const recolor=next.theme!==settings.theme
    Object.assign(settings,next)
    if(recolor)applyTheme()
    if(reflow&&(controller||requestedFlow))void render(settings.flow)
    else if(recolor)controller?.style?.()
}
function heading(title,author){
    $('title').textContent=title
    $('author').textContent=author
    $('author').hidden=!author
}
function metadataText(value){
    if(typeof value==='string')return value
    if(Array.isArray(value))return value.map(metadataText).filter(Boolean).join(', ')
    if(value && typeof value==='object')return metadataText(value.name??value.ru??value.en??Object.values(value)[0])
    return ''
}
function addSwipes(target,turn){
    let start,last=0
    target.addEventListener('touchstart',e=>{
        const touch=e.touches[0]
        start=e.touches.length===1?touch:null
    },{passive:true})
    target.addEventListener('touchcancel',()=>{start=null})
    target.addEventListener('touchend',e=>{
        const touch=e.changedTouches[0]
        if(!start||touch.identifier!==start.identifier)return
        const dx=touch.clientX-start.clientX,dy=touch.clientY-start.clientY
        start=null
        if(Math.abs(dx)<32||Math.abs(dx)<Math.abs(dy)*1.25)return
        if(e.cancelable)e.preventDefault()
        last=Date.now()
        turn(dx<0?1:-1)
    },{passive:false})
    return ()=>Date.now()-last<350
}
function frameActions(doc,click,swiped){
    doc.addEventListener('click',e=>{
        if(swiped?.())return
        if(dismissPanel()){
            e.preventDefault()
            e.stopImmediatePropagation()
            return
        }
        if(e.target.closest?.('a[href]'))return
        if(doc.getSelection()?.toString())return
        const frame=doc.defaultView?.frameElement
        const viewport=$('stage').getBoundingClientRect()
        const x=(e.clientX+(frame?.getBoundingClientRect().left??viewport.left)-viewport.left)/viewport.width
        const edge=click ? .32 : .22
        if(x<edge||x>1-edge)click?.(x<edge?-1:1)
        else toggleControls()
    })
}
function emptyStage(){ $('stage').replaceChildren() }

async function paginated(at){
    const view=document.createElement('foliate-view')
    if(bookFixed)view.dataset.fixed=''
    $('stage').append(view)
    if(bookFixed)book.rendition.spread='none'
    await view.open(book)
    view.addEventListener('link',e=>{e.preventDefault();openPreview(e.detail.href,e.detail.a.textContent)})
    view.addEventListener('external-link',e=>{e.preventDefault();openPreview(e.detail.href_,e.detail.a.textContent)})
    view.addEventListener('load',({detail:{doc}})=>{
        if(!bookFixed)setTextLanguage(doc)
        const turn=d=>requestTurn(book.dir==='rtl'?-d:d)
        frameActions(doc,turn,bookFixed?addSwipes(doc,turn):null)
    })
    view.renderer.addEventListener('turn-request',e=>{e.preventDefault();requestTurn(e.detail.direction)})
    view.addEventListener('relocate',({detail})=>{
        if(!view.isConnected)return
        const current=detail.index
        if(!Number.isInteger(current)||current<0)return
        const local=detail.page??0
        report({index:current,offset:detail.pages>1?local/(detail.pages-1):0,cfi:detail.cfi},local,detail.pages)
    })
    if(!bookFixed)configurePaginator(view.renderer,css(false),view.clientWidth,pageInsets())
    function goToPosition(target){
        let resolved
        if(target.cfi){try{resolved=view.resolveNavigation(target.cfi)}catch{}}
        const start=positionTarget(target)
        return view.renderer.goTo(resolved||{index:start.index,anchor:start.offset})
    }
    await goToPosition(at)
    return {
        step:d=>d<0?view.prev():view.next(),
        goto:href=>view.goTo(href),
        goToPosition,
        goToPage:({index,local,count})=>view.renderer.goTo({index,anchor:count>1?local/(count-1):0}),
        selectedBookmark:()=>{
            for(const {index=located?.index,doc} of view.renderer.getContents()){
                const excerpt=selectedExcerpt(doc)
                if(excerpt&&index!=null)return excerptBookmark(view,index,excerpt,position.offset,located?.local)
            }
        },
        style:()=>view.renderer.setStyles?.(css(false)),
        close:()=>view.close(),
    }
}
function positionTarget(at){
    const index=Math.max(0,Math.min(book.sections.length-1,at.index??0))
    if(bookFixed||book.sections[index].linear!=='no')return {index,offset:at.offset??0}
    return {index:Math.max(0,book.sections.findIndex(s=>s.linear!=='no')),offset:0}
}

async function continuous(at){
    const canvas=document.createElement('div');canvas.className='scroll';$('stage').append(canvas)
    const connectGuard=scrollGuard(canvas,()=>settings.guard,noteReadingInput)
    const nav=document.createElement('foliate-view');nav.book=book
    const chapters=[], active=new Map(), readingOrder=[]
    let closed=false,anchoring=true,captureQueued=false,jumpId=0
    const observer=new IntersectionObserver(events=>{
        for(const event of events){
            const index=Number(event.target.dataset.index)
            if(event.isIntersecting)load(index).catch(displayChapterError)
            else unload(index)
        }
    },{root:canvas,rootMargin:'1400px 0px'})
    for(const [index,section] of book.sections.entries()){
        const el=document.createElement('section');el.className='chapter';el.dataset.index=index
        el.style.minHeight=section.linear==='no'?'0px':Math.max(240,Math.min(15000,(section.size||4000)/12))+'px'
        if(section.linear==='no')el.hidden=true
        else readingOrder.push(index)
        chapters.push(el);canvas.append(el);observer.observe(el)
    }
    function displayChapterError(error){
        console.error(error)
    }
    function applyHeight(index,height){
        const host=chapters[index]
        if(!host||!height)return
        host.style.minHeight=height+'px'
        if(index===readingOrder.at(-1)){
            const screen=canvas.clientHeight
            if(screen)canvas.style.paddingBottom=(Math.ceil(height/screen)*screen-height)+'px'
        }
    }
    function load(index){
        if(active.has(index))return active.get(index).promise
        const entry={};active.set(index,entry)
        entry.promise=(async()=>{
            const section=book.sections[index],host=chapters[index]
            const src=await section.load()
            if(closed||active.get(index)!==entry){if(!active.has(index))section.unload?.();return}
            const frame=document.createElement('iframe')
            frame.title='Раздел '+(index+1)
            frame.setAttribute('sandbox','allow-same-origin');frame.scrolling='no'
            entry.frame=frame
            await new Promise(resolve=>{
                entry.resolve=resolve
                frame.addEventListener('load',()=>{
                    const doc=frame.contentDocument
                    if(!doc?.body){resolve();return}
                    setTextLanguage(doc)
                    const style=doc.createElement('style');style.textContent=css(true);doc.head?.append(style);entry.style=style
                    connectGuard(doc)
                    frameActions(doc)
                    for(const tag of doc.querySelectorAll('meta[http-equiv]'))if(tag.httpEquiv.toLowerCase()==='refresh')tag.remove()
                    doc.addEventListener('click',e=>{
                        const link=e.target.closest?.('a[href]')
                        if(!link)return
                        e.preventDefault()
                        const raw=link.getAttribute('href')
                        const href=section.resolveHref?.(raw)??raw
                        openPreview(href,link.textContent)
                    })
                    const resize=()=>{
                        if(closed||active.get(index)!==entry)return
                        const h=Math.max(60,doc.body.getBoundingClientRect().height)
                        frame.style.height=h+'px'
                        applyHeight(index,h)
                        if(canvas.clientHeight)numbers.update(index,Math.max(1,Math.ceil(h/canvas.clientHeight)))
                        capture()
                    }
                    entry.resize=new ResizeObserver(resize);entry.resize.observe(doc.body);resize();resolve()
                },{once:true})
                frame.src=src;host.append(frame)
            })
        })().catch(error=>{
            if(active.get(index)===entry&&!closed){chapters[index].textContent='Не удалось прочитать раздел '+(index+1)}
            throw error
        })
        return entry.promise
    }
    function unload(index){
        const entry=active.get(index)
        if(!entry)return
        active.delete(index);entry.resize?.disconnect();entry.frame?.remove();entry.resolve?.()
        if(entry.frame)book.sections[index].unload?.()
    }
    async function jump(target){
        const index=Math.max(0,Math.min(chapters.length-1,target.index??0)),host=chapters[index]
        const sequence=++jumpId
        anchoring=true
        host.hidden=false
        canvas.scrollTop=host.offsetTop
        await load(index)
        if(closed||sequence!==jumpId)return
        const doc=active.get(index)?.frame?.contentDocument
        const anchor=doc&&typeof target.anchor==='function'?target.anchor(doc):null
        let y=target.local==null?anchor?.getBoundingClientRect?.().top:target.local*canvas.clientHeight
        if(!Number.isFinite(y))y=(target.offset??0)*host.offsetHeight
        canvas.scrollTop=host.offsetTop+Math.max(0,y)
        anchoring=false
        capture()
    }
    function capture(){
        if(closed||anchoring)return
        if(!readingOrder.length)return
        let lo=0,hi=readingOrder.length-1
        while(lo<hi){
            const mid=Math.ceil((lo+hi)/2)
            if(chapters[readingOrder[mid]].offsetTop<=canvas.scrollTop+1)lo=mid
            else hi=mid-1
        }
        const current=readingOrder[lo],host=chapters[current], y=Math.max(0,canvas.scrollTop-host.offsetTop)
        const offset=Math.min(1,y/Math.max(1,host.offsetHeight))
        const doc=active.get(current)?.frame?.contentDocument
        let cfi
        if(doc?.body && y<host.offsetHeight){
            for(const x of [settings.inline+4,settings.inline+20,settings.inline+45,settings.inline+90]){
                const range=doc.caretRangeFromPoint?.(x,y+4)
                if(range?.startContainer.nodeType===3){try{cfi=nav.getCFI(current,range)}catch{};break}
            }
        }
        report({index:current,offset,cfi},y/Math.max(1,canvas.clientHeight))
    }
    async function goto(href){
        const resolved=await nav.resolveNavigation(href)
        return resolved&&Number.isInteger(resolved.index)&&resolved.index>=0?jump(resolved):Promise.resolve()
    }
    canvas.addEventListener('scroll',()=>{
        if(!captureQueued){captureQueued=true;requestAnimationFrame(()=>{captureQueued=false;capture()})}
    },{passive:true})
    function goToPosition(target){
        let resolved
        if(target.cfi){try{resolved=nav.resolveCFI(target.cfi)}catch{}}
        return jump({...positionTarget(target),...resolved})
    }
    await goToPosition(at)
    return {
        step:d=>{
            const page=located?numbers.number(located.index,located.local):null
            const target=page?numbers.locate(page+d):null
            if(target)return jump(target)
            canvas.scrollBy({top:d*canvas.clientHeight,behavior:'smooth'})
        },
        goto,
        goToPosition,
        goToPage:jump,
        selectedBookmark:()=>{
            for(const [index,entry] of active){
                const excerpt=selectedExcerpt(entry.frame?.contentDocument)
                if(!excerpt)continue
                const top=Math.max(0,excerpt.anchor.getBoundingClientRect().top)
                const offset=Math.min(1,top/Math.max(1,chapters[index].offsetHeight))
                return excerptBookmark(nav,index,excerpt,offset,Math.floor(top/Math.max(1,canvas.clientHeight)))
            }
        },
        applyHeight,
        style:()=>{for(const item of active.values())if(item.style)item.style.textContent=css(true)},
        close:()=>{closed=true;observer.disconnect();for(const index of active.keys())unload(index)},
    }
}

function images(at,flow){
    const continuous=flow==='scroll', surface=document.createElement('div')
    surface.className='image-reader '+(continuous?'':'pages');$('stage').append(surface)
    let index=Math.max(0,Math.min(fixed.count-1,at.index??0)), current, closed=false
    const active=new Map(), slots=[]
    function remove(slot){
        const img=active.get(slot);if(!img)return
        if(img.src.startsWith('blob:'))URL.revokeObjectURL(img.src)
        active.delete(slot);img.remove()
    }
    async function load(slot){
        if(active.has(slot))return
        const page=Number(slot.dataset.index),img=new Image()
        img.alt='Страница '+(page+1);active.set(slot,img)
        try{
            const url=await fixed.load(page)
            if(closed||active.get(slot)!==img){if(url.startsWith('blob:'))URL.revokeObjectURL(url);return}
            img.onload=()=>{if(continuous)slot.style.minHeight=img.getBoundingClientRect().height+'px'}
            img.src=url
            img.onerror=()=>{img.alt='Страница '+(page+1)+' недоступна'}
            slot.replaceChildren(img)
            if(!continuous)await img.decode().catch(()=>{})
        }catch(e){if(!closed&&active.get(slot)===img)slot.textContent='Не удалось открыть страницу '+(page+1)}
    }
    const observer=new IntersectionObserver(events=>{
        for(const e of events){if(e.isIntersecting)load(e.target);else remove(e.target)}
    },{root:surface,rootMargin:'900px 0px'})
    function makeSlot(page){
        const el=document.createElement('div');el.dataset.index=page
        if(continuous)el.style.minHeight=Math.max(100,surface.clientWidth*fixed.ratio)+'px'
        surface.append(el);return el
    }
    function show(page){
        index=Math.max(0,Math.min(fixed.count-1,page))
        let loading
        if(continuous)surface.scrollTop=slots[index].offsetTop
        else {
            if(current){remove(current);current.remove()}
            current=makeSlot(index);loading=load(current)
        }
        report({index})
        return loading
    }
    if(continuous){
        scrollGuard(surface,()=>settings.guard,noteReadingInput)
        for(let i=0;i<fixed.count;i++){const slot=makeSlot(i);slots.push(slot);observer.observe(slot)}
        surface.addEventListener('scroll',()=>{
            const position=surface.scrollTop+surface.clientHeight*.2
            let lo=0,hi=slots.length-1
            while(lo<hi){const mid=Math.ceil((lo+hi)/2);if(slots[mid].offsetTop<=position)lo=mid;else hi=mid-1}
            index=lo
            const fraction=Math.max(0,Math.min(.99,(surface.scrollTop-slots[index].offsetTop)/Math.max(1,slots[index].offsetHeight)))
            report({index},fraction)
        },{passive:true})
        surface.addEventListener('click',e=>{
            const x=e.clientX/surface.clientWidth
            if(x>.22&&x<.78)toggleControls()
        })
    }else{
        const swiped=addSwipes(surface,requestTurn)
        surface.addEventListener('click',e=>{
            if(swiped())return
            const x=e.clientX/surface.clientWidth
            if(x<.32||x>.68)requestTurn(x<.32?-1:1)
            else toggleControls()
        })
    }
    show(index)
    const goToPosition=({index})=>show(index)
    return {step:d=>show(index+d),goToPage:goToPosition,goToPosition,close:()=>{closed=true;observer.disconnect();for(const slot of active.keys())remove(slot)}}
}

function showToc(items,depth=0){
    for(const item of items){
        const button=document.createElement('button');button.type='button';button.textContent=item.label||'Раздел'
        button.style.paddingInlineStart=10+depth*12+'px'
        button.onclick=()=>{resetReadingInterval();controller?.goto(item.href);$('toc').close()}
        $('entries').append(button)
        if(item.subitems)showToc(item.subitems,depth+1)
    }
}
async function runWordSearch(query){
    activeSearch?.abort()
    const signal=(activeSearch=new AbortController()).signal
    const results=$('word-results'),status=$('word-status')
    results.replaceChildren()
    status.textContent='Поиск…'
    let count=0
    try{
        for await(const hit of searchBook(createBook,query,signal)){
            if(signal.aborted)return
            const button=document.createElement('button'),mark=document.createElement('mark')
            button.type='button'
            mark.textContent=hit.match
            button.append(hit.before,mark,hit.after)
            button.onclick=()=>{
                setControlsVisible(false)
                void controller?.goto(hit.cfi)
            }
            results.append(button)
            if(++count===100)break
        }
        if(!signal.aborted)status.textContent=count===100?'Первые 100 результатов':count?'Найдено: '+count:'Совпадений нет.'
    }catch{
        if(!signal.aborted)status.textContent='Не удалось выполнить поиск.'
    }finally{
        if(activeSearch?.signal===signal){
            activeSearch=null
            if(signal.aborted){status.textContent='';results.replaceChildren()}
        }
    }
}
let previewBook, previewSection, previewId=0
function releasePreview(){
    $('preview-content').replaceChildren()
    previewSection?.unload?.()
    previewSection=null
}
async function openPreview(href,label){
    const sequence=++previewId, dialog=$('preview'), content=$('preview-content')
    releasePreview()
    $('preview-title').textContent=label?.trim().slice(0,100)||'Ссылка'
    if(!dialog.open)showDialog(dialog)
    const status=document.createElement('p')
    content.append(status)
    if(typeof href!=='string'){
        status.textContent='Ссылка недоступна.'
        return
    }
    if(/^https?:\/\//i.test(href)||href.startsWith('//')){
        try{
            const url=new URL(href,location.origin)
            status.textContent=url.href
            const link=document.createElement('a')
            link.href='/open-external?url='+encodeURIComponent(url.href)
            link.textContent='Открыть в браузере'
            content.append(link)
        }catch{status.textContent='Адрес ссылки недоступен.'}
        return
    }
    if(book?.isExternal?.(href)||/^\w+:/i.test(href)){
        status.textContent='Этот тип ссылки недоступен.'
        return
    }
    status.textContent='Открываем ссылку…'
    try{
        const source=await (previewBook??=createBook())
        if(sequence!==previewId||!dialog.open)return
        const ref=await source.resolveHref(href)
        const section=source.sections[ref?.index]
        if(!section)throw Error('Раздел не найден')
        const url=await section.load()
        if(sequence!==previewId||!dialog.open){section.unload?.();return}
        previewSection=section
        const frame=document.createElement('iframe')
        frame.title='Содержимое ссылки'
        frame.setAttribute('sandbox','allow-same-origin')
        frame.addEventListener('load',()=>{
            const doc=frame.contentDocument
            if(!doc?.body)return
            const style=doc.createElement('style')
            style.textContent=readerCss(settings,true)+'body{padding:7px 9px!important;}'
            doc.head?.append(style)
            doc.addEventListener('click',e=>{
                const link=e.target.closest?.('a[href]')
                if(!link)return
                e.preventDefault()
                const raw=link.getAttribute('href')
                openPreview(section.resolveHref?.(raw)??raw,link.textContent)
            })
            const marker=typeof ref.anchor==='function'?ref.anchor(doc):null
            requestAnimationFrame(()=>doc.defaultView?.scrollTo(0,Math.max(0,(marker?.getBoundingClientRect?.().top??0)-8)))
        },{once:true})
        frame.src=url
        content.replaceChildren(frame)
    }catch{
        if(sequence===previewId&&dialog.open)status.textContent='Не удалось открыть ссылку.'
    }
}
globalThis.closeReadingDialog=()=>{
    const dialog=Array.from(document.querySelectorAll('dialog[open]')).at(-1)
    if(dialog){dialog.close();return true}
    if(dismissPanel())return true
    if(document.body.classList.contains('reading'))return false
    toggleControls()
    return true
}
function errorMessage(error){
    console.error(error)
    emptyStage();const p=document.createElement('p');p.id='loading'
    p.textContent='Не удалось открыть книгу. '+(error.message||'Файл повреждён или формат не поддерживается.')
    $('stage').append(p);$('position').textContent=''
}
async function render(flow){
    if(requestedFlow){queuedFlow=flow;return}
    requestedFlow=flow
    try{
        measurement?.abort()
        controller?.close();controller=null;emptyStage()
        measuringFailed=false
        located=null
        const stage=$('stage')
        const width=stage.clientWidth,height=stage.clientHeight
        stageSize=width+'x'+height
        paceLayout=[flow,stageSize,...layoutSettings.map(field=>settings[field]),settings.face,settings.align].join(':')
        const previous=stored('pace:'+key,{})
        pace=new ReadingPace(previous.layout===paceLayout?previous.samples:[])
        lastInput=-Infinity
        numbers=new PageNumbers(fixed?Array.from({length:fixed.count},()=>({})):book.sections,!!fixed||bookFixed)
        paintPages()
        controller=fixed?images(position,flow):flow==='scroll'&&!bookFixed?await continuous(position):await paginated(position)
        if(numbers.total==null&&width>0&&height>0){
            const signal=(measurement=new AbortController()).signal
            const changed=(index,height)=>{
                controller?.applyHeight?.(index,height)
                paintPages()
            }
            measurePages({numbers,mode:flow,createBook,style:css(flow==='scroll'),width,height,insets:pageInsets(),prepare:setTextLanguage,changed,signal})
                .catch(error=>{
                    if(signal.aborted)return
                    console.warn(error)
                    measuringFailed=true;paintPages()
                })
        }
    }catch(e){errorMessage(e)}
    finally{
        requestedFlow=null
        if(queuedFlow){const next=queuedFlow;queuedFlow=null;void render(next)}
    }
}
let bookFixed=false
const electronicTypes=new Set('epub fb2 fbz fb3 mobi prc azw azw3'.split(' '))
async function selectEntry(file){
    const entries=(await archiveEntries(file,type)).filter(e=>{
        const ext=fileType(e.name)
        return electronicTypes.has(ext)||docTypes.has(ext)||(imageTypes.has(ext)&&(ext!=='pdf'||type==='zip'))
    })
    if(!entries.length)throw Error('В архиве нет поддерживаемых книг.')
    if(entries.length===1)return entries[0]
    if(resuming==='1'){
        const previous=stored('archive-entry:'+id,'')
        const entry=entries.find(item=>item.name===previous)
        if(entry)return entry
    }
    emptyStage()
    const list=document.createElement('div');list.className='archive'
    $('stage').append(list)
    return new Promise(resolve=>{
        for(const entry of entries){
            const button=document.createElement('button')
            button.type='button';button.textContent=entry.name;button.onclick=()=>resolve(entry);list.append(button)
        }
    })
}
async function start(){
    document.querySelector('a[href="/back"]').addEventListener('click',persistReadingPosition)
    heading(titleFromLibrary||filename,authorFromLibrary)
    $('settings').disabled=true
    $('chapters').disabled=$('jump-menu').disabled=true
    for(const id of ['find','more'])$(id).onclick=e=>togglePanel(e.currentTarget)
    document.addEventListener('click',e=>{
        if(!activePanel||e.target.closest('.reader-dropdown,#find,#more'))return
        dismissPanel()
    },true)
    $('night').onclick=toggleNight
    $('bookmarks-menu').onclick=showBookmarks
    $('bookmark-form').onsubmit=e=>{e.preventDefault();addBookmark()}
    $('read-mark').onclick=()=>markRead(!readMarked)
    updateReadMark()
    $('next-volume').onclick=openSeriesEnd
    $('last-page-next').onclick=openSeriesEnd
    $('settings').onclick=()=>nativeMenuAction('/reader-settings')
    $('help-menu').onclick=()=>showDialog($('help'))
    const orientationChoices=document.querySelectorAll('[data-orientation]')
    $('orientation-menu').onclick=()=>{
        for(const choice of orientationChoices)
            choice.setAttribute('aria-pressed',String(choice.dataset.orientation===screenOrientation))
        showDialog($('orientation'))
    }
    for(const choice of orientationChoices)choice.onclick=()=>{
        screenOrientation=choice.dataset.orientation
        nativeMenuAction('/reader-orientation?mode='+screenOrientation)
    }
    $('chapters').onclick=()=>showDialog($('toc'))
    $('jump-menu').onclick=openJump
    $('word-form').onsubmit=e=>{
        e.preventDefault()
        const query=$('word-query').value.trim()
        if(!query||!createBook)return
        $('word-query').blur()
        void runWordSearch(query)
    }
    $('previous').onclick=()=>requestTurn(-1)
    $('next').onclick=()=>requestTurn(1)
    $('position').onclick=openJump
    $('page-slider').oninput=e=>paintTrack(Number(e.target.value))
    $('page-slider').onchange=e=>jumpToPage(e.target.value)
    $('jump-form').onsubmit=e=>{
        e.preventDefault()
        if(jumpToPage($('page-number').value))$('jump').close()
        else $('page-error').textContent='Введите номер от 1 до '+(numbers?.total||1)
    }
    for(const button of document.querySelectorAll('[data-close]'))button.onclick=()=>button.closest('dialog').close()
    for(const dialog of document.querySelectorAll('dialog'))dialog.addEventListener('close',syncDialogState)
    for(const dialog of document.querySelectorAll('dialog'))dialog.addEventListener('click',e=>{
        if(e.target!==dialog)return
        const r=dialog.getBoundingClientRect()
        if(e.clientX<r.left||e.clientX>r.right||e.clientY<r.top||e.clientY>r.bottom)dialog.close()
    })
    $('preview').addEventListener('close',()=>{previewId++;releasePreview()})
    applyTheme()
    let file,entry,openingType=type
    if(type!=='pdf'&&type!=='chm'){
        const r=await fetch('/book');if(!r.ok)throw Error('Файл недоступен.')
        file=new File([await r.blob()],filename.toLowerCase())
    }
    if(type==='zip'||type==='rar'){
        const selected=await selectEntry(file)
        entry=selected.name;openingType=fileType(entry)
        save('archive-entry:'+id,entry)
        if(metadataEdited!=='1')heading(entry.split('/').pop(),'')
        key+=':'+entry;position=stored(key,{index:0,offset:0})
        if(openingType!=='pdf'){
            const extracted=await selected.load()
            file=new File([extracted],entry.toLowerCase())
        }
    }
    if(imageTypes.has(openingType)){
        fixed=await imageBook(file,openingType,entry)
        if(!fixed.count)throw Error('В файле нет страниц.')
    }else{
        createBook=()=>openingType==='chm'?chmBook(filename):openingType==='fb3'?fb3Book(file):
            docTypes.has(openingType)?makeDocument(file,openingType):makeBook(file)
        book=await createBook()
        if(!book.sections?.length)throw Error('В файле нет разделов.')
        const parsedTitle=metadataText(book.metadata?.title)
        if(metadataEdited!=='1'&&electronicTypes.has(openingType)&&parsedTitle&&parsedTitle!==file?.name){
            heading(parsedTitle,metadataText(book.metadata?.author)||(entry?'':authorFromLibrary))
        }
        bookFixed=book.rendition?.layout==='pre-paginated'
        if(book.toc?.length){showToc(book.toc);$('chapters').disabled=false}
    }
    await render(settings.flow)
    $('settings').disabled=false
    $('bookmarks-menu').disabled=$('read-mark').disabled=!controller
    $('next-volume').hidden=!controller||!nextVolume
    new ResizeObserver(()=>{
        const stage=$('stage'), size=stage.clientWidth+'x'+stage.clientHeight
        if(size===stageSize||!stage.clientHeight)return
        clearTimeout(resizeTimer)
        resizeTimer=setTimeout(()=>render(settings.flow),200)
    }).observe($('stage'))
}
start().catch(errorMessage)
