import test from 'node:test'
import assert from 'node:assert/strict'
import {readingCycles} from '../../app/src/main/assets/reading-dates.js'

test('finishing, revisiting the end and reading again from the beginning',()=>{
    const observe=readingCycles(false)
    assert.equal(observe(0,100,false),null)
    assert.equal(observe(99,100,true),'finish')
    assert.equal(observe(98,100,false),null)
    assert.equal(observe(99,100,true),null)
    assert.equal(observe(0,100,false,false),null)
    assert.equal(observe(1,100,false),'reread')
    assert.equal(observe(2,100,false),null)
    assert.equal(observe(99,100,true),'finish')
})
test('restoring, jumping or scrubbing a completed book does not start another reading',()=>{
    const observe=readingCycles(true)
    assert.equal(observe(99,100,true),null)
    assert.equal(observe(0,100,false,false),null)
    assert.equal(observe(1,100,false,false),null)
    assert.equal(observe(51,100,false),null)
    assert.equal(observe(52,100,false),null)
})
test('a two-page book can be reread in one turn',()=>{
    const observe=readingCycles(true)
    assert.equal(observe(0,2,false),null)
    assert.equal(observe(1,2,true),'reread-finish')
    assert.equal(observe(1,2,true),null)
})
