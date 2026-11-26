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
    private Bitmap previous, incoming;
    private ValueAnimator animation;
    private int sequence,active,edge,topInset;
    private float progress;

    ReadingPageTurn(ReaderActivity activity,FrameLayout root,WebView web){
        super(activity);
        this.web=web;
        setVisibility(GONE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(this,new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,0));
    }

    void setTopInset(int topInset){
        clear();
        this.topInset=topInset;
    }

    void start(int direction,int edge,float portion){
        if(active!=0||web.getWidth()<=0||web.getHeight()<=topInset)return;
        int height=Math.min(web.getHeight()-topInset,Math.round(web.getHeight()*Math.max(.15f,Math.min(.99f,portion))));
        int token=++sequence;
        previous=snapshot(height);
        if(previous==null){
            web.evaluateJavascript("globalThis.completePageTurn?.("+direction+",0)",null);
            return;
        }
        this.edge=edge;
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
                incoming=snapshot(previous.getHeight());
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
        float position=edge*(1f-progress)*width;
        if(incoming==null&&animation!=null){
            canvas.save();
            if(edge>0)canvas.clipRect(0,0,position,height);
            else canvas.clipRect(width+position,0,width,height);
            canvas.drawBitmap(previous,0,0,paint);
            canvas.restore();
            return;
        }
        canvas.drawBitmap(previous,0,0,paint);
        if(incoming==null)return;
        float boundary=edge>0?position:width+position;
        float shadow=edge>0?boundary-9:boundary+9;
        paint.setShader(new LinearGradient(shadow,0,boundary,0,0x00000000,0x64000000,Shader.TileMode.CLAMP));
        canvas.drawRect(Math.min(shadow,boundary),0,Math.max(shadow,boundary),height,paint);
        paint.setShader(null);
        canvas.drawBitmap(incoming,position,0,paint);
    }

    void clear(){
        removeCallbacks(expire);
        active=0;
        if(animation!=null){animation.removeAllListeners();animation.cancel();animation=null;}
        previous=null;incoming=null;
        setVisibility(GONE);
    }
}
