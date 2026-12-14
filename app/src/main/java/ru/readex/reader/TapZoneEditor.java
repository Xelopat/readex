package ru.readex.reader;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Space;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.function.BiConsumer;

final class TapZoneEditor extends LinearLayout {
    static final int MIN_WIDTH=15, MAX_TOTAL=80, MAX_WIDTH=MAX_TOTAL-MIN_WIDTH;
    private final SeekBar left,right;
    private final TextView leftValue,rightValue;
    private final View shade;
    private final ZoneSlider slider;
    private final BiConsumer<Integer,Integer> widthsChanged;
    private int leftWidth,rightWidth;
    private String scheme;

    TapZoneEditor(Surface surface,String scheme,int leftWidth,int rightWidth,JSONObject scale,BiConsumer<Integer,Integer> widthsChanged){
        super(surface);
        setOrientation(VERTICAL);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        setPadding(0,0,0,surface.dp(8));
        this.widthsChanged=widthsChanged;
        this.leftWidth=clamp(leftWidth);
        this.rightWidth=Math.min(clamp(rightWidth),MAX_TOTAL-this.leftWidth);
        left=handle(surface,this.leftWidth);
        right=handle(surface,this.rightWidth);
        right.setScaleX(-1);

        float nextScale=scale==null?.75f:(float)scale.optDouble("next",.75);
        float previousScale=scale==null?.5625f:(float)scale.optDouble("previous",.5625);
        shade=new View(surface){
            private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas){
                float width=getWidth();
                float leftSize=width*leftWidth()/100, rightSize=width*rightWidth()/100;
                paint.setColor(surface.appearance.accent);
                paint.setAlpha(42);
                if(!oneHand()){
                    canvas.drawRect(0,0,leftSize,getHeight(),paint);
                    canvas.drawRect(width-rightSize,0,width,getHeight(),paint);
                    return;
                }
                if("right".equals(TapZoneEditor.this.scheme)){canvas.translate(width,0);canvas.scale(-1,1);}
                float next=rightSize*nextScale;
                canvas.drawRect(0,0,next,getHeight(),paint);
                paint.setAlpha(68);
                canvas.drawRect(next,0,next+leftSize*previousScale,getHeight(),paint);
            }
        };
        shade.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        shade.setVisibility(INVISIBLE);
        setScheme(scheme);

        slider=new ZoneSlider(surface);
        slider.addView(thumbTrack(surface,left,MIN_WIDTH),new FrameLayout.LayoutParams(-1,-1));
        slider.addView(thumbTrack(surface,right,100-MAX_WIDTH),new FrameLayout.LayoutParams(-1,-1));
        addView(slider,new LayoutParams(-1,surface.dp(64)));

        LinearLayout values=new LinearLayout(surface);
        leftValue=new TextView(surface);
        rightValue=new TextView(surface);
        rightValue.setGravity(Gravity.RIGHT);
        for(TextView value:new TextView[]{leftValue,rightValue}){
            surface.themedText(value,Surface.MUTED,android.graphics.Typeface.NORMAL);
            values.addView(value,new LayoutParams(0,-2,1));
        }
        addView(values,new LayoutParams(-1,-2));
        SeekBar.OnSeekBarChangeListener change=new SeekBar.OnSeekBarChangeListener(){
            @Override public void onProgressChanged(SeekBar bar,int progress,boolean fromUser){
                if(fromUser)moveWidth(bar==left,progress);
            }
            @Override public void onStartTrackingTouch(SeekBar bar){}
            @Override public void onStopTrackingTouch(SeekBar bar){}
        };
        left.setOnSeekBarChangeListener(change);
        right.setOnSeekBarChangeListener(change);
        refreshWidths();
    }

    private SeekBar handle(Surface surface,int progress){
        SeekBar bar=new SeekBar(surface);
        bar.setMin(MIN_WIDTH);
        bar.setMax(MAX_WIDTH);
        bar.setProgress(progress);
        bar.setPadding(0,0,0,0);
        bar.setSplitTrack(false);
        bar.setProgressTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        bar.setThumbTintList(ColorStateList.valueOf(surface.appearance.accent));
        return bar;
    }

    private LinearLayout thumbTrack(Surface surface,SeekBar thumb,int start){
        LinearLayout track=new LinearLayout(surface);
        track.setClipChildren(false);
        track.setClipToPadding(false);
        track.addView(new Space(surface),new LayoutParams(0,-1,start));
        int span=MAX_WIDTH-MIN_WIDTH;
        track.addView(thumb,new LayoutParams(0,-1,span));
        track.addView(new Space(surface),new LayoutParams(0,-1,100-start-span));
        return track;
    }

    int leftWidth(){return leftWidth;}
    int rightWidth(){return rightWidth;}
    View overlay(){return shade;}

    @Override public void onWindowFocusChanged(boolean hasWindowFocus){
        super.onWindowFocusChanged(hasWindowFocus);
        if(!hasWindowFocus&&slider!=null)slider.endDrag();
    }

    private static int clamp(int width){return Math.max(MIN_WIDTH,Math.min(MAX_WIDTH,width));}

    void setWidths(int leftWidth,int rightWidth){
        leftWidth=clamp(leftWidth);
        rightWidth=Math.min(clamp(rightWidth),MAX_TOTAL-leftWidth);
        if(this.leftWidth==leftWidth&&this.rightWidth==rightWidth)return;
        this.leftWidth=leftWidth;
        this.rightWidth=rightWidth;
        left.setProgress(leftWidth);
        right.setProgress(rightWidth);
        refreshWidths();
        widthsChanged.accept(leftWidth,rightWidth);
    }

    private void moveWidth(boolean moveLeft,int width){
        width=clamp(width);
        if(moveLeft)setWidths(width,Math.min(rightWidth,MAX_TOTAL-width));
        else setWidths(Math.min(leftWidth,MAX_TOTAL-width),width);
    }

    private boolean oneHand(){return "left".equals(scheme)||"right".equals(scheme);}
    void setScheme(String scheme){
        this.scheme=scheme;
        left.setContentDescription(getResources().getString(oneHand()?R.string.tap_zone_previous:R.string.tap_zone_left));
        right.setContentDescription(getResources().getString(oneHand()?R.string.tap_zone_next:R.string.tap_zone_right));
        shade.invalidate();
    }

    private void refreshWidths(){
        leftValue.setText(leftWidth()+"%");
        rightValue.setText(rightWidth()+"%");
        slider.invalidate();
        shade.invalidate();
    }

    private final class ZoneSlider extends FrameLayout {
        private final Surface surface;
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int touchSlop;
        private int pointer=-1;
        private float downX,grabOffset;
        private boolean moveLeft,dragging;

        ZoneSlider(Surface surface){
            super(surface);
            this.surface=surface;
            touchSlop=ViewConfiguration.get(surface).getScaledTouchSlop();
            setWillNotDraw(false);
            setClipChildren(false);
        }

        @Override protected void onDraw(Canvas canvas){
            float first=coordinate(MIN_WIDTH),last=coordinate(100-MIN_WIDTH),y=getHeight()/2f;
            paint.setStrokeWidth(surface.dp(2));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(surface.appearance.line);
            canvas.drawLine(first,y,last,y,paint);
            paint.setColor(surface.appearance.accent);
            canvas.drawLine(first,y,coordinate(leftWidth),y,paint);
            canvas.drawLine(coordinate(100-rightWidth),y,last,y,paint);
        }

        private float coordinate(int percent){return getWidth()*percent/100f;}

        @Override public boolean onInterceptTouchEvent(MotionEvent event){return true;}

        @Override public boolean onTouchEvent(MotionEvent event){
            int action=event.getActionMasked();
            if(action==MotionEvent.ACTION_DOWN){
                pointer=event.getPointerId(0);
                downX=event.getX();
                float leftX=coordinate(leftWidth),rightX=coordinate(100-rightWidth);
                moveLeft=Math.abs(downX-leftX)<=Math.abs(downX-rightX);
                float offset=downX-(moveLeft?leftX:rightX);
                grabOffset=Math.abs(offset)<=surface.dp(24)?offset:0;
                dragging=false;
                return true;
            }
            if(action==MotionEvent.ACTION_CANCEL||action==MotionEvent.ACTION_POINTER_DOWN){
                endDrag();
                return true;
            }
            int index=event.findPointerIndex(pointer);
            if(index<0){
                endDrag();
                return true;
            }
            float x=event.getX(index);
            if(action==MotionEvent.ACTION_MOVE){
                if(!dragging&&Math.abs(x-downX)>touchSlop){
                    dragging=true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    shade.setVisibility(VISIBLE);
                }
                if(dragging)moveTo(x);
            }else if(action==MotionEvent.ACTION_UP||
                action==MotionEvent.ACTION_POINTER_UP&&event.getActionIndex()==index){
                if(dragging||grabOffset==0)moveTo(x);
                if(!dragging)performClick();
                endDrag();
            }
            return true;
        }

        private void moveTo(float x){
            if(getWidth()==0)return;
            int percent=Math.round((x-grabOffset)*100/getWidth());
            moveWidth(moveLeft,moveLeft?percent:100-percent);
        }

        private void endDrag(){
            shade.setVisibility(INVISIBLE);
            pointer=-1;
            dragging=false;
        }

        @Override public boolean performClick(){return super.performClick();}
    }
}
