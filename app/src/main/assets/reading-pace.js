import {t} from './i18n.js'

const minimumSeconds=3
const idleSeconds=90
const sampleLimit=12

export class ReadingPace {
    constructor(samples=[]){
        this.samples=Array.isArray(samples)?samples.filter(n=>Number.isFinite(n)&&n>=minimumSeconds&&n<=idleSeconds).slice(-sampleLimit):[]
    }
    reset(){
        this.anchor=null
    }
    observe(at,now,moved){
        if(!Number.isFinite(at))return false
        if(!this.anchor){this.anchor={at,now};return false}
        const distance=at-this.anchor.at
        const seconds=(now-this.anchor.now)/1000
        if(distance<-.1||distance>1.5){
            this.anchor={at,now}
            return false
        }
        if(distance<.8)return false
        this.anchor={at,now}
        if(!moved||seconds<minimumSeconds||seconds>idleSeconds)return false
        const pace=seconds/distance
        if(pace<minimumSeconds||pace>idleSeconds)return false
        this.samples.push(pace)
        if(this.samples.length>sampleLimit)this.samples.shift()
        return true
    }
    remaining(at,total){
        if(!Number.isFinite(at)||!Number.isFinite(total)||at>=total||this.samples.length<2)return null
        const ordered=this.samples.slice().sort((a,b)=>a-b)
        const middle=Math.floor(ordered.length/2)
        const rate=ordered.length%2?ordered[middle]:(ordered[middle-1]+ordered[middle])/2
        return (total-at)*rate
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
