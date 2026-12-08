package ru.readex.reader;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Space;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.function.IntConsumer;

final class TapZoneEditor extends LinearLayout {
    private static final int MIN_WIDTH=15, MAX_WIDTH=40;
    private final SeekBar left,right;
    private final TextView leftValue,rightValue;
    private final View shade;
    private String scheme;

    TapZoneEditor(Surface surface,String scheme,int leftWidth,int rightWidth,JSONObject scale,IntConsumer leftChanged,IntConsumer rightChanged){
        super(surface);
        setOrientation(VERTICAL);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        setPadding(0,0,0,surface.dp(8));
        left=handle(surface,leftWidth);
        right=handle(surface,rightWidth);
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

        FrameLayout slider=new FrameLayout(surface);
        View rail=new View(surface){
            private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas){
                paint.setColor(surface.appearance.line);
                paint.setStrokeWidth(surface.dp(2));
                paint.setStrokeCap(Paint.Cap.ROUND);
                float y=getHeight()/2f;
                canvas.drawLine(getWidth()*.15f,y,getWidth()*.85f,y,paint);
            }
        };
        slider.addView(rail,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout thumbs=new LinearLayout(surface);
        thumbs.setClipChildren(false);
        thumbs.setClipToPadding(false);
        thumbs.addView(new Space(surface),new LayoutParams(0,-1,15));
        thumbs.addView(left,new LayoutParams(0,-1,25));
        thumbs.addView(new Space(surface),new LayoutParams(0,-1,20));
        thumbs.addView(right,new LayoutParams(0,-1,25));
        thumbs.addView(new Space(surface),new LayoutParams(0,-1,15));
        slider.addView(thumbs,new FrameLayout.LayoutParams(-1,-1));
        addView(slider,new LayoutParams(-1,surface.dp(48)));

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
                refreshWidths();
                if(fromUser)(bar==left?leftChanged:rightChanged).accept(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar bar){shade.setVisibility(VISIBLE);}
            @Override public void onStopTrackingTouch(SeekBar bar){shade.setVisibility(INVISIBLE);}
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

    private int leftWidth(){return left.getProgress();}
    private int rightWidth(){return right.getProgress();}
    View overlay(){return shade;}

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
        shade.invalidate();
    }
}
