package ru.readex.reader;

import java.util.ArrayList;

/** Audio-frame offsets for one synthesized clip, never wall-clock times. */
final class SpeechTiming {
    private final ArrayList<int[]> markers=new ArrayList<>();
    private int rate;
    private boolean frameFirst;

    void sampleRate(int hz){rate=hz;}

    void add(int start,int end,int frame){
        if(markers.size()<1024)markers.add(new int[]{start,end,frame});
    }

    // Some Android FileSynthesisCallback versions dispatch (frame,start,end).
    // Decide once per clip: the first marker alone can be ambiguous.
    void finish(int length){
        if(rate<=0){markers.clear();return;}
        if(!valid(length,0)){
            if(valid(length,1))frameFirst=true;
            else markers.clear();
        }
        if(markers.size()>1&&start(0)==0&&end(0)==length&&end(1)<length)markers.remove(0);
        if(markers.size()>1&&frame(0)==frame(markers.size()-1))markers.clear();
    }

    private boolean valid(int length,int first){
        int previous=-1;
        for(int[] m:markers){
            int frame=m[(first+2)%3];
            if(m[first]<0||m[first]>=m[first+1]||m[first+1]>length||frame<previous||frame<0)return false;
            previous=frame;
        }
        return true;
    }

    int start(int marker){return markers.get(marker)[frameFirst?1:0];}
    int end(int marker){return markers.get(marker)[frameFirst?2:1];}
    private int frame(int marker){return markers.get(marker)[frameFirst?0:2];}
    int at(int millis){
        long current=(long)millis*rate/1000;
        int lo=0,hi=markers.size();
        while(lo<hi){
            int mid=(lo+hi)>>>1;
            if(frame(mid)<=current)lo=mid+1;else hi=mid;
        }
        // During leading silence keep the first word, reserving -1 for untimed clips.
        return markers.isEmpty()?-1:Math.max(0,lo-1);
    }
    long nextDelay(int marker,int millis){
        if(marker+1>=markers.size())return 0;
        return Math.max(12,Math.min(300,(frame(marker+1)*1000L+rate-1)/rate-millis));
    }
}
