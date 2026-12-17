package ru.readex.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.content.SharedPreferences;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** One preferred illustration for both share sheets, independent of the current palette. */
final class CardDesign {
    static final CardDesign FOX=new CardDesign("fox",R.drawable.year_fox,R.string.year_fox,0xff3c291d,0xff884425);
    static final CardDesign HILLS=new CardDesign("hills",R.drawable.year_hills,R.string.year_hills,0xff303b40,0xff805030);
    static final CardDesign COAST=new CardDesign("coast",R.drawable.year_coast,R.string.year_coast,0xff243e40,0xff8b422d);
    static final CardDesign WINDOW=new CardDesign("window",R.drawable.year_window,R.string.year_window,0xff453027,0xff69522e);

    private static final String STORE="illustrated-cards",KEY="design";
    static final CardCatalog.Album[] ALBUMS=CardCatalog.Album.values();
    static final int BUILTIN=0,PHOTOS=ALBUMS.length+1;
    final File photo;
    final CardCatalog.Entry download;
    final String id;
    final int drawable,label,ink,accent;

    CardDesign(String id,int drawable,int label,int ink,int accent){
        download=null;
        this.photo=null;
        this.id=id;
        this.drawable=drawable;
        this.label=label;
        this.ink=ink;
        this.accent=accent;
    }

    private CardDesign(File photo){
        download=null;
        this.photo=photo;
        id=photo.getName();
        drawable=0;
        label=R.string.card_my_photo;
        ink=0xffffffff;
        accent=0xffffda97;
    }

    CardDesign(CardCatalog.Entry item){
        download=item;
        photo=null;
        id=item.id;
        drawable=label=0;
        ink=item.ink;
        accent=item.accent;
    }

    String name(Context context){
        if(download==null)return context.getString(label);
        return "ru".equals(context.getResources().getConfiguration().getLocales().get(0).getLanguage())?
            download.title:download.titleEn;
    }

    static List<CardDesign> available(Context context){
        List<CardDesign> designs=new ArrayList<>(Arrays.asList(FOX,HILLS,COAST,WINDOW));
        File[] photos=CardPhoto.directory(context).listFiles(f->f.isFile()&&f.getName().endsWith(".jpg"));
        if(photos!=null){
            Arrays.sort(photos,Comparator.comparingLong(File::lastModified).thenComparing(File::getName));
            for(File file:photos)designs.add(new CardDesign(file));
        }
        for(CardCatalog.Entry item:CardCatalog.entries(context))
            if(item.installed())designs.add(new CardDesign(item));
        return designs;
    }

    static CardDesign load(Context context,List<CardDesign> designs){
        SharedPreferences prefs=context.getSharedPreferences(STORE,0);
        String saved=prefs.getString(KEY,null);
        for(CardDesign design:designs)if(design.id.equals(saved)){
            // Preserve a selection made before per-group preferences existed.
            if(!prefs.contains(groupKey(design.group())))design.remember(context);
            return design;
        }
        // 0.18.98 kept two booleans without timestamps. Prefer an explicit
        // quote choice, including an explicit return to the fox.
        SharedPreferences quotes=context.getSharedPreferences("ReaderActivity",0);
        boolean hills=quotes.contains("quote-card-hills")?quotes.getBoolean("quote-card-hills",false):
            context.getSharedPreferences("LibraryHomeActivity",0).getBoolean("year-card-hills",
                context.getSharedPreferences("LibraryActivity",0).getBoolean("year-card-hills",false));
        return hills?HILLS:FOX;
    }

    // Only extend the paper above the scene. The artwork below retains its
    // proportions and reaches the edge instead of ending in a blank strip.
    void drawIllustration(Canvas canvas,Bitmap source){
        int w=canvas.getWidth(),h=canvas.getHeight();
        int sw=source.getWidth(),sh=source.getHeight();
        int split=sh/2;
        int bottom=Math.round(sh*(this==FOX?.925f:.912f));
        int seam=h-Math.round((bottom-split)*h/(float)sh);
        Paint filter=new Paint(Paint.FILTER_BITMAP_FLAG);
        canvas.drawBitmap(source,new Rect(0,0,sw,split),new Rect(0,0,w,seam),filter);
        canvas.drawBitmap(source,new Rect(0,split,sw,bottom),new Rect(0,seam,w,h),filter);
    }

    int group(){return photo!=null?PHOTOS:download!=null?download.album.ordinal()+1:BUILTIN;}

    private static String groupKey(int group){
        return "last."+(group==BUILTIN?"builtin":group==PHOTOS?"photos":ALBUMS[group-1].id);
    }

    static String remembered(Context context,int group){
        return context.getSharedPreferences(STORE,0).getString(groupKey(group),null);
    }

    void remember(Context context){
        context.getSharedPreferences(STORE,0).edit().putString(KEY,id).putString(groupKey(group()),id).apply();
    }
}
