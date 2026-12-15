package ru.readex.reader;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** One preferred illustration for both share sheets, independent of the current palette. */
final class CardDesign {
    static final CardDesign FOX=new CardDesign("fox",R.drawable.year_fox,R.string.year_fox,0xff362115,0xffffedcd,0xffa54422);
    static final CardDesign HILLS=new CardDesign("hills",R.drawable.year_hills,R.string.year_hills,0xff163455,0xffeff3f6,0xff225878);
    static final CardDesign COAST=new CardDesign("coast",R.drawable.year_coast,R.string.year_coast,0xff103d48,0xfff8edd5,0xff9f3c27);
    static final CardDesign WINDOW=new CardDesign("window",R.drawable.year_window,R.string.year_window,0xff432537,0xffffedd6,0xff903729);

    private static final String STORE="illustrated-cards",KEY="design";
    final File photo;
    final String id;
    final int drawable,label,dayInk,nightInk,dayAccent;

    CardDesign(String id,int drawable,int label,int dayInk,int nightInk,int dayAccent){
        this.photo=null;
        this.id=id;
        this.drawable=drawable;
        this.label=label;
        this.dayInk=dayInk;
        this.nightInk=nightInk;
        this.dayAccent=dayAccent;
    }

    private CardDesign(File photo){
        this.photo=photo;
        id=photo.getName();
        drawable=0;
        label=R.string.card_my_photo;
        dayInk=nightInk=0xffffffff;
        dayAccent=0xffffda97;
    }

    static List<CardDesign> available(Context context){
        List<CardDesign> designs=new ArrayList<>(Arrays.asList(FOX,HILLS,COAST,WINDOW));
        File[] photos=CardPhoto.directory(context).listFiles(f->f.isFile()&&f.getName().endsWith(".jpg"));
        if(photos!=null){
            Arrays.sort(photos,Comparator.comparingLong(File::lastModified).thenComparing(File::getName));
            for(File file:photos)designs.add(new CardDesign(file));
        }
        return designs;
    }

    static CardDesign load(Context context,List<CardDesign> designs){
        String saved=context.getSharedPreferences(STORE,0).getString(KEY,null);
        for(CardDesign design:designs)if(design.id.equals(saved))return design;
        // 0.18.98 kept two booleans without timestamps. Prefer an explicit
        // quote choice, including an explicit return to the fox.
        SharedPreferences quotes=context.getSharedPreferences("ReaderActivity",0);
        boolean hills=quotes.contains("quote-card-hills")?quotes.getBoolean("quote-card-hills",false):
            context.getSharedPreferences("LibraryHomeActivity",0).getBoolean("year-card-hills",
                context.getSharedPreferences("LibraryActivity",0).getBoolean("year-card-hills",false));
        return hills?HILLS:FOX;
    }

    void remember(Context context){
        context.getSharedPreferences(STORE,0).edit().putString(KEY,id).apply();
    }
}
