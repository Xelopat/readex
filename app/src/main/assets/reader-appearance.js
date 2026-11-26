const palette={
    paper:['#f9e7c9','#27231d','paper'],
    linen:['#f0ecde','#27231d','linen'],
    white:['#fff','#242a2e'],
    night:['#1b2023','#e9e2d6','night'],
}
const defaults={flow:'pages',theme:'paper',dayTheme:'paper',face:'sans',font:18,leading:1.4,indent:1.25,align:'justify',inline:12,block:9,guard:true}
const fonts={sans:'system-ui,sans-serif',serif:'"Noto Serif",serif',mono:'monospace'}
const ranges={font:[14,40],leading:[1.2,2],inline:[0,36],block:[0,32],indent:[0,2]}
export const layoutSettings=Object.keys(ranges)

export function normalizeOptions(values){
    const options={...defaults,...values}
    for(const field of layoutSettings){
        const [min,max]=ranges[field]
        const value=Number(options[field]??defaults[field])
        options[field]=Number.isFinite(value)?Math.min(max,Math.max(min,value)):defaults[field]
    }
    if(!Object.hasOwn(palette,options.theme))options.theme=defaults.theme
    if(options.theme!=='night')options.dayTheme=options.theme
    else if(options.dayTheme==='night'||!Object.hasOwn(palette,options.dayTheme))options.dayTheme=defaults.dayTheme
    if(!Object.hasOwn(fonts,options.face))options.face=defaults.face
    return options
}
const prose='p:not(:is(.poem p,.stanza p,.verse p,.epigraph p,.cite p,.title p,.subtitle,.text-author,.date,blockquote p,li p,td p,th p,figcaption p))'
export function readerCss(settings,scroll){
    const [paper,ink,texture]=palette[settings.theme]||palette.paper
    const background=paper+(texture?' url("'+location.origin+'/textures/'+texture+'.png") repeat':'')
    return 'html,body{-webkit-text-size-adjust:none!important;text-size-adjust:none!important} html{background:transparent!important} body{background:'+background+'!important;color:'+ink+'!important}'+
        'body{font-family:'+fonts[settings.face]+'!important;font-size:'+settings.font+'px!important;line-height:'+settings.leading+'!important;overflow-wrap:anywhere;'+
        (scroll?'box-sizing:border-box!important;position:static!important;min-width:0!important;width:auto!important;max-width:100%!important;min-height:0!important;height:auto!important;margin:0!important;padding:'+settings.block+'px '+settings.inline+'px!important;':'')+'}'+
        'p,li,blockquote,pre{orphans:2;widows:2;break-inside:auto!important}'+
        prose+'{text-indent:'+settings.indent+'em!important;margin-block:0 .28em!important;'+
        'text-align:'+(settings.align==='start'?'start':'justify')+'!important;text-align-last:start!important;'+
        'word-spacing:normal!important;white-space:normal!important;hyphens:auto!important;-webkit-hyphens:auto!important;hyphenate-limit-chars:6 3 3;}'+
        'img,svg,video,table{max-inline-size:100%!important} img{height:auto}'+
        'pre{white-space:pre-wrap!important;overflow-wrap:anywhere} td,th{overflow-wrap:anywhere;word-break:normal}'
}
