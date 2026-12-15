import test from 'node:test'
import assert from 'node:assert/strict'
import {continuations} from '../../app/src/main/assets/reading-next.js'

test('no continuation adds no end controls',()=>{
    assert.deepEqual(continuations([],''),{actions:[],choices:[],label:undefined})
})
test('one continuation keeps a direct, specific label',()=>{
    const volume=continuations(['Second'],'')
    const queue=continuations([],'Elsewhere')
    assert.equal(volume.label,'next_volume')
    assert.equal(queue.label,'next_queued')
    assert.deepEqual(queue.choices,[{title:'Elsewhere',index:0,kind:'queue'}])
})
test('series and queue have separate actions with stable native indices',()=>{
    for(const volumes of [['Next'],['Candidate A','Candidate B']]){
        const {actions,choices,label}=continuations(volumes,'Other')
        assert.equal(label,'what_next')
        assert.deepEqual(actions.map(action=>action.kind),['volume','queue'])
        assert.equal(actions[0].label,volumes.length===1?'next_volume':'choose_next_volume')
        assert.deepEqual(choices.filter(c=>c.kind==='queue'),[{title:'Other',index:volumes.length,kind:'queue'}])
        assert.deepEqual(choices.map(c=>c.title),[...volumes,'Other'])
    }
})
