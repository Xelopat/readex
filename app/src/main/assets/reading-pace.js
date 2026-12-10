import {t} from './i18n.js'

const minimumSeconds=3
const idleSeconds=90
const idleSecondsWithoutHistory=60
const minimumPauseLimit=45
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

export class ReadingPace {
    constructor(samples=[]){
        this.samples=Array.isArray(samples)?samples.filter(n=>Number.isFinite(n)&&n>=minimumSeconds&&n<=idleSeconds).slice(-sampleLimit):[]
    }
    reset(){
        this.anchor=null
    }
    observe(at,now,moved,words,referenceSpeed){
        if(!Number.isFinite(at))return false
        const previous=this.anchor
        if(!previous){this.anchor={at,now,words};return false}
        const distance=at-previous.at
        const seconds=(now-previous.now)/1000
        if(distance<-.1||distance>1.5){
            this.anchor={at,now,words}
            return false
        }
        if(distance<.8)return false
        this.anchor={at,now,words}
        if(!moved||seconds<minimumSeconds)return false
        const wordsRead=Number.isFinite(words)&&Number.isFinite(previous.words)?words-previous.words:0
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

export function readingTimeLabel(seconds){
    if(seconds==null)return t('reading_time_pending')
    const minutes=Math.ceil(seconds/60)
    if(seconds<60)return t('reading_under_minute')
    const hours=Math.floor(minutes/60)
    const remaining=minutes%60
    const duration=hours?(remaining?t('reading_hours_minutes',hours,remaining):t('reading_hours',hours)):t('reading_minutes',minutes)
    return t('reading_time_remaining',duration)
}
