package ru.readex.reader;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.webkit.WebView;
import android.widget.FrameLayout;

final class ReadingPageTurn extends View {
    private final WebView web;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final Runnable expire=this::clear;
    private Bitmap previous;
    private LinearGradient shadow;
    private float shadowWidth;
    private ValueAnimator animation;
    private int sequence,active,edge,topInset,textBottom;
    private float progress;

    ReadingPageTurn(ReaderActivity activity,FrameLayout root,WebView web){
        super(activity);
        this.web=web;
        setVisibility(GONE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(this,new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,0));
    }

    void start(int direction,int edge,float top,float bottom,boolean full){
        if(active!=0||web.getWidth()<=0||web.getHeight()<=0)return;
        topInset=Math.round(web.getHeight()*Math.max(0f,Math.min(1f,top)));
        textBottom=Math.round(web.getHeight()*Math.max(0f,Math.min(1f,bottom)))-topInset;
        int height=full?web.getHeight():textBottom;
        int token=++sequence;
        previous=height>0?snapshot(height):null;
        if(previous==null){
            web.evaluateJavascript("globalThis.completePageTurn?.("+direction+",0)",null);
            return;
        }
        this.edge=edge;
        shadowWidth=edge*16*getResources().getDisplayMetrics().density;
        shadow=new LinearGradient(0,0,shadowWidth,0,0x55000000,0x00000000,Shader.TileMode.CLAMP);
        active=token;
        progress=0;
        FrameLayout.LayoutParams layout=(FrameLayout.LayoutParams)getLayoutParams();
        layout.topMargin=topInset;
        layout.height=height;
        setLayoutParams(layout);
        setVisibility(VISIBLE);
        invalidate();
        postDelayed(expire,1500);
        web.evaluateJavascript("globalThis.completePageTurn?.("+direction+","+token+")",null);
    }

    void ready(int token,boolean changed){
        if(token==0||token!=active||animation!=null)return;
        if(!changed){clear();return;}
        web.postVisualStateCallback(token,new WebView.VisualStateCallback(){
            @Override public void onComplete(long requestId){
                if(active!=token||previous==null)return;
                animation=ValueAnimator.ofFloat(0f,1f);
                animation.setDuration(235);
                animation.setInterpolator(new DecelerateInterpolator(1.35f));
                animation.addUpdateListener(a->{progress=(float)a.getAnimatedValue();invalidate();});
                animation.addListener(new AnimatorListenerAdapter(){
                    @Override public void onAnimationEnd(Animator animator){clear();}
                });
                animation.start();
            }
        });
    }

    private Bitmap snapshot(int height){
        return capture(web,topInset,height);
    }
    static Bitmap capture(WebView web,int topInset,int height){
        try{
            Bitmap bitmap=Bitmap.createBitmap(web.getWidth(),height,Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(bitmap);
            canvas.translate(0,-topInset);
            web.draw(canvas);
            return bitmap;
        }catch(RuntimeException|OutOfMemoryError e){return null;}
    }

    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        if(previous==null)return;
        float width=previous.getWidth(),height=previous.getHeight();
        float position=-edge*progress*width;
        float boundary=edge>0?width+position:position;
        // The text slides off. The progress bar stays aligned with the live
        // one underneath, with the same moving boundary across both.
        canvas.save();
        canvas.clipRect(0,0,width,textBottom);
        canvas.drawBitmap(previous,position,0,paint);
        canvas.restore();
        if(textBottom<height){
            canvas.save();
            canvas.clipRect(edge>0?0:boundary,textBottom,edge>0?boundary:width,height);
            canvas.drawBitmap(previous,0,0,paint);
            canvas.restore();
        }
        if(progress<=0f)return;
        paint.setColor(Math.round(76*(1f-progress))<<24);
        canvas.drawRect(edge>0?boundary:0,0,edge>0?width:boundary,height,paint);
        paint.setColor(0xff000000);
        canvas.save();
        canvas.translate(boundary,0);
        paint.setShader(shadow);
        canvas.drawRect(Math.min(shadowWidth,0),0,Math.max(shadowWidth,0),height,paint);
        paint.setShader(null);
        canvas.restore();
    }

    void clear(){
        removeCallbacks(expire);
        active=0;
        if(animation!=null){animation.removeAllListeners();animation.cancel();animation=null;}
        previous=null;
        setVisibility(GONE);
    }
}
