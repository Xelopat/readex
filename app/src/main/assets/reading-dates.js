// Called only for committed locations. Looking back at the ending or jumping
// through the book does not by itself start a new reading.
export function readingCycles(completed){
    let previous=null
    return (at,total,end,advance=true)=>{
        if(!Number.isFinite(at)||!(total>0))return null
        const start=previous
        previous=at
        const reread=completed&&advance&&start!=null&&start<Math.max(1,total*.05)&&
            at>start&&Math.floor(at)>Math.floor(start)&&at-start<=1.5
        if(reread)completed=false
        if(end&&!completed){
            completed=true
            return reread?'reread-finish':'finish'
        }
        return reread?'reread':null
    }
}
