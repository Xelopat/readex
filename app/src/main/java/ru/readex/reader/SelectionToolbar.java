package ru.readex.reader;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.view.*;
import android.webkit.WebView;
import android.widget.*;
import org.json.JSONTokener;
import org.json.JSONObject;
import org.json.JSONException;

/** Native actions stay outside the book frame. The page supplies geometry, never an intent. */
final class SelectionToolbar {
    private final Surface host;
    private final FrameLayout root;
    private final WebView web;
    private LinearLayout bar,buttons;
    private HorizontalScrollView strip;
    private TextActions actions;
    private int generation;
    private Magnifier lens;
    private boolean down;
    private float dx,dy;

    SelectionToolbar(Surface host,FrameLayout root,WebView web){
        this.host=host;this.root=root;this.web=web;
    }

    private void add(TextActions.Item item){
        ImageButton button=new ImageButton(host);
        button.setContentDescription(item.label);
        button.setTooltipText(item.label);
        button.setImageDrawable(item.icon(host,Color.WHITE));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff),null,
            new android.graphics.drawable.ColorDrawable(Color.WHITE)));
        button.setPadding(host.dp(12),host.dp(12),host.dp(12),host.dp(12));
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setOnClickListener(v->{
            if(item==actions.more)actions.overflow(this::perform);
            else perform(item);
        });
        (item==actions.more?bar:buttons).addView(button,new LinearLayout.LayoutParams(host.dp(48),-1));
    }
    private void build(){
        actions=new TextActions(host);
        bar=new LinearLayout(host);
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(0xf02a3137);
        bg.setCornerRadius(host.dp(16));
        bar.setBackground(bg);
        bar.setClipToOutline(true);
        bar.setElevation(host.dp(5));
        buttons=new LinearLayout(host);
        strip=new HorizontalScrollView(host);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setHorizontalFadingEdgeEnabled(true);
        strip.setFadingEdgeLength(host.dp(14));
        strip.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        strip.addView(buttons,new FrameLayout.LayoutParams(-2,-1));
        bar.addView(strip,new LinearLayout.LayoutParams(0,-1,1));
        for(TextActions.Item item:actions.pinned)add(item);
        if(actions.hasOverflow())add(actions.more);
        bar.setVisibility(View.GONE);
        root.addView(bar);
    }
    void invalidate(){
        hide();
        if(bar!=null)root.removeView(bar);
        bar=buttons=null;
        strip=null;
        actions=null;
    }
    void hide(){
        generation++;
        if(bar!=null)bar.setVisibility(View.GONE);
        if(Build.VERSION.SDK_INT>=28&&lens!=null){lens.dismiss();lens=null;}
    }
    private static int number(Uri uri,String name,int fallback){
        try{return Integer.parseInt(uri.getQueryParameter(name));}
        catch(NumberFormatException e){return fallback;}
    }
    void position(Uri uri){
        float scale=web.getWidth()/(float)Math.max(1,number(uri,"width",1));
        if(uri.getBooleanQueryParameter("drag",false)){
            hide();
            if(down&&Build.VERSION.SDK_INT>=28){
                dx=number(uri,"dx",0)*scale;
                dy=number(uri,"dy",0)*scale;
                lens=new Magnifier(web);
            }
            return;
        }
        hide();
        if(bar==null)build();
        int y=Math.round(number(uri,"y",0)*scale);
        int height=host.dp(48);
        int count=buttons.getChildCount()+(actions.hasOverflow()?1:0);
        int width=Math.min(host.dp(48)*count,web.getWidth()-host.dp(12));
        strip.scrollTo(0,0);
        FrameLayout.LayoutParams params=new FrameLayout.LayoutParams(width,height,Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        params.topMargin=Math.max(0,Math.min(y,web.getHeight()-height));
        bar.setLayoutParams(params);
        bar.setVisibility(View.VISIBLE);
    }
    void touch(MotionEvent e){
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN)down=true;
        if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL||action==MotionEvent.ACTION_POINTER_DOWN)down=false;
        if(Build.VERSION.SDK_INT<28||lens==null)return;
        if(!down){lens.dismiss();lens=null;}
        else if(action==MotionEvent.ACTION_MOVE)lens.show(e.getX()-web.getX()-dx,e.getY()-web.getY()-dy);
    }
    private void perform(TextActions.Item item){
        int token=generation;
        if(TextActions.BOOKMARK.equals(item.id)){
            web.evaluateJavascript("globalThis.saveSelectedPassage?.()",result->{
                if("true".equals(result))Toast.makeText(host,R.string.quote_bookmarked,Toast.LENGTH_SHORT).show();
            });
            return;
        }
        boolean image=TextActions.CARD.equals(item.id);
        String script=image?"globalThis.sharedPassage?.(true)":
            TextActions.SHARE.equals(item.id)?"globalThis.sharedPassage?.()":"globalThis.selectedPassage?.()";
        web.evaluateJavascript(script,json->{
            if(token!=generation||host.isFinishing()||host.isDestroyed()||json==null)return;
            try{
                Object value=new JSONTokener(json).nextValue();
                Runnable done=()->{
                    if(token==generation)web.evaluateJavascript("globalThis.dismissPassage?.()",null);
                };
                if(image&&value instanceof JSONObject){
                    JSONObject parts=(JSONObject)value;
                    QuoteCard.show(host,parts.getString("text"),parts.getString("source"),done);
                }else if(!image&&value instanceof String)actions.send(item,(String)value,done);
            }catch(JSONException ignored){}
        });
    }
}
