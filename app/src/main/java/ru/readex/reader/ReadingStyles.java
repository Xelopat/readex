package ru.readex.reader;

import android.content.Context;
import android.content.SharedPreferences;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.json.JSONException;
import org.json.JSONObject;

/** Styles are snapshots. A book override never owns gestures, timers or the day/night switch. */
final class ReadingStyles {
    static final String EXTRA="reading-style-book";
    private static final String GLOBAL="options", BOOK="style.book.", NAMED="style.named.";
    private static final String[] FIELDS={"dayTheme","nightTheme","textColorDay","textColorNight",
        "face","font","leading","indent","align","hyphenation","inline","block"};
    private final SharedPreferences prefs;

    ReadingStyles(Context context){
        this(context.getSharedPreferences("reading-options",Context.MODE_PRIVATE));
    }
    ReadingStyles(SharedPreferences prefs){this.prefs=prefs;}

    static String key(Book book,String entry){
        return BOOK+book.readerId()+(entry==null||entry.isEmpty()?"":"."+
            UUID.nameUUIDFromBytes(entry.getBytes(StandardCharsets.UTF_8)));
    }
    boolean local(String key){return key!=null&&key.startsWith(BOOK)&&prefs.contains(key);}

    private static JSONObject parse(String raw){
        try{return new JSONObject(raw);}
        catch(JSONException invalid){return new JSONObject();}
    }
    private static void put(JSONObject target,String key,Object value){
        try{target.put(key,value);}
        catch(JSONException impossible){throw new IllegalArgumentException(impossible);}
    }
    private static JSONObject snapshot(JSONObject source){
        JSONObject style=new JSONObject();
        for(String key:FIELDS)if(source.has(key))put(style,key,source.opt(key));
        return style;
    }
    static boolean night(JSONObject options){
        return options.optString("theme","paper").equals(options.optString("nightTheme","night"));
    }
    private static void overlay(JSONObject options,JSONObject style){
        boolean dark=night(options);
        for(String key:FIELDS)if(style.has(key))put(options,key,style.opt(key));
        put(options,"theme",dark?options.optString("nightTheme","night"):options.optString("dayTheme","paper"));
    }
    String active(Context context,String key){
        String base=ReadingSettingsActivity.activeOptions(context);
        if(!local(key))return base;
        JSONObject options=parse(base);
        overlay(options,parse(prefs.getString(key,"{}")));
        return options.toString();
    }

    void enable(String key,JSONObject current){
        if(key==null||!key.startsWith(BOOK)||local(key))return;
        prefs.edit().putString(GLOBAL,current.toString()).putString(key,"{}").apply();
    }
    void disable(String key,JSONObject current){
        if(!local(key))return;
        overlay(current,parse(prefs.getString(GLOBAL,"{}")));
        prefs.edit().remove(key).putString(GLOBAL,current.toString()).apply();
    }
    void store(String key,JSONObject current){
        SharedPreferences.Editor edit=prefs.edit();
        JSONObject global=current;
        if(local(key)){
            JSONObject shared=parse(prefs.getString(GLOBAL,"{}"));
            // Inherit later changes to every field the reader left at its global value.
            JSONObject changes=snapshot(current);
            for(String field:FIELDS){
                if(shared.has(field)&&shared.optString(field).equals(changes.optString(field)))
                    changes.remove(field);
            }
            edit.putString(key,changes.toString());
            global=parse(current.toString());
            overlay(global,shared);
        }
        edit.putString(GLOBAL,global.toString()).apply();
    }
    List<String> names(){
        List<String> result=new ArrayList<>();
        for(String key:prefs.getAll().keySet())if(key.startsWith(NAMED))result.add(key.substring(NAMED.length()));
        result.sort(String.CASE_INSENSITIVE_ORDER);
        return result;
    }
    void save(String name,JSONObject options){
        prefs.edit().putString(NAMED+name,snapshot(options).toString()).apply();
    }
    void apply(String name,JSONObject options){
        if(prefs.contains(NAMED+name))overlay(options,parse(prefs.getString(NAMED+name,"{}")));
    }
    void remove(String name){prefs.edit().remove(NAMED+name).apply();}
    boolean matches(String name,JSONObject options){
        JSONObject style=parse(prefs.getString(NAMED+name,"{}"));
        for(String field:FIELDS)if(!style.optString(field).equals(options.optString(field)))return false;
        return true;
    }
    // A user media file can be referenced by several snapshots, including
    // the global one hidden underneath the current book's settings.
    void forgetAsset(String field,String id,String fallback){
        SharedPreferences.Editor edit=prefs.edit();
        for(Map.Entry<String,?> entry:prefs.getAll().entrySet()){
            String key=entry.getKey();
            if(!(key.equals(GLOBAL)||key.startsWith(BOOK)||key.startsWith(NAMED)))continue;
            JSONObject style=parse(String.valueOf(entry.getValue()));
            if(!id.equals(style.optString(field)))continue;
            put(style,field,fallback);
            if(!"face".equals(field)&&id.equals(style.optString("theme")))put(style,"theme",fallback);
            edit.putString(key,style.toString());
        }
        edit.apply();
    }
}
