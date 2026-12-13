package ru.readex.reader;

/** One timer per speech session. Times are monotonic milliseconds, including time asleep. */
final class SleepTimer {
    static final int OFF=0, CHAPTER=-1;
    static final int[] OPTIONS={15,30,45,60,CHAPTER};
    private int mode=OFF;
    private long deadline;

    int mode(){return mode;}

    static int optionIndex(int value){
        for(int i=0;i<OPTIONS.length;i++)if(OPTIONS[i]==value)return i;
        return -1;
    }

    void set(int choice,long now){
        if(choice!=OFF&&optionIndex(choice)<0)return;
        mode=choice;
        deadline=choice>0?now+choice*60_000L:0;
    }

    long remaining(long now){return Math.max(0,deadline-now);}
    boolean expired(long now){return mode>0&&now>=deadline;}
    boolean crossesChapter(int previous,int next){return mode==CHAPTER&&previous!=next;}
}
