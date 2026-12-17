package ru.readex.reader;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;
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
    private float startX,dragX;
    private long downAt,moveAt,firstFrame;
    private final Runnable easeIn=this::followFinger;
    private int swipe;
    private boolean tracking,visibleDrag;
    private Boolean accepted;

    ReadingPageTurn(ReaderActivity activity,FrameLayout root,WebView web){
        super(activity);
        this.web=web;
        setVisibility(INVISIBLE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(this,new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,0));
    }

    void start(int direction,int edge,float top,float bottom,boolean full){
        // The text underneath is already at its destination during animation.
        // A second tap can start there without waiting for the old shadow.
        if(animation!=null)clear();
        if(active!=0||web.getWidth()<=0||web.getHeight()<=0)return;
        if(!cover(edge,top,bottom,full)){
            web.evaluateJavascript("globalThis.completePageTurn?.("+direction+",0)",null);
            return;
        }
        web.evaluateJavascript("globalThis.completePageTurn?.("+direction+","+active+")",null);
    }

    private boolean cover(int edge,float top,float bottom,boolean full){
        topInset=Math.round(web.getHeight()*Math.max(0f,Math.min(1f,top)));
        textBottom=Math.round(web.getHeight()*Math.max(0f,Math.min(1f,bottom)))-topInset;
        int height=full?web.getHeight():textBottom;
        int token=++sequence;
        previous=height>0?snapshot(height):null;
        if(previous==null)return false;
        previous.prepareToDraw();
        this.edge=edge;
        shadowWidth=edge*16*getResources().getDisplayMetrics().density;
        shadow=new LinearGradient(0,0,shadowWidth,0,0x55000000,0x00000000,Shader.TileMode.CLAMP);
        active=token;
        progress=0;
        FrameLayout.LayoutParams layout=(FrameLayout.LayoutParams)getLayoutParams();
        // Toggling GONE or requesting an identical layout would remeasure
        // the reader hierarchy at the start and end of every turn.
        if(layout.topMargin!=topInset||layout.height!=height){
            layout.topMargin=topInset;
            layout.height=height;
            setLayoutParams(layout);
        }
        setVisibility(VISIBLE);
        invalidate();
        postDelayed(expire,1500);
        return true;
    }

    // WebView still arbitrates selection, direction, reversal and cancellation.
    // Once it has recognised a turn, use the same transient cover as a tap.
    // Motion never crosses the JavaScript bridge on a per-frame basis.
    void touch(MotionEvent event){
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            if(swipe!=0&&Boolean.TRUE.equals(accepted))clear();
            tracking=swipe==0;
            if(tracking){
                startX=dragX=event.getRawX();
                downAt=moveAt=event.getEventTime();
            }
        }else if(tracking){
            if(action==MotionEvent.ACTION_MOVE||action==MotionEvent.ACTION_UP){
                dragX=event.getRawX();
                moveAt=event.getEventTime();
                if(visibleDrag&&animation==null&&firstFrame==0)followFinger();
            }
            if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL||
                action==MotionEvent.ACTION_POINTER_DOWN){
                tracking=false;
                if(swipe!=0)postDelayed(expire,1500);
            }
        }
    }

    private void followFinger(){
        if(!visibleDrag||animation!=null)return;
        float next=Math.max(0f,Math.min(1f,edge*(startX-dragX)/previous.getWidth()));
        // The finger has already moved while the next paragraph was laid out.
        // Join its trajectory over the first frames instead of teleporting.
        if(firstFrame!=0){
            long elapsed=android.os.SystemClock.uptimeMillis()-firstFrame;
            if(elapsed<68){
                float scale=Math.min(1f,(elapsed+13f)/Math.max(1,moveAt-downAt));
                next*=scale+(1-scale)*elapsed/68f;
                postOnAnimation(easeIn);
            }else firstFrame=0;
        }
        if(Math.round(next*previous.getWidth())!=Math.round(progress*previous.getWidth())){
            progress=next;
            invalidate();
        }
    }

    void swipe(int id,int edge){
        if(id<=0||(edge!=1&&edge!=-1)||active!=0||!tracking||web.getWidth()<=0||
            !cover(edge,0,1,true)){
            web.evaluateJavascript("globalThis.turnCover?.("+id+",false)",null);
            return;
        }
        swipe=id;
        int token=active;
        web.evaluateJavascript("globalThis.turnCover?.("+id+",true)",result->{
            if(token!=active)return;
            if(!"true".equals(result)){
                // WebView has already fallen back to its own animation.
                swipe=0;
                clear();
                return;
            }
            visibleDrag=true;
            firstFrame=android.os.SystemClock.uptimeMillis();
            followFinger();
            if(accepted!=null)settle();
            else if(tracking)removeCallbacks(expire);
        });
    }

    void release(int id,boolean commit){
        if(id!=swipe||id<=0||accepted!=null)return;
        accepted=commit;
        if(visibleDrag)settle();
    }

    private void settle(){
        removeCallbacks(easeIn);
        removeCallbacks(expire);
        postDelayed(expire,1500);
        float end=accepted?1f:0f;
        animation=ValueAnimator.ofFloat(progress,end);
        animation.setDuration(Math.min(230,Math.round(85+155*Math.abs(end-progress))));
        animation.setInterpolator(new PathInterpolator(.2f,.65f,.3f,1f));
        animation.addUpdateListener(a->{progress=(float)a.getAnimatedValue();invalidate();});
        animation.addListener(new AnimatorListenerAdapter(){
            @Override public void onAnimationEnd(Animator animator){
                if(accepted)clear();
                else{
                    // The old page must be live again before uncovering it.
                    int token=active;
                    web.evaluateJavascript("globalThis.turnFinished?.("+swipe+")",result->{
                        if(active!=token)return;
                        web.postVisualStateCallback(token,new WebView.VisualStateCallback(){
                            @Override public void onComplete(long requestId){if(active==token)clear();}
                        });
                    });
                }
            }
        });
        animation.start();
    }

    void ready(int token,boolean changed){
        if(token==0||token!=active||animation!=null)return;
        if(!changed){clear();return;}
        web.postVisualStateCallback(token,new WebView.VisualStateCallback(){
            @Override public void onComplete(long requestId){
                if(active!=token||previous==null)return;
                animation=ValueAnimator.ofFloat(0f,1f);
                animation.setDuration(185);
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
        float position=Math.round(-edge*progress*width);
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
        removeCallbacks(easeIn);
        active=0;
        if(swipe!=0){
            web.evaluateJavascript("globalThis.turnFinished?.("+swipe+")",null);
            swipe=0;
            visibleDrag=false;
            accepted=null;
        }
        if(animation!=null){animation.removeAllListeners();animation.cancel();animation=null;}
        previous=null;
        setVisibility(INVISIBLE);
    }
}
