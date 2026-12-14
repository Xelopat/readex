import {typicalReadingSpeed} from './reading-pace.js'
import {t} from './i18n.js'

export function suggestedSpeed(book,overall){
    const measured=typicalReadingSpeed(book)??typicalReadingSpeed(overall)
    return measured==null?200:Math.round(measured*.9)
}

export function screenSeconds(words,wpm){
    // Leave time for a title or illustration even on a nearly empty page.
    return Math.max(3,60*(words>0?words:100)/wpm)
}

// Keep the viewport on real scroll coordinates for bookmarks, chapter loading
// and resume. Between commits only the content layer moves, at subpixel precision.
export function scrollMotion(surface,layer){
    let shift=0,stalled=0,animation,rate,duration
    // A transform animation runs on the compositor between position saves.
    // Use its own time, including on pause, instead of assuming that timers
    // have fired on schedule.
    function sample(){
        if(!animation)return 0
        const elapsed=Math.min(duration,Math.max(0,animation.currentTime??0))
        const distance=elapsed*rate
        shift+=distance
        animation.cancel()
        animation=null
        return distance
    }
    layer.style.willChange='transform'
    function commit(){
        const before=surface.scrollTop
        surface.scrollTop=before+shift
        // WebView snaps scrollTop to device pixels. Keep its actual rounding
        // error in the transform, including on fractional-density displays.
        const moved=surface.scrollTop-before
        shift-=moved
        return moved>0
    }
    return {
        animate:typeof layer.animate==='function'?velocity=>{
            rate=velocity/1000
            const left=surface.scrollHeight-surface.clientHeight-surface.scrollTop-shift
            if(left<=0)return false
            // Leave headroom for delayed callbacks but never run past the end.
            duration=Math.min(2400,left/rate)
            const transform=y=>'translate3d(0,'+(-y)+'px,0)'
            animation=layer.animate([
                {transform:transform(shift)},
                {transform:transform(shift+rate*duration)}
            ],{duration,fill:'both',easing:'linear'})
            // Align successive segments to the same frame clock, avoiding a
            // one-frame hold each time the scroll position is committed.
            animation.startTime=layer.ownerDocument.timeline.currentTime
            return true
        }:null,
        checkpoint(){
            const distance=sample()
            if(!commit()&&shift>=1)return null
            return distance
        },
        move(delta){
            shift+=delta
            if(shift>=8){
                if(commit())stalled=0
                else if(++stalled>=3)return false
            }
            layer.style.transform='translate3d(0,'+(-shift)+'px,0)'
            return true
        },
        finish(){
            sample()
            commit()
            layer.style.transform=''
            layer.style.willChange=''
        }
    }
}

// Some WebViews keep delivering 120 Hz callbacks despite the window hint.
// Skip the intervening callback, retaining its elapsed time for the next step.
// A little tolerance avoids skipping frames on 60/75 Hz screens.
export function scrollFrameDue(now,last){
    return last==null||now-last>=12.5
}

export function scrollStep(elapsed,speed,target){
    // Ease toward the new text density. Never rush to catch up after a stall.
    const dt=Math.max(0,Math.min(elapsed,34))/1000
    const next=speed+(target-speed)*(1-Math.exp(-dt/2))
    return {pixels:dt*(speed+next)/2,speed:next}
}

export function createAutoReading({preferences,save,context,screenWords,ready,end,prepare,beginScroll,turn,started,stopped,show}){
    const $=id=>document.getElementById(id)
    const panel=$('auto-settings'),slider=$('auto-speed'),pause=$('auto-pause')
    const options={...preferences}
    let active=false,mode,unit,suggested,source,speed
    let motion,frame,timer,deadline,duration,remaining=1,session=0,waiting=false
    const seconds=()=>unit==='seconds'?speed:screenSeconds(screenWords(),speed)
    function paint(){
        const manual=options[unit]!=null
        speed=manual?options[unit]:suggested
        slider.value=speed
        $('auto-less').disabled=speed<=+slider.min
        $('auto-more').disabled=speed>=+slider.max
        const value=unit==='seconds'?t('auto_seconds',speed):t('reading_speed',speed)
        $('auto-value').textContent=value
        slider.setAttribute('aria-valuetext',value)
        $('auto-default').setAttribute('aria-pressed',String(!manual))
        $('auto-source').textContent=manual?t('auto_manual'):source
        for(const button of panel.querySelectorAll('[data-mode]'))
            button.setAttribute('aria-pressed',String(button.dataset.mode===mode))
        $('auto-start').disabled=end()
        $('auto-start').textContent=t(end()?'auto_end':panel.dataset.paused==='true'?'auto_resume':'auto_start')
    }
    function open(paused=false){
        const {pagesOnly,images,book,overall,pageSeconds}=context()
        mode=pagesOnly||options.mode==='pages'?'pages':'scroll'
        $('auto-modes').hidden=pagesOnly
        unit=images?'seconds':'wpm'
        slider.min=images?3:30
        slider.max=images?180:1000
        suggested=images?Math.min(180,Math.max(3,Math.round((pageSeconds??27)/.9))):suggestedSpeed(book,overall)
        source=t(images?(pageSeconds?'auto_page_pace':'auto_initial'):
            typicalReadingSpeed(book)?'auto_book':typicalReadingSpeed(overall)?'auto_overall':'auto_initial')
        if(!Number.isInteger(options[unit])||options[unit]<+slider.min||options[unit]>+slider.max)delete options[unit]
        panel.dataset.paused=String(paused)
        $('auto-stop').hidden=!paused
        $('auto-hint').hidden=paused
        $('auto-title').textContent=t(paused?'auto_paused':'auto_reading')
        if(!paused)remaining=1
        paint()
        show(panel)
    }
    function stop(){
        if(!active)return
        session++
        active=false
        waiting=false
        clearTimeout(timer)
        cancelAnimationFrame(frame)
        motion?.finish()
        motion=null
        pause.hidden=true
        stopped()
    }
    function pauseReading(){
        if(!active)return false
        remaining=mode==='pages'&&deadline&&!waiting?Math.max(.1,(deadline-performance.now())/duration):1
        stop()
        open(true)
        return true
    }
    function schedulePage(){
        if(!active)return
        if(!ready()||end()){stop();return}
        duration=seconds()*1000
        const delay=Math.max(1000,duration*remaining)
        remaining=1
        deadline=performance.now()+delay
        timer=setTimeout(()=>{
            if(!ready()||end()){stop();return}
            waiting=true
            timer=setTimeout(stop,8000)
            turn()
        },delay)
    }
    function turned(changed){
        if(!waiting)return
        waiting=false
        clearTimeout(timer)
        if(!changed){stop();return}
        schedulePage()
    }
    function runScroll(){
        const height=$('stage').clientHeight
        let last,velocity=height/seconds(),target=velocity,distance=0
        motion=beginScroll()
        const updateTarget=()=>{
            if(distance<height/3)return
            distance=0
            // A few lines next to an illustration must not accelerate the
            // whole viewport several times over.
            target=Math.max(velocity*.8,Math.min(velocity*1.25,height/seconds()))
        }
        if(motion.animate){
            const checkpoint=now=>{
                if(!ready()||end()){stop();return}
                if(last!=null){
                    const moved=motion.checkpoint()
                    if(moved==null||end()){stop();return}
                    distance+=moved
                    updateTarget()
                    velocity+=(target-velocity)*(1-Math.exp(-(now-last)/2000))
                }
                last=now
                if(!motion.animate(velocity)){stop();return}
                timer=setTimeout(()=>{frame=requestAnimationFrame(checkpoint)},1000)
            }
            frame=requestAnimationFrame(checkpoint)
            return
        }
        const tick=now=>{
            if(!scrollFrameDue(now,last)){
                frame=requestAnimationFrame(tick)
                return
            }
            if(!ready()||end()){stop();return}
            const step=scrollStep(now-(last??now),velocity,target)
            last=now
            velocity=step.speed
            if(!motion.move(step.pixels)){stop();return}
            distance+=step.pixels
            updateTarget()
            frame=requestAnimationFrame(tick)
        }
        frame=requestAnimationFrame(tick)
    }
    async function start(){
        if(active||end())return
        if(!context().pagesOnly)options.mode=mode
        save(options)
        panel.close()
        const current=++session
        active=true
        pause.hidden=false
        deadline=0
        started()
        try{
            await prepare(mode)
            if(current!==session)return
            if(!ready()||end()){stop();return}
            if(mode==='pages')schedulePage()
            else runScroll()
        }catch(error){
            if(current===session)stop()
            console.warn(error)
        }
    }
    for(const button of panel.querySelectorAll('[data-mode]'))button.onclick=()=>{
        if(mode!==button.dataset.mode)remaining=1
        mode=button.dataset.mode
        paint()
    }
    function adjust(value){
        options[unit]=Math.min(+slider.max,Math.max(+slider.min,value))
        paint()
    }
    $('auto-less').onclick=()=>adjust(speed-(unit==='seconds'?1:5))
    $('auto-more').onclick=()=>adjust(speed+(unit==='seconds'?1:5))
    slider.oninput=()=>adjust(unit==='seconds'?+slider.value:Math.round(+slider.value/5)*5)
    $('auto-default').onclick=()=>{delete options[unit];paint()}
    $('auto-start').onclick=start
    pause.onclick=stop
    $('auto-menu').onclick=()=>active?stop():open()
    return {
        get active(){return active},
        get scrolling(){return active&&mode==='scroll'},
        stop,pauseReading,turned
    }
}
