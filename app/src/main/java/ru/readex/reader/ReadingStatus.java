package ru.readex.reader;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collection;

final class ReadingStatus {
    private final SharedPreferences prefs;

    ReadingStatus(Context context){prefs=context.getSharedPreferences("reading-status",Context.MODE_PRIVATE);}

    int progress(String id){return prefs.getInt("progress:"+id,-1);}
    boolean isRead(String id){return prefs.getBoolean("read:"+id,false);}

    void saveProgress(String id,int value){
        if(value>=0&&value<=99&&progress(id)!=value)prefs.edit().putInt("progress:"+id,value).apply();
    }

    void setRead(Collection<String> ids,boolean read){
        SharedPreferences.Editor change=prefs.edit();
        for(String id:ids){
            if(read)change.putBoolean("read:"+id,true);
            else change.remove("read:"+id);
        }
        change.apply();
    }

    void remove(Collection<String> ids){
        SharedPreferences.Editor change=prefs.edit();
        for(String id:ids)change.remove("read:"+id).remove("progress:"+id);
        change.apply();
    }

    void listen(SharedPreferences.OnSharedPreferenceChangeListener listener){
        prefs.registerOnSharedPreferenceChangeListener(listener);
    }

    void unlisten(SharedPreferences.OnSharedPreferenceChangeListener listener){
        prefs.unregisterOnSharedPreferenceChangeListener(listener);
    }
}
