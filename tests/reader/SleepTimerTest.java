package ru.readex.reader;

public final class SleepTimerTest {
    public static void main(String[] args){
        SleepTimer timer=new SleepTimer();
        long start=4_000_000_000L;
        if(timer.expired(start)||timer.crossesChapter(0,1))throw new AssertionError("initial state");
        for(int minutes:new int[]{15,30,45,60}){
            timer.set(minutes,start);
            long end=start+minutes*60_000L;
            if(timer.remaining(end-1)!=1||timer.expired(end-1)||!timer.expired(end)
                    ||!timer.expired(end+1)||timer.remaining(end+1)!=0)throw new AssertionError(minutes);
        }
        timer.set(15,start);
        timer.set(30,start+60_000);
        if(timer.expired(start+900_000)||timer.remaining(start+900_000)!=960_000)throw new AssertionError("restart");
        timer.set(SleepTimer.CHAPTER,start);
        if(timer.crossesChapter(3,3)||!timer.crossesChapter(3,4)||timer.expired(Long.MAX_VALUE))
            throw new AssertionError("chapter");
        timer.set(SleepTimer.OFF,start);
        if(timer.crossesChapter(3,4)||timer.expired(Long.MAX_VALUE))throw new AssertionError("disabled");
    }
}
