package ru.readex.reader;

import android.content.Context;
import android.content.SharedPreferences;
import java.time.ZonedDateTime;
import org.json.JSONException;
import org.json.JSONObject;

final class ReadingThemeSchedule {
    static final String ENABLED="themeScheduleEnabled", DARK_AT="themeDarkAt", LIGHT_AT="themeLightAt";
    static final int DEFAULT_DARK=22*60, DEFAULT_LIGHT=7*60;
    private static final String INTERVAL="interval", DARK="dark";

    private ReadingThemeSchedule(){}

    static boolean enabled(JSONObject options){return options.optBoolean(ENABLED)&&darkAt(options)!=lightAt(options);}

    static int darkAt(JSONObject options){return minutes(options,DARK_AT,DEFAULT_DARK);}

    static int lightAt(JSONObject options){return minutes(options,LIGHT_AT,DEFAULT_LIGHT);}

    private static int minutes(JSONObject options,String key,int fallback){
        int value=options.optInt(key,fallback);
        return value>=0&&value<1440?value:fallback;
    }

    static boolean darkAt(int dark,int light,int minute){
        if(dark==light)return false;
        return dark<light?minute>=dark&&minute<light:minute>=dark||minute<light;
    }

    // The local date and start of the active interval make an override expire even across midnight or app restarts.
    static String intervalAt(int dark,int light,ZonedDateTime now){
        int minute=now.getHour()*60+now.getMinute();
        int start=darkAt(dark,light,minute)?dark:light;
        long date=now.toLocalDate().toEpochDay()-(minute<start?1:0);
        return now.getZone().getId()+":"+date+":"+start;
    }

    private static SharedPreferences prefs(Context context){
        return context.getSharedPreferences("reading-theme-override",Context.MODE_PRIVATE);
    }

    static void clearOverride(Context context){
        if(prefs(context).contains(INTERVAL))prefs(context).edit().remove(INTERVAL).remove(DARK).apply();
    }

    static void override(Context context,JSONObject options,boolean dark){
        if(!enabled(options))return;
        ZonedDateTime now=ZonedDateTime.now();
        int start=darkAt(options),end=lightAt(options);
        if(dark==darkAt(start,end,now.getHour()*60+now.getMinute())){clearOverride(context);return;}
        prefs(context).edit().putString(INTERVAL,intervalAt(start,end,now)).putBoolean(DARK,dark).apply();
    }

    static boolean resolve(Context context,JSONObject options){
        if(!enabled(options))return false;
        ZonedDateTime now=ZonedDateTime.now();
        int start=darkAt(options),end=lightAt(options);
        boolean dark=darkAt(start,end,now.getHour()*60+now.getMinute());
        SharedPreferences override=prefs(context);
        String interval=override.getString(INTERVAL,null);
        if(interval!=null){
            if(interval.equals(intervalAt(start,end,now)))dark=override.getBoolean(DARK,dark);
            else clearOverride(context);
        }
        String theme=dark?options.optString("nightTheme","night"):options.optString("dayTheme","paper");
        if(theme.equals(options.optString("theme")))return false;
        try{options.put("theme",theme);}
        catch(JSONException e){throw new IllegalStateException(e);}
        return true;
    }
}
