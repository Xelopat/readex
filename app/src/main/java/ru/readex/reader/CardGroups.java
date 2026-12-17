package ru.readex.reader;

import android.app.AlertDialog;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.function.IntConsumer;
import static ru.readex.reader.CardDesign.*;

/** One named picker for the preview and the thumbnail gallery. */
final class CardGroups {
    static String title(Surface host,int group){
        return group==BUILTIN?"Tapex":host.getString(group==PHOTOS?R.string.card_photos:ALBUMS[group-1].title);
    }

    private static Drawable icon(Surface host,int id,int color,int size){
        Drawable d=host.getDrawable(id).mutate();
        d.setTint(color);
        d.setBounds(0,0,host.dp(size),host.dp(size));
        return d;
    }

    static Button dropdown(Surface host){
        Button b=new Button(host,null,android.R.attr.borderlessButtonStyle);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setMinHeight(host.dp(48));
        b.setPadding(host.dp(8),0,host.dp(8),0);
        b.setGravity(Gravity.CENTER);
        host.themedText(b,Surface.GREEN,Typeface.BOLD);
        b.setCompoundDrawablePadding(host.dp(4));
        b.setCompoundDrawablesRelative(null,null,icon(host,R.drawable.card_dropdown,host.appearance.accent,20),null);
        return b;
    }

    static void show(Surface host,IllustratedCard card,int selected,IntConsumer choose){
        int[] counts=new int[PHOTOS+1];
        for(CardDesign d:card.backgrounds())counts[d.group()]++;
        BaseAdapter adapter=new BaseAdapter(){
            @Override public int getCount(){return counts.length;}
            @Override public String getItem(int i){return title(host,i);}
            @Override public long getItemId(int i){return i;}
            @Override public View getView(int i,View recycled,ViewGroup parent){
                TextView row=recycled==null?new TextView(host):(TextView)recycled;
                boolean active=i==selected;
                int color=active?host.appearance.accent:host.appearance.muted;
                row.setTypeface(host.appearance.typeface,active?Typeface.BOLD:Typeface.NORMAL);
                row.setTextColor(active?color:host.appearance.ink);
                row.setTextSize(16);
                row.setMinHeight(host.dp(50));
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(host.dp(20),host.dp(6),host.dp(20),host.dp(6));
                row.setCompoundDrawablePadding(host.dp(12));
                int symbol=i==BUILTIN?R.drawable.pochitay_bookshelf_foreground:
                    i==PHOTOS?R.drawable.card_gallery:ALBUMS[i-1].icon;
                Drawable end=active?icon(host,R.drawable.library_checked,color,22):
                    counts[i]==0&&i!=PHOTOS?icon(host,R.drawable.font_download,color,20):null;
                row.setCompoundDrawablesRelative(icon(host,symbol,color,24),null,end,null);
                row.setText(getItem(i)+(counts[i]>0?"  ·  "+counts[i]:""));
                row.setSelected(active);
                if(counts[i]==0&&i!=PHOTOS)row.setContentDescription(getItem(i)+", "+host.getString(R.string.card_download_group));
                else row.setContentDescription(null);
                return row;
            }
        };
        AlertDialog dialog=host.dialog().setTitle(R.string.card_groups)
            .setAdapter(adapter,(d,i)->choose.accept(i))
            .setNegativeButton(android.R.string.cancel,null).show();
        ListView list=dialog.getListView();
        list.setScrollbarFadingEnabled(false);
        list.setSelection(Math.max(0,selected-2));
    }

    static final class Navigation extends LinearLayout {
        private final Surface host;
        private final IllustratedCard card;
        private final Button group;
        private final ImageButton previous,next;

        Navigation(Surface host,IllustratedCard card){
            super(host);
            this.host=host;
            this.card=card;
            setGravity(Gravity.CENTER_VERTICAL);
            previous=arrow(-1,R.string.card_previous);
            group=dropdown(host);
            group.setOnClickListener(v->show(host,card,card.group(),card::chooseGroup));
            FrameLayout center=new FrameLayout(host);
            center.addView(group,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
            addView(center,new LayoutParams(0,-2,1));
            next=arrow(1,R.string.card_next);
            update();
        }

        private ImageButton arrow(int step,int description){
            ImageButton b=new ImageButton(host,null,android.R.attr.borderlessButtonStyle);
            b.setImageResource(R.drawable.library_disclosure);
            b.setColorFilter(host.appearance.accent);
            if(step<0)b.setRotation(180);
            b.setContentDescription(host.getString(description));
            b.setOnClickListener(v->card.changeDesign(step));
            addView(b,host.dp(48),host.dp(48));
            return b;
        }

        void update(){
            int position=0,count=0;
            boolean canSwitch=false;
            for(CardDesign d:card.backgrounds())if(d.group()==card.group()){
                count++;
                if(d.id.equals(card.designId()))position=count;
                else if(!canSwitch&&card.accepts(d))canSwitch=true;
            }
            group.setText(title(host,card.group())+"  ·  "+position+"/"+count);
            group.setContentDescription(host.getString(R.string.card_groups)+", "+group.getText());
            group.setEnabled(card.isEnabled());
            for(ImageButton b:new ImageButton[]{previous,next}){
                b.setEnabled(card.isEnabled()&&canSwitch);
                b.setAlpha(b.isEnabled()?1f:.3f);
            }
        }
    }
}
