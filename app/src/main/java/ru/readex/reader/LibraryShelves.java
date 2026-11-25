package ru.readex.reader;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.*;
import java.util.*;

final class LibraryShelves {
    private final SharedPreferences preferences;
    final Set<String> archive=new LinkedHashSet<>();
    final Map<String,Set<String>> groups=new LinkedHashMap<>();

    LibraryShelves(Context context){
        preferences=context.getSharedPreferences("library-shelves",Context.MODE_PRIVATE);
        try{
            loadSet(new JSONArray(preferences.getString("archive","[]")),archive);
            JSONObject stored=new JSONObject(preferences.getString("groups","{}"));
            for(Iterator<String> keys=stored.keys();keys.hasNext();){
                String key=keys.next();
                Set<String> members=new LinkedHashSet<>();
                loadSet(stored.getJSONArray(key),members);
                groups.put(key,members);
            }
        }catch(JSONException ignored){}
    }
    private static void loadSet(JSONArray data,Set<String> set) throws JSONException{
        for(int i=0;i<data.length();i++)set.add(data.getString(i));
    }
    String groupFor(String name){
        for(String key:groups.keySet())
            if(CatalogRules.normalize(key).equals(CatalogRules.normalize(name)))return key;
        return name;
    }
    void addTo(String group,Collection<String> keys){
        groups.computeIfAbsent(groupFor(group),key->new LinkedHashSet<>()).addAll(keys);
        save();
    }
    void forget(Collection<String> keys){
        archive.removeAll(keys);
        for(Set<String> group:groups.values())group.removeAll(keys);
        groups.values().removeIf(Set::isEmpty);
        save();
    }
    void removeFrom(String group,Collection<String> keys){
        Set<String> members=groups.get(group);
        if(members==null)return;
        members.removeAll(keys);
        if(members.isEmpty())groups.remove(group);
        save();
    }
    void save(){
        JSONObject stored=new JSONObject();
        try{
            for(Map.Entry<String,Set<String>> entry:groups.entrySet())
                stored.put(entry.getKey(),new JSONArray(entry.getValue()));
        }catch(JSONException impossible){
            throw new IllegalStateException(impossible);
        }
        preferences.edit().putString("archive",new JSONArray(archive).toString())
            .putString("groups",stored.toString()).apply();
    }
}
