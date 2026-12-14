package ru.readex.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.system.StructStat;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** A discovery hint affects ordering only. Never use it to identify copies or transfer annotations. */
final class BookDiscovery {
    private final SharedPreferences dates;
    private final Map<String,Long> pending=new HashMap<>();

    BookDiscovery(Context context){
        dates=context.getSharedPreferences("library-discovery",Context.MODE_PRIVATE);
    }

    static void seed(Context context,Iterable<Book> catalog){
        BookDiscovery discovery=new BookDiscovery(context);
        if(discovery.dates.getBoolean("seeded",false))return;
        for(Book book:catalog){
            if(Thread.currentThread().isInterrupted())return;
            if(book.addedAt>0)discovery.record(book,book.addedAt);
        }
        discovery.save();
        discovery.dates.edit().putBoolean("seeded",true).apply();
    }

    Book record(Book book,long date){
        String key=key(book);
        if(key==null)return book.withAddedAt(date);
        long previous=pending.getOrDefault(key,dates.getLong(key,Long.MAX_VALUE));
        if(date<previous)pending.put(key,date);
        return book.withAddedAt(Math.min(date,previous));
    }

    void save(){
        if(pending.isEmpty())return;
        SharedPreferences.Editor change=dates.edit();
        pending.forEach(change::putLong);
        change.apply();
    }

    private static String key(Book book){
        if(!book.identity.startsWith("/"))return null;
        String type=Book.extension(book.name);
        if(type.equals("zip")||type.equals("fbz")||type.equals("epub")||type.equals("cbz")){
            try{return DiscoveryKey.archive(new File(book.identity));}
            catch(IOException|SecurityException|IllegalArgumentException ignored){}
        }
        StructStat stat=BookFolders.stat(book.identity,false);
        return stat==null?null:DiscoveryKey.file(stat.st_dev,stat.st_ino,stat.st_size,stat.st_mtime);
    }
}
