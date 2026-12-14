import test from 'node:test'
import assert from 'node:assert/strict'
import {suggestedSpeed,screenSeconds,scrollFrameDue,scrollStep,scrollMotion} from '../../app/src/main/assets/auto-reading.js'

test('auto-read uses 90% of the book median, then overall, then a cold-start pace',()=>{
    assert.equal(suggestedSpeed([240,260,650],[410,420]),234)
    assert.equal(suggestedSpeed([600],[300,320]),279)
    assert.equal(suggestedSpeed([],[600]),200)
})

test('page timing adapts to visible word count and manual speed',()=>{
    assert.equal(screenSeconds(150,300),30)
    assert.equal(screenSeconds(150,200),45)
    assert.equal(screenSeconds(75,300),15)
    assert.equal(screenSeconds(1,300),3)
    assert.equal(screenSeconds(0,200),30)
})

test('slow text moves on every frame across scroll commits and fractional pixel ratios',()=>{
    for(const hz of [30,60,90,120]){
        for(const density of [1,1.875,2.625,3]){
            // Simulate scrollTop quantization as well as a nonzero starting position.
            let y=1350
            const surface={
                get scrollTop(){return y},
                set scrollTop(value){y=1350+Math.round((value-1350)*density)/density}
            }
            const layer={style:{}}
            const motion=scrollMotion(surface,layer)
            for(let i=1;i<=hz*10;i++){
                const step=scrollStep(1000/hz,13,13)
                assert.ok(motion.move(step.pixels))
                const shift=parseFloat(layer.style.transform.split(',')[1])
                assert.ok(Math.abs(y-shift-1350-i*13/hz)<1e-6)
            }
            motion.finish()
            assert.ok(Math.abs(y-1480)<=.5/density)
            assert.equal(layer.style.transform,'')
            assert.equal(layer.style.willChange,'')
        }
    }
})

test('auto-scroll cuts 120 Hz draws in half while preserving distance and regular cadence',()=>{
    for(const [hz,drawRate] of [[30,30],[60,60],[75,75],[90,45],[120,60],[144,72]]){
        let last,draws=0,distance=0
        for(let i=0;i<=hz*10;i++){
            const now=i*1000/hz
            if(!scrollFrameDue(now,last))continue
            if(last!=null){
                const elapsed=now-last
                assert.ok(Math.abs(elapsed-1000/drawRate)<1e-6)
                distance+=scrollStep(elapsed,14,14).pixels
                draws++
            }
            last=now
        }
        assert.equal(draws,drawRate*10)
        assert.ok(Math.abs(distance-140)<1e-6)
    }
})

test('density changes ease in and a stalled frame cannot cause a large jump',()=>{
    const first=scrollStep(1000/120,14,18)
    assert.ok(first.speed>14&&first.speed<14.02)
    assert.ok(scrollStep(5000,14,14).pixels<.5)
    assert.equal(scrollStep(-1,14,14).pixels,0)
})

test('final fractional scroll is committed on pause and the end cannot run away',()=>{
    const surface={scrollTop:0},layer={style:{}}
    const motion=scrollMotion(surface,layer)
    motion.move(2.4)
    motion.finish()
    assert.equal(surface.scrollTop,2.4)
    const atBottom=scrollMotion({get scrollTop(){return 30},set scrollTop(_){}},layer)
    atBottom.move(8)
    atBottom.move(.1)
    assert.equal(atBottom.move(.1),false)
    atBottom.finish()
    assert.equal(layer.style.transform,'')
})

test('compositor motion preserves fractional progress on late ticks and partial pause',()=>{
    let y=200,now=0,current
    const density=1.875
    const surface={
        get scrollTop(){return y},
        set scrollTop(value){y=Math.round(value*density)/density},
        scrollHeight:5000,clientHeight:800
    }
    const layer={style:{},ownerDocument:{timeline:{get currentTime(){return now}}},
        animate(frames,options){
            assert.equal(options.easing,'linear')
            assert.equal(options.fill,'both')
            const start=-parseFloat(frames[0].transform.split(',')[1])
            assert.ok(Math.abs(y+start-(200+now*.014))<1e-6)
            current={get currentTime(){return now-this.startTime},cancel(){current=null}}
            return current
        }
    }
    const motion=scrollMotion(surface,layer)
    for(const delta of [500,512,730,510,550,600,520,560]){
        assert.ok(motion.animate(14))
        now+=delta
        assert.ok(Math.abs(motion.checkpoint()-delta*.014)<1e-6)
        assert.equal(current,null)
    }
    motion.animate(14)
    now+=247
    motion.finish()
    assert.equal(current,null)
    assert.ok(Math.abs(y-200-now*.014)<=.5/density)
    assert.equal(layer.style.willChange,'')
})

test('delayed compositor checkpoint cannot scroll past the last line',()=>{
    const layer={style:{},ownerDocument:{timeline:{currentTime:0}},animate:()=>({currentTime:6000,cancel(){}})}
    const surface={scrollHeight:920,clientHeight:800,scrollTop:115}
    const motion=scrollMotion(surface,layer)
    assert.ok(motion.animate(20))
    assert.equal(motion.checkpoint(),5)
    assert.equal(surface.scrollTop,120)
    assert.equal(motion.animate(20),false)
    motion.finish()
    assert.equal(surface.scrollTop,120)
})
