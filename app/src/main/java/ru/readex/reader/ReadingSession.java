package ru.readex.reader;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;

final class ReadingSession {
    private static final String ACTIVE_BOOK="active-book";
    private final SharedPreferences prefs;

    ReadingSession(Context context){
        prefs=context.getSharedPreferences("reading-session",Context.MODE_PRIVATE);
    }

    Book resumeFrom(Book recent){
        if(!prefs.contains(ACTIVE_BOOK))return recent;
        String saved=prefs.getString(ACTIVE_BOOK,"");
        if(saved.isEmpty())return recent;
        try{return Book.read(new JSONArray(saved));}
        catch(JSONException e){return recent;}
    }

    void enter(Book book){
        prefs.edit().putString(ACTIVE_BOOK,book==null?"":book.json().toString()).apply();
    }

    void leave(String location){
        Book active=resumeFrom(null);
        if(active==null||active.location.equals(location))enter(null);
    }
}
