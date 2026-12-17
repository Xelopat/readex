package ru.readex.reader;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collection;
import java.util.function.Function;

final class BookEdits {
    private final SharedPreferences preferences;

    BookEdits(Context context){preferences=context.getSharedPreferences("book-edits",Context.MODE_PRIVATE);}

    Book apply(Book book){
        if(!preferences.contains(book.identity))return book;
        JSONObject fields=fields(book.identity);
        return new Book(book.name,book.location,fields.optString("title",book.title),fields.optString("author",book.author),
            book.modified,book.size,book.fingerprint,fields.optString("series",book.series),fields.optDouble("volume",book.volume),
            fields.optString("seriesKey"),book.addedAt);
    }

    private JSONObject fields(String identity){
        String value=preferences.getString(identity,null);
        if(value==null)return new JSONObject();
        try{
            if(value.startsWith("[")){
                JSONArray old=new JSONArray(value);
                return new JSONObject().put("title",old.getString(0)).put("author",old.getString(1))
                    .put("series",old.getString(2)).put("volume",old.getDouble(3));
            }
            return new JSONObject(value);
        }catch(JSONException ignored){return new JSONObject();}
    }

    JSONObject transferFields(String identity){return fields(identity);}

    boolean restoreTransferFields(String identity,JSONObject incoming){
        if(incoming.length()==0)return false;
        if(preferences.contains(identity))return !fields(identity).toString().equals(incoming.toString());
        preferences.edit().putString(identity,incoming.toString()).apply();
        return false;
    }

    boolean hasDisplayEdits(String identity){
        if(!preferences.contains(identity))return false;
        JSONObject fields=fields(identity);
        return fields.has("title")||fields.has("author");
    }

    boolean hasAny(Collection<String> identities){
        for(String identity:identities){
            JSONObject data=fields(identity);
            if(data.has("title")||data.has("author")||data.has("series"))return true;
        }
        return false;
    }

    // A cross-author grouping key belongs to Tapex. All bibliographic fields
    // that reached the file must be read back from it after a rescan.
    void persisted(String identity,String key,boolean seriesOnly){
        JSONObject data=seriesOnly?fields(identity):new JSONObject();
        data.remove("series");data.remove("volume");data.remove("seriesKey");
        try{if(!key.isEmpty())data.put("seriesKey",key);}
        catch(JSONException impossible){throw new AssertionError(impossible);}
        if(data.length()==0)preferences.edit().remove(identity).apply();
        else preferences.edit().putString(identity,data.toString()).apply();
    }

    void save(Collection<String> identities,String title,String author,String series,double volume,String seriesKey){
        try{
            String value=new JSONObject().put("title",title).put("author",author).put("series",series)
                .put("volume",volume).put("seriesKey",seriesKey).toString();
            store(identities,identity->value);
        }catch(JSONException impossible){throw new IllegalStateException(impossible);}
    }

    void saveSeries(Collection<String> identities,String series,String seriesKey){
        store(identities,identity->{
            JSONObject fields=fields(identity);
            try{
                fields.put("series",series).put("seriesKey",seriesKey);
                return fields.toString();
            }catch(JSONException impossible){throw new IllegalStateException(impossible);}
        });
    }

    private void store(Collection<String> identities,Function<String,String> value){
        SharedPreferences.Editor pending=preferences.edit();
        for(String identity:identities)pending.putString(identity,value.apply(identity));
        pending.apply();
    }

    void remove(Collection<String> identities){
        if(identities.isEmpty())return;
        SharedPreferences.Editor pending=preferences.edit();
        for(String identity:identities)pending.remove(identity);
        pending.apply();
    }
}
