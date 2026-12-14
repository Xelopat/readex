package ru.readex.reader;

import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.Icon;
import android.widget.Toast;
import org.json.*;
import java.io.IOException;
import java.util.*;

final class BookShortcuts {
    private static final String ACTION="ru.readex.reader.OPEN_PINNED_BOOK";
    static final String EXTRA="book-shortcut";
    private static final String PREFS="book-shortcuts";

    static boolean isShortcut(Intent intent){return ACTION.equals(intent.getAction());}

    static Pin prepare(Context context,Book source,Book display,CatalogRules rules){
        try{
            String id=BookContent.hashForOpening(context,source,"");
            Bitmap cover=BookCovers.load(context,display,rules);
            Icon icon=cover==null?Icon.createWithResource(context,R.mipmap.pochitay_open_book):
                Icon.createWithBitmap(Bitmap.createScaledBitmap(cover,Math.max(1,Math.min(192,
                    Math.round(192f*cover.getWidth()/cover.getHeight()))),192,true));
            Intent intent=new Intent(ACTION).setClassName(context,"ru.readex.reader.BookShortcut")
                .putExtra(EXTRA,id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP);
            ShortcutInfo info=new ShortcutInfo.Builder(context,"book-"+id).setIntent(intent)
                .setShortLabel(display.displayTitle()).setIcon(icon).build();
            return new Pin(id,source,info);
        }catch(IOException|RuntimeException failure){return null;}
    }
    static final class Pin {
        final String id;
        final Book source;
        final ShortcutInfo info;
        Pin(String id,Book source,ShortcutInfo info){this.id=id;this.source=source;this.info=info;}
        void request(Context context){
            ShortcutManager manager=context.getSystemService(ShortcutManager.class);
            try{
                if(manager!=null&&manager.isRequestPinShortcutSupported()){
                    remember(context,id,source);
                    for(ShortcutInfo pinned:manager.getPinnedShortcuts()){
                        if(info.getId().equals(pinned.getId())){
                            if(!manager.updateShortcuts(Collections.singletonList(info)))break;
                            Toast.makeText(context,R.string.shortcut_updated,Toast.LENGTH_SHORT).show();
                            return;
                        }
                    }
                    if(manager.requestPinShortcut(info,null))return;
                }
            }catch(RuntimeException unavailable){/* Launcher may change while the cover loads. */}
            Toast.makeText(context,R.string.shortcut_unavailable,Toast.LENGTH_LONG).show();
        }
    }

    static void remember(Context context,String id,Book book){
        context.getSharedPreferences(PREFS,0).edit().putString(id,book.json().toString()).apply();
    }
    static Book lookup(Context context,String id){
        // Never accept a path or URI supplied by another application.
        if(id==null||!id.matches("[0-9a-f]{64}"))return null;
        String raw=context.getSharedPreferences(PREFS,0).getString(id,null);
        if(raw==null)return null;
        try{return Book.read(new JSONArray(raw));}catch(JSONException invalid){return null;}
    }
    static Book resolve(Context context,String id,Book previous,List<Book> candidates,boolean picked){
        if(!picked&&matches(context,id,previous)){
            for(Book book:candidates)if(previous.location.equals(book.location))return book;
            return previous;
        }
        for(Book book:candidates){
            if(Thread.currentThread().isInterrupted())break;
            if(!picked&&book.location.equals(previous.location))continue;
            if(!Book.extension(book.name).equals(Book.extension(previous.name)))continue;
            if(book.size>=0&&previous.size>=0&&book.size!=previous.size)continue;
            if(matches(context,id,book))return book;
        }
        return null;
    }
    private static boolean matches(Context context,String id,Book book){
        try{return id.equals(BookContent.hashForOpening(context,book,""));}
        catch(IOException|RuntimeException unavailable){return false;}
    }
}
