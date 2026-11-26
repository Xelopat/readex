package ru.readex.reader;

import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.function.BooleanSupplier;

final class LibraryRefreshLayout extends FrameLayout {
    private static final long HOLD_MILLIS=400;
    private final FrameLayout content;
    private final ListView books;
    private final LinearLayout indicator;
    private final ProgressBar spinner;
    private final TextView label;
    private final BooleanSupplier canRefresh;
    private final Runnable refresh;
    private final int touchSlop,trigger,indicatorHeight,holdSlop;
    private final Runnable arm;
    private float downX,downY,pull,holdX,holdY;
    private int pointer=-1;
    private boolean dragging,refreshing,holding,armed;

    LibraryRefreshLayout(Surface host,ListView books,FrameLayout empty,BooleanSupplier canRefresh,Runnable refresh){
        super(host);
        this.books=books;
        this.canRefresh=canRefresh;
        this.refresh=refresh;
        touchSlop=ViewConfiguration.get(host).getScaledTouchSlop();
        trigger=host.dp(82);
        indicatorHeight=host.dp(36);
        holdSlop=host.dp(8);

        indicator=new LinearLayout(host);
        indicator.setGravity(Gravity.CENTER);
        indicator.setPadding(host.dp(12),0,host.dp(12),0);
        GradientDrawable background=new GradientDrawable();
        background.setColor(0xffe9eff3);
        background.setCornerRadius(host.dp(18));
        indicator.setBackground(background);
        spinner=new ProgressBar(host);
        LinearLayout.LayoutParams spinBox=new LinearLayout.LayoutParams(host.dp(17),host.dp(17));
        spinBox.rightMargin=host.dp(8);
        indicator.addView(spinner,spinBox);
        label=new TextView(host);
        label.setTextColor(Surface.GREEN);
        label.setTextSize(13);
        arm=()->{
            if(dragging&&holding&&pull>=trigger&&canRefresh.getAsBoolean()){
                armed=true;
                updateLabel();
            }
        };
        indicator.addView(label);
        addView(indicator,new FrameLayout.LayoutParams(-2,indicatorHeight,Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        indicator.setVisibility(INVISIBLE);

        content=new FrameLayout(host);
        content.addView(books,new FrameLayout.LayoutParams(-1,-1));
        content.addView(empty,new FrameLayout.LayoutParams(-1,-1));
        addView(content,new FrameLayout.LayoutParams(-1,-1));
    }

    void setRefreshing(boolean running){
        if(refreshing==running)return;
        refreshing=running;
        move(running?indicatorHeight+trigger/5f:0);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event){
        switch(event.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                dragging=false;
                cancelHold();
                pointer=canRefresh.getAsBoolean()&&!books.canScrollVertically(-1)?event.getPointerId(0):-1;
                downX=event.getX();downY=event.getY();
                break;
            case MotionEvent.ACTION_MOVE:
                int index=event.findPointerIndex(pointer);
                if(index<0||!canRefresh.getAsBoolean())break;
                float dx=Math.abs(event.getX(index)-downX),dy=event.getY(index)-downY;
                if(dy< -touchSlop||dx>touchSlop&&dx>dy){pointer=-1;break;}
                if(dy>touchSlop&&dy>dx*1.5f){
                    dragging=true;
                    drag(event.getX(index),event.getY(index));
                    return true;
                }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                pointer=-1;
                break;
        }
        return false;
    }

    @Override public boolean onTouchEvent(MotionEvent event){
        if(!dragging)return super.onTouchEvent(event);
        int action=event.getActionMasked(),index=event.findPointerIndex(pointer);
        if(action==MotionEvent.ACTION_MOVE&&index>=0){
            drag(event.getX(index),event.getY(index));
        }else if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL||
            action==MotionEvent.ACTION_POINTER_DOWN||index<0){
            boolean submit=armed&&action==MotionEvent.ACTION_UP&&index>=0&&
                dragDistance(event.getY(index)-downY)>=trigger&&canRefresh.getAsBoolean();
            dragging=false;pointer=-1;
            cancelHold();
            move(0);
            if(submit)refresh.run();
        }
        return true;
    }

    private void drag(float x,float y){
        float distance=dragDistance(y-downY);
        if(distance<trigger)cancelHold();
        else if(!armed&&(!holding||Math.abs(x-holdX)>holdSlop||Math.abs(y-holdY)>holdSlop)){
            holding=true;holdX=x;holdY=y;
            removeCallbacks(arm);
            postDelayed(arm,HOLD_MILLIS);
        }
        move(distance);
    }

    private void cancelHold(){
        holding=false;armed=false;
        removeCallbacks(arm);
    }

    @Override protected void onDetachedFromWindow(){
        cancelHold();
        super.onDetachedFromWindow();
    }

    private float dragDistance(float dy){return Math.max(0,Math.min(trigger*1.3f,(dy-touchSlop)*.5f));}

    private void move(float offset){
        if(pull==offset)return;
        pull=offset;
        content.setTranslationY(offset);
        indicator.setVisibility(offset>0?VISIBLE:INVISIBLE);
        indicator.setTranslationY(Math.max(0,(offset-indicatorHeight)/2));
        spinner.setVisibility(refreshing?VISIBLE:GONE);
        updateLabel();
    }

    private void updateLabel(){
        label.setText(refreshing?"Обновляем…":armed?"Отпустите для обновления":
            pull>=trigger?"Задержите палец…":"Потяните для обновления");
    }
}
