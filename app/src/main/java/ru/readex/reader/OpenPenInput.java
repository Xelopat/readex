package ru.readex.reader;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Log;

import io.github.davidallison.android.sdk.penremote.AirMotionEvent;
import io.github.davidallison.android.sdk.penremote.ButtonEvent;
import io.github.davidallison.android.sdk.penremote.SPenRemote;
import io.github.davidallison.android.sdk.penremote.SPenUnit;
import io.github.davidallison.android.sdk.penremote.SPenUnitManager;
import io.github.davidallison.android.sdk.penremote.SPenUnitType;

final class OpenPenInput implements ReadingPen.Input {
    private static final String TAG="ReadexPen";
    private final Activity activity;
    private final ReadingPen reader;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final SPenRemote remote=SPenRemote.INSTANCE;
    private SPenUnitManager manager;
    private SPenUnit buttonUnit,motionUnit;
    private int connectionGeneration,motionGeneration;
    private boolean connecting,listeningToMotion;

    static boolean isAvailable(Activity activity){
        if(!"samsung".equalsIgnoreCase(Build.MANUFACTURER))return false;
        try{
            activity.getPackageManager().getApplicationInfo("com.samsung.android.service.aircommand",0);
            return SPenRemote.INSTANCE.isFeatureEnabled(SPenRemote.Feature.FEATURE_TYPE_BUTTON);
        }catch(PackageManager.NameNotFoundException ignored){return false;}
        catch(Exception|LinkageError e){
            Log.w(TAG,"Unable to check S Pen capability",e);
            return false;
        }
    }

    OpenPenInput(Activity activity,ReadingPen reader){
        this.activity=activity;
        this.reader=reader;
    }

    @Override public void connect(boolean motion){
        int generation=++connectionGeneration;
        connecting=true;
        try{
            remote.setConnectionStateChangeListener(state->{
                if(state!=SPenRemote.ConnectionStateChangeListener.State.CONNECTED)main.post(()->{
                    if(generation==connectionGeneration)failed("S Pen connection lost: "+state);
                });
            });
            remote.connect(activity,new SPenRemote.ConnectionResultCallback(){
                @Override public void onSuccess(SPenUnitManager units){
                    main.post(()->{
                        if(generation==connectionGeneration)attach(units,motion,generation);
                    });
                }
                @Override public void onFailure(SPenRemote.ConnectionResultCallback.Error error){
                    main.post(()->{
                        if(generation==connectionGeneration)failed("S Pen connection error: "+error);
                    });
                }
            });
        }catch(Exception|LinkageError e){
            Log.w(TAG,"Unable to start S Pen Remote Open SDK",e);
            failed("S Pen could not connect");
        }
    }

    private void attach(SPenUnitManager units,boolean motion,int generation){
        try{
            if(motion&&!remote.isFeatureEnabled(SPenRemote.Feature.FEATURE_TYPE_AIR_MOTION)){
                failed("S Pen motion unavailable");return;
            }
            manager=units;
            buttonUnit=units.getUnit(SPenUnitType.TYPE_BUTTON);
            motionUnit=motion?units.getUnit(SPenUnitType.TYPE_AIR_MOTION):null;
            units.registerSPenEventListener(buttonUnit,event->{
                boolean down=new ButtonEvent(event).getAction()==ButtonEvent.ButtonAction.ACTION_DOWN;
                main.post(()->{
                    if(generation==connectionGeneration)reader.onButton(down);
                });
            });
            Log.i(TAG,"Open SDK connected to S Pen for "+(motion?"motion":"hold"));
        }catch(RemoteException|RuntimeException|LinkageError e){
            Log.w(TAG,"Unable to register S Pen button",e);
            failed("S Pen listener initialization failed");
        }
    }

    @Override public boolean listenToMotion(boolean enabled){
        if(manager==null||motionUnit==null)return false;
        if(enabled==listeningToMotion)return true;
        int generation=++motionGeneration;
        try{
            if(enabled){
                manager.registerSPenEventListener(motionUnit,event->{
                    float dy=new AirMotionEvent(event).getDeltaY();
                    main.post(()->{if(generation==motionGeneration)reader.onMotion(dy);});
                });
            }else manager.unregisterSpenEventListener(motionUnit);
            listeningToMotion=enabled;
            return true;
        }catch(RemoteException|RuntimeException|LinkageError e){
            Log.w(TAG,"Unable to change S Pen motion listener",e);
            return false;
        }
    }

    private void failed(String reason){
        Log.w(TAG,reason);
        disconnect();
        reader.unavailable();
    }

    @Override public void disconnect(){
        connectionGeneration++;
        listenToMotion(false);
        listeningToMotion=false;
        if(manager!=null&&buttonUnit!=null){
            try{manager.unregisterSpenEventListener(buttonUnit);}
            catch(RemoteException|RuntimeException|LinkageError e){Log.w(TAG,"Unable to unregister S Pen button",e);}
        }
        manager=null;
        buttonUnit=null;
        motionUnit=null;
        if(connecting){
            connecting=false;
            try{
                remote.setConnectionStateChangeListener(null);
                remote.disconnect(activity);
            }catch(Exception|LinkageError e){Log.w(TAG,"Unable to disconnect S Pen",e);}
        }
    }
}
