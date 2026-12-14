package ru.readex.reader;

import java.util.ArrayList;
import java.util.BitSet;

/** Playback and synthesis have different cursors because the next clip is prefetched. */
final class SentenceQueue<T> {
    private final ArrayList<T> parts=new ArrayList<>();
    private final BitSet starts=new BitSet();
    private int next, current=-1;

    void append(T part,boolean continuation,boolean history){
        if(!continuation||parts.isEmpty())starts.set(parts.size());
        parts.add(part);
        if(history)next=parts.size();
    }
    boolean isEmpty(){return next>=parts.size();}
    T peek(){return isEmpty()?null:parts.get(next);}
    int nextIndex(){return next;}
    void retry(int index){next=index;}
    T take(){return parts.get(next++);}
    void started(int index){current=index;}
    int target(boolean forward){
        if(current<0)return -1;
        int sentence=starts.previousSetBit(current);
        return forward?starts.nextSetBit(current+1):starts.previousSetBit(sentence-1);
    }
    T select(int index){
        current=next=index;
        return peek();
    }
    void clear(){
        parts.clear();
        starts.clear();
        next=0;
        current=-1;
    }
}
