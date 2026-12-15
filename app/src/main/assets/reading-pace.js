import {t} from './i18n.js'

const minimumSeconds=3
const idleSeconds=90
const idleSecondsWithoutHistory=60
const minimumPauseLimit=18
const idlePaceMultiplier=2.5
const sampleLimit=12
const speedSampleLimit=24
const plausibleSpeed=value=>Number.isFinite(value)&&value>=40&&value<=1000

function median(samples){
    const ordered=samples.slice().sort((a,b)=>a-b)
    const middle=Math.floor(ordered.length/2)
    return ordered.length%2?ordered[middle]:(ordered[middle-1]+ordered[middle])/2
}

export function readingSpeedSamples(values){
    return Array.isArray(values)?values.filter(plausibleSpeed).slice(-speedSampleLimit):[]
}

export function typicalReadingSpeed(samples){
    return samples.length>=2?median(samples):null
}

export function averageReadingSpeed(samples){
    return samples.length>=2?samples.reduce((sum,speed)=>sum+speed,0)/samples.length:null
}

// Iakovleva (2025), Figure 1: silent reading of simple Russian prose by 143 adults.
const readingBenchmark={mean:273,deviation:86}

export function readingPercentile(speed){
    if(!plausibleSpeed(speed))return null
    const z=(speed-readingBenchmark.mean)/readingBenchmark.deviation
    // Approximate the normal CDF. The study reports summary statistics, not individual scores.
    return .5*(1+Math.tanh(Math.sqrt(2/Math.PI)*(z+.044715*z**3)))
}

const wordSegmenter=typeof Intl.Segmenter==='function'?new Intl.Segmenter(undefined,{granularity:'word'}):null
export function countReadingWords(text){
    if(wordSegmenter&&/[\p{Script=Han}\p{Script=Hiragana}\p{Script=Katakana}\p{Script=Thai}]/u.test(text)){
        let count=0
        for(const word of wordSegmenter.segment(text))if(word.isWordLike)count++
        return count
    }
    return text.match(/[\p{L}\p{N}][\p{L}\p{N}\p{M}]*(?:[’'-][\p{L}\p{N}\p{M}]+)*/gu)?.length??0
}

// Use the two actual top-of-viewport anchors. Geometry alone treats an
// illustration or a chapter heading as a full screen of ordinary text.
export function wordsBetween(start,end){
    if(!start||!end||start.startContainer.ownerDocument!==end.startContainer.ownerDocument)return null
    try{
        const range=start.cloneRange()
        range.setEnd(end.startContainer,end.startOffset)
        if(range.collapsed)return 0
        const part=range.cloneContents()
        for(const block of part.querySelectorAll('p,br,li,div,h1,h2,h3,h4,h5,h6,blockquote,tr,td'))block.after(' ')
        return countReadingWords(part.textContent)
    }catch{return null}
}

// Count only visible reading intervals, with a bounded tail after the last input.
// Flushes never extend the idle deadline.
export class ActiveReadingTime {
    constructor(elapsed=0,journal=null){
        this.journal=journal
        this.elapsed=Number.isSafeInteger(elapsed)&&elapsed>=0?elapsed:0
        this.since=null
    }
    update(now,active,input=false,wallTime=Date.now()){
        if(this.since!=null){
            const before=Math.floor(this.elapsed)
            this.elapsed+=Math.max(0,Math.min(now,this.deadline)-this.since)
            // Attribute the bounded tail to its start, even if a suspended
            // WebView wakes up after midnight or the wall clock changes.
            this.journal?.interval(this.wallStart,Math.floor(this.elapsed)-before)
        }
        this.wallStart=wallTime
        if(active&&(this.since==null||input))this.deadline=now+60000
        this.since=active?now:null
        return Math.floor(this.elapsed)
    }
}

export function elapsedLabel(ms){
    const minutes=Math.floor(ms/60000)
    if(!minutes)return t('reading_elapsed_short')
    if(minutes<60)return t('reading_minutes',minutes)
    const hours=Math.floor(minutes/60)
    return minutes%60?t('reading_hours_minutes',hours,String(minutes%60).padStart(2,'0')):t('reading_hours',hours)
}

export class ReadingPace {
    constructor(samples=[]){
        this.samples=Array.isArray(samples)?samples.filter(n=>Number.isFinite(n)&&n>=minimumSeconds&&n<=idleSeconds).slice(-sampleLimit):[]
    }
    reset(){
        this.anchor=null
    }
    observe(at,now,moved,words,referenceSpeed,range){
        if(!Number.isFinite(at))return false
        const previous=this.anchor
        const anchor={at,now,words,range}
        if(!previous){this.anchor=anchor;return false}
        const distance=at-previous.at
        const seconds=(now-previous.now)/1000
        if(distance<-.1||distance>1.5){
            this.anchor=anchor
            return false
        }
        if(distance<.8)return false
        this.anchor=anchor
        if(!moved||seconds<minimumSeconds||seconds>idleSeconds)return false
        const exact=wordsBetween(previous.range,range)
        const wordsRead=exact??(Number.isFinite(words)&&Number.isFinite(previous.words)?words-previous.words:0)
        const expectedSeconds=wordsRead>0&&plausibleSpeed(referenceSpeed)?60*wordsRead/referenceSpeed:
            this.samples.length>=3?distance*median(this.samples):null
        const pauseLimit=expectedSeconds==null?idleSecondsWithoutHistory:
            Math.min(idleSeconds,Math.max(minimumPauseLimit,expectedSeconds*idlePaceMultiplier))
        if(seconds>pauseLimit)return false
        const pace=seconds/distance
        if(pace<minimumSeconds||pace>idleSeconds)return false
        this.samples.push(pace)
        if(this.samples.length>sampleLimit)this.samples.shift()
        const speed=60*wordsRead/seconds
        return {speed:plausibleSpeed(speed)?speed:null}
    }
    remaining(at,total){
        if(!Number.isFinite(at)||!Number.isFinite(total)||at>=total||this.samples.length<2)return null
        return (total-at)*median(this.samples)
    }
}

export function chapterSeconds(starts,at,words,speed,pace,bookSeconds){
    if(starts.length<2||!Number.isFinite(at)||at<starts[0].page||!(bookSeconds>0))return null
    let low=0,high=starts.length
    while(low<high){
        const mid=(low+high)>>>1
        if(starts[mid].page<=at)low=mid+1
        else high=mid
    }
    const next=starts[low]
    if(!next)return bookSeconds
    const seconds=speed>0&&Number.isFinite(words)&&Number.isFinite(next.word)&&next.word>words?
        60*(next.word-words)/speed:pace.remaining(at,next.page)
    return seconds>0?Math.min(seconds,bookSeconds):null
}

export function readingDuration(seconds){
    if(seconds<60)return t('reading_short_duration')
    const minutes=Math.ceil(seconds/60)
    const hours=Math.floor(minutes/60)
    const remaining=minutes%60
    return hours?(remaining?t('reading_hours_minutes',hours,remaining):t('reading_hours',hours)):t('reading_minutes',minutes)
}

export function readingTimeLabel(seconds){
    if(seconds==null)return t('reading_time_pending')
    if(seconds<60)return t('reading_under_minute')
    return t('reading_time_remaining',readingDuration(seconds))
}
