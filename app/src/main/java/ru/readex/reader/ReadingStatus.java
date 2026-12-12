package ru.readex.reader;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collection;
import java.util.Iterator;
import java.util.Map;

final class ReadingStatus {
    private static final String PROGRESS="progress:", READ="read:";
    private final SharedPreferences prefs;

    ReadingStatus(Context context){prefs=context.getSharedPreferences("reading-status",Context.MODE_PRIVATE);}

    int progress(String id){return prefs.getInt(PROGRESS+id,-1);}
    boolean isRead(String id){return progress(id)==100||prefs.getBoolean(READ+id,false);}

    void saveProgress(String id,int value){
        if(value>=0&&value<=100&&(progress(id)!=value||prefs.contains(READ+id)))
            prefs.edit().putInt(PROGRESS+id,value).remove(READ+id).apply();
    }

    void markFinished(Collection<String> ids){
        SharedPreferences.Editor change=prefs.edit();
        for(String id:ids)change.putInt(PROGRESS+id,100).remove(READ+id);
        change.apply();
    }

    void remove(Collection<String> ids){
        SharedPreferences.Editor change=prefs.edit();
        for(String id:ids)change.remove(READ+id).remove(PROGRESS+id);
        change.apply();
    }

    JSONObject backup() throws JSONException {
        JSONObject records=new JSONObject();
        for(Map.Entry<String,?> entry:prefs.getAll().entrySet()){
            String key=entry.getKey();
            if(key.startsWith(PROGRESS)||key.startsWith(READ))records.put(key,entry.getValue());
        }
        return validateBackup(records);
    }

    static JSONObject validateBackup(JSONObject records) throws JSONException {
        for(Iterator<String> keys=records.keys();keys.hasNext();){
            String key=keys.next();
            Object value=records.get(key);
            if(key.startsWith(PROGRESS)&&key.length()>PROGRESS.length()&&value instanceof Integer){
                int progress=(Integer)value;
                if(progress>=0&&progress<=100)continue;
            }
            if(key.startsWith(READ)&&key.length()>READ.length()&&value instanceof Boolean)continue;
            throw new JSONException("Invalid reading status");
        }
        return records;
    }

    void restoreBackup(JSONObject records){
        SharedPreferences.Editor change=prefs.edit();
        for(Iterator<String> keys=records.keys();keys.hasNext();){
            String key=keys.next();
            if(key.startsWith(PROGRESS)){
                change.putInt(key,records.optInt(key));
                String read=READ+key.substring(PROGRESS.length());
                if(!records.has(read))change.remove(read);
            }else{
                change.putBoolean(key,records.optBoolean(key));
                String progress=PROGRESS+key.substring(READ.length());
                if(!records.has(progress))change.remove(progress);
            }
        }
        change.apply();
    }

    void listen(SharedPreferences.OnSharedPreferenceChangeListener listener){
        prefs.registerOnSharedPreferenceChangeListener(listener);
    }

    void unlisten(SharedPreferences.OnSharedPreferenceChangeListener listener){
        prefs.unregisterOnSharedPreferenceChangeListener(listener);
    }
}
