// The native reader keeps volume ids first and appends the queue id last.
// Keep those indices when showing only one of the two ways to continue.
export function continuations(volumes,queued){
    const choices=volumes.map((title,index)=>({title,index,kind:'volume'}))
    const actions=[]
    if(volumes.length)actions.push({kind:'volume',label:volumes.length>1?'choose_next_volume':'next_volume'})
    if(queued){
        choices.push({title:queued,index:volumes.length,kind:'queue'})
        actions.push({kind:'queue',label:volumes.length?'from_queue':'next_queued'})
    }
    const label=actions.length>1?'what_next':actions[0]?.label
    return {choices,actions,label}
}
