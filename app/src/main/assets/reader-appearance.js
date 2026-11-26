const palette={
    white:['Белый','#ffffff','#242a2e'],
    cream:['Кремовый','#fff3d9','#30261c'],
    sepia:['Сепия','#e9cfad','#312318'],
    gray:['Серый','#e3e6e7','#242a2e'],
    paper:['Бумага','#f9e7c9','#27231d','paper'],
    linen:['Полотно','#f0ecde','#27231d','linen'],
    sage:['Шалфей','#dee9db','#222e25'],
    mist:['Голубой','#e1ebf3','#243340'],
    night:['Графит','#1b2023','#e9e2d6','night'],
    dusk:['Тёмная сепия','#332822','#f2e3cf'],
    black:['Чёрный','#111315','#e4e4e4'],
    console:['Консоль','#16251b','#d6e9ce'],
}
export const defaults={flow:'pages',theme:'paper',dayTheme:'paper',nightTheme:'night',face:'sans',font:18,leading:1.4,indent:1.25,align:'justify',inline:12,block:9,guard:false,guardConfigured:true,volumeKeys:'system',tapZones:'standard',keepScreenOn:false}
const fonts={
    sans:['Системный без засечек','system-ui,sans-serif'],
    serif:['Системный с засечками','"Noto Serif",serif'],
    mono:['Системный моноширинный','monospace'],
    literata:['Literata','serif',true],
    lora:['Lora','serif',true],
    alegreya:['Alegreya','serif',true],
    bitter:['Bitter','serif',true],
    'roboto-condensed':['Roboto Condensed','sans-serif',true],
    'plex-mono':['IBM Plex Mono','monospace',false],
}
const customFont=/^custom-[a-f0-9]{32}$/
const customBackground=/^custom-(?:dark-)?[a-f0-9]{32}$/
const hasTheme=value=>Object.hasOwn(palette,value)||customBackground.test(value)
export const darkTheme=value=>['night','dusk','black','console'].includes(value)||String(value).startsWith('custom-dark-')
export const appearanceCatalog={
    themes:Object.entries(palette).map(([id,[name,color]])=>({id,name,color,dark:darkTheme(id)})),
    fonts:Object.entries(fonts).map(([id,[name,family]])=>({
        id,name,group:family==='monospace'?'mono':family.endsWith('sans-serif')?'sans':'serif',
    })),
}
const ranges={font:[14,40],leading:[1.2,2],inline:[0,36],block:[0,32],indent:[0,2]}
export const layoutSettings=Object.keys(ranges)

export function normalizeOptions(values){
    const options={...defaults,...values}
    if(values.guardConfigured!==true)options.guard=false
    if(!['system','up-next','down-next'].includes(options.volumeKeys))options.volumeKeys=defaults.volumeKeys
    if(!['standard','left','right'].includes(options.tapZones))options.tapZones=defaults.tapZones
    options.keepScreenOn=options.keepScreenOn===true
    for(const field of layoutSettings){
        const [min,max]=ranges[field]
        const value=Number(options[field]??defaults[field])
        options[field]=Number.isFinite(value)?Math.min(max,Math.max(min,value)):defaults[field]
    }
    if(!hasTheme(options.theme))options.theme=defaults.theme
    if(!hasTheme(options.dayTheme)||darkTheme(options.dayTheme))options.dayTheme=defaults.dayTheme
    if(!hasTheme(options.nightTheme)||!darkTheme(options.nightTheme))options.nightTheme=defaults.nightTheme
    if(darkTheme(options.theme))options.nightTheme=options.theme
    else options.dayTheme=options.theme
    if(!Object.hasOwn(fonts,options.face)&&!customFont.test(options.face))options.face=defaults.face
    return options
}
const mediaUrl=(path)=>'url("'+location.origin+'/'+path+'")'
export function backgroundStyle(theme){
    const dark=darkTheme(theme)
    if(customBackground.test(theme)){
        const paper=dark?'#1b2023':'#f9e7c9',ink=dark?'#f2ece1':'#27231d'
        const tint=dark?'#14191cbb':'#fff8e5b8'
        const image='linear-gradient('+tint+','+tint+'),'+mediaUrl('reading-media/background-'+theme)
        return {paper,ink,image,repeat:'no-repeat',size:'cover',dark}
    }
    const [,paper,ink,texture]=palette[theme]||palette.paper
    return {paper,ink,image:texture?mediaUrl('textures/'+texture+'.png'):'none',repeat:'repeat',size:'auto',dark}
}
function fontStyle(face){
    const builtin=fonts[face]
    if(builtin?.length===2)return {family:builtin[1],rule:''}
    const path=builtin?'fonts/'+face+'.ttf':'reading-media/font-'+face
    return {
        family:'"Readex Book",'+(builtin?.[1]||'serif'),
        rule:'@font-face{font-family:"Readex Book";src:'+mediaUrl(path)+';font-display:swap;'+
            (builtin?.[2]?'font-weight:400 800;':'')+'}',
    }
}
const prose='p:not(:is(.poem p,.stanza p,.verse p,.epigraph p,.cite p,.title p,.subtitle,.text-author,.date,blockquote p,li p,td p,th p,figcaption p))'
export function readerCss(settings,scroll,stageBackground=false){
    const {paper,ink,image,repeat,size,dark}=backgroundStyle(settings.theme)
    const {family,rule}=fontStyle(settings.face)
    const backdrop=stageBackground?'background:transparent!important;':
        'background-color:'+paper+'!important;background-image:'+image+'!important;background-size:'+size+
        '!important;background-position:center!important;background-repeat:'+repeat+'!important;'
    return rule+'html,body{-webkit-text-size-adjust:none!important;text-size-adjust:none!important} html{background:transparent!important;color-scheme:'+(dark?'dark':'light')+'} body{'+backdrop+'color:'+ink+'!important}'+
        (dark?'body :is(p,div,section,article,main,h1,h2,h3,h4,h5,h6,li,dt,dd,td,th,blockquote,pre,span,em,strong,b,i,small,sup,sub,code,figcaption,label):not(:is(svg *,math *)){color:inherit!important} body a:link,body a:visited{color:#a9d1e5!important}':'')+
        'body{font-family:'+family+'!important;font-size:'+settings.font+'px!important;line-height:'+settings.leading+'!important;overflow-wrap:anywhere;'+
        (scroll?'box-sizing:border-box!important;position:static!important;min-width:0!important;width:auto!important;max-width:100%!important;min-height:0!important;height:auto!important;margin:0!important;padding:'+settings.block+'px '+settings.inline+'px!important;':'')+'}'+
        (rule?'body :is(p,li,blockquote,h1,h2,h3,h4,h5,h6,td,th):not(:is(pre *,code *)){font-family:'+family+'!important}':'')+
        'p,li,blockquote,pre{orphans:2;widows:2;break-inside:auto!important}'+
        prose+'{text-indent:'+settings.indent+'em!important;margin-block:0 .28em!important;'+
        'text-align:'+(settings.align==='start'?'start':'justify')+'!important;text-align-last:start!important;'+
        'word-spacing:normal!important;white-space:normal!important;hyphens:auto!important;-webkit-hyphens:auto!important;hyphenate-limit-chars:6 3 3;}'+
        'img,svg,video,table{max-inline-size:100%!important} img{height:auto}'+
        'pre{white-space:pre-wrap!important;overflow-wrap:anywhere} td,th{overflow-wrap:anywhere;word-break:normal}'
}
