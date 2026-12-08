package ru.readex.reader;

import android.app.Activity;
import android.os.SystemClock;
import android.webkit.WebView;
import android.widget.Toast;

import java.util.function.BooleanSupplier;

final class ReadingPen {
    interface Input {
        void connect(boolean motion);
        boolean listenToMotion(boolean enabled);
        void disconnect();
    }

    private enum Mode { OFF, HOLD, MOTION }

    static final int DEFAULT_HOLD_SPEED=160, MIN_HOLD_SPEED=40, MAX_HOLD_SPEED=480, HOLD_SPEED_STEP=10;
    static final int DEFAULT_MOTION_SENSITIVITY=100, MIN_MOTION_SENSITIVITY=50, MAX_MOTION_SENSITIVITY=250, MOTION_SENSITIVITY_STEP=25;
    private static final long HOLD_TAP_MS=180, HOLD_REPRESS_MS=350;
    private static final float MOTION_SCALE=320f;
    private static final float MOTION_DEAD_ZONE=.002f;
    private static final int MAX_FRAME_SCROLL=32;

    private final Activity context;
    private final WebView reader;
    private final BooleanSupplier canScroll;
    private final Input input;
    private final Runnable frame=this::scrollFrame;
    private Mode mode=Mode.OFF;
    private int holdSpeed=DEFAULT_HOLD_SPEED;
    private float motionScale=MOTION_SCALE;
    private boolean active,held,reverseHold,framePending;
    private long holdStarted,lastTapRelease=-1;
    private float pendingPixels;

    ReadingPen(Activity context,WebView reader,BooleanSupplier canScroll){
        this.context=context;
        this.reader=reader;
        this.canScroll=canScroll;
        input=OpenPenInput.isAvailable(context)?new OpenPenInput(context,this):null;
    }

    boolean isAvailable(){return input!=null;}

    void configure(String value,int speed,int sensitivity){
        holdSpeed=Math.max(MIN_HOLD_SPEED,Math.min(MAX_HOLD_SPEED,speed));
        motionScale=MOTION_SCALE*Math.max(MIN_MOTION_SENSITIVITY,Math.min(MAX_MOTION_SENSITIVITY,sensitivity))/100f;
        Mode next="hold".equals(value)?Mode.HOLD:"motion".equals(value)?Mode.MOTION:Mode.OFF;
        if(mode==next)return;
        disconnect();
        mode=next;
        connect();
    }

    void setActive(boolean value){
        if(active==value)return;
        active=value;
        if(active)connect();else disconnect();
    }

    private void connect(){
        if(active&&input!=null&&mode!=Mode.OFF)input.connect(mode==Mode.MOTION);
    }

    private void disconnect(){
        stopScroll();
        if(input!=null)input.disconnect();
    }

    void unavailable(){
        stopScroll();
        if(active&&mode!=Mode.OFF)
            Toast.makeText(context,context.getString(R.string.pen_unavailable),Toast.LENGTH_LONG).show();
    }

    void onButton(boolean down){
        if(!down){
            long now=SystemClock.uptimeMillis();
            boolean tap=held&&mode==Mode.HOLD&&!reverseHold&&now-holdStarted<HOLD_TAP_MS&&canScroll.getAsBoolean();
            if(held)stopScroll();
            if(tap)lastTapRelease=now;
            return;
        }
        if(held||!active||mode==Mode.OFF||!canScroll.getAsBoolean())return;
        held=true;
        if(mode==Mode.MOTION){
            if(!input.listenToMotion(true))unavailable();
        }else{
            holdStarted=SystemClock.uptimeMillis();
            reverseHold=lastTapRelease>=0&&holdStarted-lastTapRelease<=HOLD_REPRESS_MS;
            lastTapRelease=-1;
            reader.evaluateJavascript("globalThis.setPenHold?.("+(reverseHold?-holdSpeed:holdSpeed)+")",null);
        }
    }

    void onMotion(float dy){
        if(!held||mode!=Mode.MOTION||!Float.isFinite(dy)||Math.abs(dy)<MOTION_DEAD_ZONE)return;
        pendingPixels=Math.max(-MAX_FRAME_SCROLL,Math.min(MAX_FRAME_SCROLL,pendingPixels+dy*motionScale));
        if(Math.abs(pendingPixels)>=1)requestFrame();
    }

    void stopScroll(){
        boolean stopMotion=held&&mode==Mode.MOTION;
        if(held&&mode==Mode.HOLD)reader.evaluateJavascript("globalThis.setPenHold?.(0)",null);
        held=false;
        reverseHold=false;
        lastTapRelease=-1;
        pendingPixels=0;
        framePending=false;
        reader.removeCallbacks(frame);
        if(stopMotion&&input!=null)input.listenToMotion(false);
    }

    private void requestFrame(){
        if(framePending)return;
        framePending=true;
        reader.postOnAnimation(frame);
    }

    private void scrollFrame(){
        framePending=false;
        if(!held)return;
        if(!canScroll.getAsBoolean()){stopScroll();return;}
        int pixels=(int)pendingPixels;
        if(pixels!=0){
            pendingPixels-=pixels;
            reader.evaluateJavascript("globalThis.scrollWithPen?.("+pixels+")",null);
        }
    }
}
