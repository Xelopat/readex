package ru.readex.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.function.Consumer;

final class ReadingBrightness {
    private static final int EDGE_DP=24;
    private final ReaderActivity activity;
    private final View page;
    private final TextView feedback;
    private final SharedPreferences prefs;
    private final Runnable hide;
    private final int[] origin = new int[2];
    private final int touchSlop;
    private boolean candidate, dragging;
    private float startX, startY, startLevel, level;

    ReadingBrightness(ReaderActivity activity, FrameLayout root, View page) {
        this.activity=activity;
        this.page=page;
        touchSlop=ViewConfiguration.get(activity).getScaledTouchSlop();
        prefs=activity.getSharedPreferences("reader-display",Context.MODE_PRIVATE);
        feedback=new TextView(activity);
        feedback.setTextSize(13);
        feedback.setTextColor(0xfff0f4f6);
        feedback.setPadding(activity.dp(12),activity.dp(8),activity.dp(12),activity.dp(8));
        GradientDrawable background=new GradientDrawable();
        background.setColor(0xee20272e);
        background.setCornerRadius(activity.dp(7));
        feedback.setBackground(background);
        feedback.setVisibility(View.GONE);
        FrameLayout.LayoutParams position=new FrameLayout.LayoutParams(-2,-2,Gravity.LEFT|Gravity.CENTER_VERTICAL);
        position.leftMargin=activity.dp(18);
        root.addView(feedback,position);
        hide=()->feedback.setVisibility(View.GONE);
        restore();
    }

    boolean handle(MotionEvent event,boolean dialogOpen,int topInset,Consumer<MotionEvent> cancelPageTouch) {
        switch(event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging=false;
                page.getLocationInWindow(origin);
                float x=event.getX()-origin[0], y=event.getY()-origin[1];
                candidate=!dialogOpen && x>=0 && x<activity.dp(EDGE_DP) &&
                    y>topInset+activity.dp(28)&&y<page.getHeight()-activity.dp(122);
                startX=event.getX();startY=event.getY();
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                candidate=false;
                return dragging;
            case MotionEvent.ACTION_MOVE:
                if(!candidate&&!dragging)return false;
                float vertical=startY-event.getY();
                float horizontal=Math.abs(event.getX()-startX);
                if(!dragging){
                    if(dialogOpen){candidate=false;return false;}
                    if(horizontal>activity.dp(12)&&horizontal>Math.abs(vertical)){candidate=false;return false;}
                    // Hold edge movement until we know whether the finger is adjusting brightness.
                    if(Math.abs(vertical)<activity.dp(11)||Math.abs(vertical)<horizontal*1.35f)return true;
                    startLevel=current();
                    dragging=true;
                    cancelPageTouch(event,cancelPageTouch);
                }
                if(event.getPointerCount()==1){
                    float scale=Math.max(activity.dp(180),page.getHeight()*.7f);
                    apply(Math.max(.01f,Math.min(1f,startLevel+vertical/scale)));
                    show(activity.getString(R.string.brightness_percent,Math.round(level*100)));
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean consumed=dragging;
                if(consumed)prefs.edit().putFloat("brightness",level).apply();
                if(!consumed&&candidate&&event.getActionMasked()==MotionEvent.ACTION_UP&&
                    Math.hypot(event.getX()-startX,event.getY()-startY)>touchSlop){
                    cancelPageTouch(event,cancelPageTouch);
                    consumed=true;
                }
                dragging=false;candidate=false;
                return consumed;
            default:
                return dragging;
        }
    }
    private void cancelPageTouch(MotionEvent event,Consumer<MotionEvent> dispatch){
        MotionEvent cancel=MotionEvent.obtainNoHistory(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        dispatch.accept(cancel);
        cancel.recycle();
    }
    private float current() {
        float current=activity.getWindow().getAttributes().screenBrightness;
        return current<0?Settings.System.getInt(activity.getContentResolver(),Settings.System.SCREEN_BRIGHTNESS,128)/255f:current;
    }
    private void apply(float value) {
        WindowManager.LayoutParams attributes=activity.getWindow().getAttributes();
        attributes.screenBrightness=value;
        activity.getWindow().setAttributes(attributes);
        level=value;
    }
    private void show(String label) {
        feedback.removeCallbacks(hide);
        feedback.setText(label);
        feedback.setVisibility(View.VISIBLE);
        feedback.postDelayed(hide,800);
    }
    void restore() {
        float saved=prefs.getFloat("brightness",-1);
        apply(saved>=0&&saved<=1?saved:-1);
    }
    static void useSystemBrightness(Context context){
        context.getSharedPreferences("reader-display",Context.MODE_PRIVATE).edit().remove("brightness").apply();
    }
    void close() {feedback.removeCallbacks(hide);}
}
