package ru.readex.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;

import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class CoverLoader {
    private static final class Result {
        final Bitmap bitmap;
        Result(Bitmap bitmap){this.bitmap=bitmap;}
    }
    private final Context context;
    private final ExecutorService worker=Executors.newFixedThreadPool(2);
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Map<String,List<WeakReference<ImageView>>> pending=new HashMap<>();
    private final LruCache<String,Result> cache=new LruCache<String,Result>(8*1024){
        @Override protected int sizeOf(String key,Result result){
            return result.bitmap==null?1:Math.max(1,result.bitmap.getByteCount()/1024);
        }
    };
    private boolean closed;

    CoverLoader(Context context){this.context=context.getApplicationContext();}

    void bind(ImageView image,Book book,CatalogRules rules){
        String key=book.location+"\n"+book.modified+":"+book.size;
        if(Book.extension(book.name).equals("zip"))key+="\n"+rules.extensions;
        image.setTag(key);
        display(image,null);
        if(closed||!BookCovers.supports(book))return;
        Result existing=cache.get(key);
        if(existing!=null){display(image,existing.bitmap);return;}
        WeakReference<ImageView> target=new WeakReference<>(image);
        List<WeakReference<ImageView>> waiting=pending.get(key);
        if(waiting!=null){waiting.add(target);return;}
        waiting=new ArrayList<>();
        waiting.add(target);
        pending.put(key,waiting);
        final String identity=key;
        worker.execute(()->{
            Result result=new Result(BookCovers.load(context,book,rules));
            main.post(()->{
                if(closed)return;
                cache.put(identity,result);
                List<WeakReference<ImageView>> views=pending.remove(identity);
                if(views==null)return;
                for(WeakReference<ImageView> reference:views){
                    ImageView view=reference.get();
                    if(view!=null&&identity.equals(view.getTag()))display(view,result.bitmap);
                }
            });
        });
    }
    private static void display(ImageView image,Bitmap bitmap){
        image.setImageBitmap(bitmap);
        image.setVisibility(bitmap==null?View.INVISIBLE:View.VISIBLE);
    }
    void close(){
        closed=true;
        worker.shutdownNow();
        main.removeCallbacksAndMessages(null);
        pending.clear();
        cache.evictAll();
    }
}
