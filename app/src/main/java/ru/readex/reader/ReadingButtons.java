package ru.readex.reader;

import android.hardware.input.InputManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.webkit.WebView;

import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;
import org.json.JSONException;
import org.json.JSONObject;

final class ReadingButtons implements InputManager.InputDeviceListener {
    static final String FORWARD_KEY="remoteForwardKey", BACK_KEY="remoteBackKey";
    private static final long HOLD_DELAY_MS=260;
    private static final int HOLD_SPEED=220;

    private final WebView web;
    private final InputManager input;
    private final BooleanSupplier canTurn,canScroll,canUseVolume;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Set<Long> captured=new HashSet<>();
    private final Runnable hold=this::startHold;
    private String volumeMode="system";
    private boolean volumeHold=true,scrolling;
    private Binding forward,back;
    private Long pressed;
    private int direction;
    private boolean usingVolume;

    ReadingButtons(WebView web,BooleanSupplier canTurn,BooleanSupplier canScroll,BooleanSupplier canUseVolume){
        this.web=web;
        input=web.getContext().getSystemService(InputManager.class);
        this.canTurn=canTurn;
        this.canScroll=canScroll;
        this.canUseVolume=canUseVolume;
    }

    void configure(JSONObject options){
        volumeMode=options.optString("volumeKeys","system");
        volumeHold=options.optBoolean("volumeHoldScroll",true);
        forward=Binding.read(options,FORWARD_KEY);
        back=Binding.read(options,BACK_KEY);
    }

    void resume(){input.registerInputDeviceListener(this,main);}

    void pause(){
        input.unregisterInputDeviceListener(this);
        loseFocus();
    }

    boolean dispatch(KeyEvent event){
        int deviceId=event.getDeviceId(), code=event.getKeyCode();
        long key=((long)deviceId<<32)|(code&0xffffffffL);
        if(event.getAction()==KeyEvent.ACTION_UP){
            if(!captured.remove(key))return false;
            if(pressed!=null&&pressed==key){
                boolean turn=!event.isCanceled()&&!scrolling&&canAct();
                cancel();
                if(turn)turnPage(direction);
            }
            return true;
        }
        if(event.getAction()!=KeyEvent.ACTION_DOWN)return false;
        if(captured.contains(key))return true;
        if(event.getRepeatCount()!=0||!canTurn.getAsBoolean())return false;

        int step=0;
        boolean volume=false;
        if(forward!=null&&forward.matches(event))step=1;
        else if(back!=null&&back.matches(event))step=-1;
        else if((code==KeyEvent.KEYCODE_VOLUME_UP||code==KeyEvent.KEYCODE_VOLUME_DOWN)&&canUseVolume.getAsBoolean()&&
                ("up-next".equals(volumeMode)||"down-next".equals(volumeMode))){
            step=(code==KeyEvent.KEYCODE_VOLUME_UP)=="up-next".equals(volumeMode)?1:-1;
            volume=true;
        }
        if(step==0)return false;
        captured.add(key);
        cancel();
        if((!volume||volumeHold)&&canScroll.getAsBoolean()){
            pressed=key;
            direction=step;
            usingVolume=volume;
            main.postDelayed(hold,HOLD_DELAY_MS);
        }else turnPage(step);
        return true;
    }

    void cancel(){
        main.removeCallbacks(hold);
        pressed=null;
        if(scrolling){
            scrolling=false;
            web.evaluateJavascript("globalThis.setButtonHold?.(0)",null);
        }
    }

    void loseFocus(){
        cancel();
        captured.clear();
    }

    private boolean canAct(){return canTurn.getAsBoolean()&&(!usingVolume||canUseVolume.getAsBoolean());}

    private void startHold(){
        if(pressed==null||!canAct()||!canScroll.getAsBoolean()){cancel();return;}
        scrolling=true;
        web.evaluateJavascript("globalThis.setButtonHold?.("+(direction*HOLD_SPEED)+")",null);
    }

    private void turnPage(int step){web.evaluateJavascript("globalThis.turnWithButton?.("+step+")",null);}

    @Override public void onInputDeviceAdded(int deviceId){}
    @Override public void onInputDeviceChanged(int deviceId){}
    @Override public void onInputDeviceRemoved(int deviceId){
        if(pressed!=null&&(int)(pressed>>32)==deviceId)cancel();
        captured.removeIf(key->(int)(key>>32)==deviceId);
    }

    static final class Binding {
        private final String descriptor;
        private final int code;
        private final String deviceName;

        private Binding(String descriptor,int code,String deviceName){
            this.descriptor=descriptor;
            this.code=code;
            this.deviceName=deviceName;
        }

        static Binding from(KeyEvent event){
            InputDevice device=event.getDevice();
            int code=event.getKeyCode();
            if(device==null||device.isVirtual()||Build.VERSION.SDK_INT>=29&&!device.isExternal()||
                code==KeyEvent.KEYCODE_UNKNOWN||code==KeyEvent.KEYCODE_BACK)return null;
            return new Binding(device.getDescriptor(),code,device.getName());
        }

        static Binding read(JSONObject options,String key){
            JSONObject value=options.optJSONObject(key);
            if(value==null)return null;
            String descriptor=value.optString("device");
            int code=value.optInt("code");
            return descriptor.isEmpty()||code<=0?null:new Binding(descriptor,code,value.optString("name"));
        }

        JSONObject options(){
            try{return new JSONObject().put("device",descriptor).put("code",code).put("name",deviceName);}
            catch(JSONException e){throw new IllegalStateException(e);}
        }

        boolean same(Binding other){return other!=null&&code==other.code&&descriptor.equals(other.descriptor);}

        boolean matches(KeyEvent event){
            if(code!=event.getKeyCode())return false;
            InputDevice device=event.getDevice();
            return device!=null&&descriptor.equals(device.getDescriptor());
        }

        String label(){
            String key=KeyEvent.keyCodeToString(code).replaceFirst("^KEYCODE_","").replace('_',' ');
            return deviceName.isEmpty()?key:deviceName+" · "+key;
        }
    }
}
