package ru.readex.reader;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import java.util.ArrayList;

/** Reorder local settings without exposing text or app identifiers to system drag targets. */
final class TextActionDrag {
    private static final class Row {
        final View view;
        final boolean toolbar;
        final TextActions.Item item;
        Row(View v,boolean bar,TextActions.Item item){this.view=v;this.toolbar=bar;this.item=item;}
    }

    private final Surface host;
    private final ScrollView scroll;
    private final LinearLayout list;
    private final TextActions actions;
    private final Runnable refresh;
    private final ArrayList<Row> rows=new ArrayList<>();
    private final int[] location=new int[2];
    private Row source;
    private int insertion,groupIndex;
    private boolean toBar;
    private final ArrayList<Row> remaining=new ArrayList<>();
    private boolean moving;
    private float downY,fingerY,offset;
    private final Runnable autoScroll=this::step;

    TextActionDrag(Surface host,ScrollView scroll,LinearLayout list,TextActions actions,Runnable refresh){
        this.host=host;
        this.scroll=scroll;
        this.list=list;
        this.actions=actions;
        this.refresh=refresh;
        list.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            @Override public void onViewAttachedToWindow(View v){}
            @Override public void onViewDetachedFromWindow(View v){finish(false);}
        });
    }

    void group(View label,boolean toolbar){rows.add(new Row(label,toolbar,null));}
    void attach(View row,View grip,boolean toolbar,TextActions.Item item){
        Row entry=new Row(row,toolbar,item);
        rows.add(entry);
        grip.setOnTouchListener((v,e)->{
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    source=entry;
                    downY=fingerY=e.getRawY();
                    row.getLocationOnScreen(location);
                    offset=downY-location[1];
                    list.requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if(source==null)return true;
                    fingerY=e.getRawY();
                    if(!moving&&Math.abs(fingerY-downY)>ViewConfiguration.get(host).getScaledTouchSlop()){
                        moving=true;
                        remaining.clear();
                        for(Row candidate:rows)if(candidate!=source)remaining.add(candidate);
                        insertion=rows.indexOf(source);
                        row.setTranslationZ(host.dp(6));
                        android.graphics.drawable.GradientDrawable surface=new android.graphics.drawable.GradientDrawable();
                        surface.setColor(host.appearance.paper);
                        surface.setCornerRadius(host.dp(10));
                        surface.setStroke(host.dp(1),host.appearance.accent);
                        row.setBackground(surface);
                        list.postOnAnimation(autoScroll);
                    }
                    if(moving)position();
                    return true;
                case MotionEvent.ACTION_UP:
                    if(!moving)row.performClick();
                    finish(true);
                    return true;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_POINTER_DOWN:
                    finish(false);
                    return true;
                default:return true;
            }
        });
    }

    private void position(){
        list.getLocationOnScreen(location);
        float y=fingerY-location[1]-offset;
        int height=source.view.getHeight();
        int top=rows.get(0).view.getBottom(),bottom=rows.get(rows.size()-1).view.getBottom();
        y=Math.max(top,Math.min(bottom-height,y));
        source.view.setTranslationY(y-source.view.getTop());

        // Use the compacted list, not the animated locations. A row changes
        // places once its centre crosses the top of the floating slot.
        int slot=1,cursor=top;
        for(int i=1;i<remaining.size();i++){
            int h=remaining.get(i).view.getHeight();
            if(y<cursor+h/2f)break;
            cursor+=h;
            slot++;
        }
        toBar=true;
        groupIndex=0;
        for(int i=1;i<slot;i++){
            Row row=remaining.get(i);
            if(row.item==null){toBar=row.toolbar;groupIndex=0;}
            else groupIndex++;
        }
        if(slot==insertion)return;
        insertion=slot;
        int nextTop=top;
        for(int i=1;i<remaining.size();i++){
            if(i==slot)nextTop+=height;
            View child=remaining.get(i).view;
            child.animate().translationY(nextTop-child.getTop()).setDuration(105).start();
            nextTop+=child.getHeight();
        }
    }

    private void step(){
        if(!moving)return;
        scroll.getLocationOnScreen(location);
        float y=fingerY-location[1];
        int zone=host.dp(50);
        int delta=y<zone?-host.dp(5):y>scroll.getHeight()-zone?host.dp(5):0;
        if(delta!=0){
            scroll.scrollBy(0,delta);
            position();
        }
        list.postOnAnimation(autoScroll);
    }

    private void finish(boolean drop){
        if(source==null)return;
        Row from=source;
        source=null;
        list.removeCallbacks(autoScroll);
        list.requestDisallowInterceptTouchEvent(false);
        if(!moving)return;
        moving=false;
        for(Row row:remaining){
            row.view.animate().cancel();
            row.view.setTranslationY(0);
        }
        remaining.clear();
        from.view.setTranslationY(0);
        from.view.setTranslationZ(0);
        from.view.setBackground(null);
        if(drop&&insertion!=rows.indexOf(from))actions.move(from.item,toBar,groupIndex,refresh);
    }
}
