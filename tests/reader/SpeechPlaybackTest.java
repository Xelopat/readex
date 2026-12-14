package ru.readex.reader;

public final class SpeechPlaybackTest {
    private static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
    }

    public static void main(String[] args){
        SentenceQueue<String> queue=new SentenceQueue<>();
        queue.append("previous chapter",false,true);
        check(queue.isEmpty(),"history must not start playback");
        queue.append("first",false,false);
        queue.append("continued",true,false);
        queue.append("next",false,false);
        check(queue.take().equals("first"),"start at requested position");
        queue.started(1);
        queue.take();
        queue.retry(2);
        check(queue.take().equals("continued"),"settings change repeats only the prefetched clip");
        check(queue.target(false)==0&&queue.target(true)==3,"prefetch must not move playback");
        queue.started(2);
        check(queue.target(false)==0&&queue.target(true)==3,"long sentence is a single step");
        queue.select(queue.target(true));
        check(queue.target(true)==-1&&queue.target(false)==1,"paused at last sentence");
        queue.append("another batch",false,false);
        check(queue.target(true)==4,"new batch enables next");
        queue.select(queue.target(false));
        check(queue.take().equals("first"),"resume from selected sentence");
        queue.select(0);
        check(queue.target(false)==-1,"start of history");
        queue.clear();
        check(queue.isEmpty()&&queue.target(true)==-1&&queue.target(false)==-1,"new session");

        for(boolean frameFirst:new boolean[]{false,true}){
            SpeechTiming timing=new SpeechTiming();
            timing.sampleRate(22050);
            if(frameFirst){
                timing.add(0,0,3);
                timing.add(11025,4,8);
            }else{
                timing.add(0,3,0);
                timing.add(4,8,11025);
            }
            timing.finish(8);
            check(timing.at(499)==0&&timing.at(500)==1,"sample clock");
            check(timing.start(1)==4&&timing.end(1)==8,"UTF-16 offsets");
            check(timing.nextDelay(0,400)==100&&timing.nextDelay(1,500)==0,"next marker");
        }
        SpeechTiming delayed=new SpeechTiming();
        delayed.sampleRate(16000);
        delayed.add(0,3,4000);
        delayed.add(4,8,8000);
        delayed.finish(8);
        check(delayed.at(0)==0&&delayed.at(249)==0&&delayed.at(500)==1,"no phrase flash during lead-in");
        check(delayed.nextDelay(0,200)==300,"wake for second word");
        SpeechTiming phraseFirst=new SpeechTiming();
        phraseFirst.sampleRate(16000);
        phraseFirst.add(0,8,0);
        phraseFirst.add(0,3,400);
        phraseFirst.add(4,8,8000);
        phraseFirst.finish(8);
        check(phraseFirst.end(phraseFirst.at(0))==3,"ignore leading whole-phrase marker");
        for(int mode=0;mode<4;mode++){
            SpeechTiming timing=new SpeechTiming();
            if(mode!=0)timing.sampleRate(16000);
            if(mode!=1)timing.add(0,3,0);
            if(mode==2)timing.add(4,12,1000);
            if(mode==3)timing.add(4,8,0);
            timing.finish(8);
            check(timing.at(999)==-1&&timing.nextDelay(-1,999)==0,"phrase fallback "+mode);
        }
    }
}
