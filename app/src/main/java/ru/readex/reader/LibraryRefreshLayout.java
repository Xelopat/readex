package ru.readex.reader;

import android.graphics.drawable.GradientDrawable;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.function.BooleanSupplier;

final class LibraryRefreshLayout extends FrameLayout {
    private static final float PULL_RESISTANCE=.42f,TRIGGER_FRACTION=.33f;
    private final FrameLayout content;
    private final ListView books;
    private final LinearLayout indicator;
    private final ProgressBar spinner;
    private final TextView label;
    private final BooleanSupplier canRefresh;
    private final Runnable refresh;
    private final int touchSlop,maxFingerTravel,indicatorHeight,refreshOffset;
    private float downX,downY,pull,trigger;
    private int pointer=-1;
    private boolean dragging,refreshing,signaled;

    LibraryRefreshLayout(Surface host,ListView books,FrameLayout empty,BooleanSupplier canRefresh,Runnable refresh){
        super(host);
        this.books=books;
        this.canRefresh=canRefresh;
        this.refresh=refresh;
        touchSlop=ViewConfiguration.get(host).getScaledTouchSlop();
        maxFingerTravel=host.dp(248);
        indicatorHeight=host.dp(36);
        refreshOffset=host.dp(56);

        indicator=new LinearLayout(host);
        indicator.setGravity(Gravity.CENTER);
        indicator.setPadding(host.dp(12),0,host.dp(12),0);
        GradientDrawable background=new GradientDrawable();
        background.setCornerRadius(host.dp(18));
        indicator.setBackground(background);
        host.bindAppearance(indicator,a->background.setColor(a.control));
        spinner=new ProgressBar(host);
        host.bindAppearance(spinner,a->spinner.setIndeterminateTintList(ColorStateList.valueOf(a.accent)));
        LinearLayout.LayoutParams spinBox=new LinearLayout.LayoutParams(host.dp(17),host.dp(17));
        spinBox.rightMargin=host.dp(8);
        indicator.addView(spinner,spinBox);
        label=new TextView(host);
        host.themedText(label,Surface.GREEN,Typeface.NORMAL);
        label.setTextSize(13);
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
        move(running?refreshOffset:0);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event){
        switch(event.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                dragging=false;
                signaled=false;
                pointer=!refreshing&&canRefresh.getAsBoolean()&&!books.canScrollVertically(-1)?event.getPointerId(0):-1;
                trigger=Math.min(maxFingerTravel,Math.max(touchSlop*2f,getHeight()*TRIGGER_FRACTION))*PULL_RESISTANCE;
                downX=event.getX();downY=event.getY();
                break;
            case MotionEvent.ACTION_MOVE:
                int index=event.findPointerIndex(pointer);
                if(index<0||!canRefresh.getAsBoolean())break;
                float dx=Math.abs(event.getX(index)-downX),dy=event.getY(index)-downY;
                if(dy< -touchSlop||dx>touchSlop&&dx>dy){pointer=-1;break;}
                if(dy>touchSlop&&dy>dx*1.5f){
                    dragging=true;
                    drag(dy);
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
            if(!refreshing)drag(event.getY(index)-downY);
        }else if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL||
            action==MotionEvent.ACTION_POINTER_DOWN||index<0){
            boolean submit=!refreshing&&action==MotionEvent.ACTION_UP&&index>=0&&
                dragDistance(event.getY(index)-downY)>=trigger&&canRefresh.getAsBoolean();
            dragging=false;pointer=-1;
            if(!refreshing)move(0);
            if(submit)refresh.run();
        }
        return true;
    }

    private void drag(float dy){
        float offset=dragDistance(dy);
        if(offset>=trigger&&!signaled&&canRefresh.getAsBoolean()){
            signaled=true;
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        move(offset);
    }

    private float dragDistance(float dy){
        return Math.max(0,Math.min(trigger*1.3f,(dy-touchSlop)*PULL_RESISTANCE));
    }

    private void move(float offset){
        if(pull==offset)return;
        pull=offset;
        content.setTranslationY(offset);
        indicator.setVisibility(offset>0?VISIBLE:INVISIBLE);
        indicator.setTranslationY((offset-indicatorHeight)/2);
        spinner.setVisibility(refreshing?VISIBLE:GONE);
        updateLabel();
    }

    private void updateLabel(){
        label.setText(refreshing?getContext().getString(R.string.refreshing):pull>=trigger?getContext().getString(R.string.release_to_refresh):getContext().getString(R.string.pull_to_refresh));
    }
}
