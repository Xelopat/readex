package ru.readex.reader;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;

import java.util.Collection;

final class BookEdits {
    private final SharedPreferences preferences;

    BookEdits(Context context){preferences=context.getSharedPreferences("book-edits",Context.MODE_PRIVATE);}

    Book apply(Book book){
        String value=preferences.getString(book.identity,null);
        if(value==null)return book;
        try{
            JSONArray fields=new JSONArray(value);
            return new Book(book.name,book.location,fields.getString(0),fields.getString(1),
                book.modified,book.size,book.fingerprint,fields.getString(2),fields.getDouble(3));
        }catch(JSONException ignored){return book;}
    }

    boolean has(String identity){return preferences.contains(identity);}

    boolean hasAny(Collection<String> identities){
        for(String identity:identities)if(has(identity))return true;
        return false;
    }

    void save(Collection<String> identities,String title,String author,String series,double volume){
        String value=new JSONArray().put(title).put(author).put(series).put((Object)volume).toString();
        SharedPreferences.Editor pending=preferences.edit();
        for(String identity:identities)pending.putString(identity,value);
        pending.apply();
    }

    void remove(Collection<String> identities){
        if(identities.isEmpty())return;
        SharedPreferences.Editor pending=preferences.edit();
        for(String identity:identities)pending.remove(identity);
        pending.apply();
    }
}
