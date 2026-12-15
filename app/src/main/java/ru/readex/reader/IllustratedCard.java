package ru.readex.reader;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.Toast;
import java.util.List;

/** The preview and the shared PNG use the very same bitmap. */
abstract class IllustratedCard extends View {
    static final int W=1080,H=1350;
    static final Typeface SERIF=Typeface.create("serif",Typeface.NORMAL);
    static final Typeface LABEL=Typeface.create("sans-serif-medium",Typeface.NORMAL);
    final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    // Drawing the artwork can leave translucent ink or a shader on p.
    private final Paint previewPaint=new Paint(Paint.FILTER_BITMAP_FLAG);
    final Path path=new Path();
    final Bitmap art=Bitmap.createBitmap(W,H,Bitmap.Config.ARGB_8888);
    private final int slop;
    private float downX,downY;
    private boolean swiping,canceled;
    private List<CardDesign> designs;
    private CardDesign design;
    private ImageButton gallery;
    private Runnable redraw;

    IllustratedCard(Context context){
        super(context);
        designs=CardDesign.available(context);
        design=CardDesign.load(context,designs);
        slop=ViewConfiguration.get(context).getScaledTouchSlop();
    }

    FrameLayout preview(Surface host){
        FrameLayout container=new FrameLayout(host);
        container.addView(this,new FrameLayout.LayoutParams(-1,-2));
        gallery=new ImageButton(host);
        gallery.setImageResource(R.drawable.card_gallery);
        gallery.setContentDescription(host.getString(R.string.card_gallery));
        gallery.setTooltipText(gallery.getContentDescription());
        gallery.setBackground(null);
        gallery.setOnClickListener(v->showGallery());
        container.addView(gallery,new FrameLayout.LayoutParams(host.dp(48),host.dp(48),Gravity.TOP|Gravity.END));
        updateGallery();
        return container;
    }

    @Override public void setEnabled(boolean enabled){
        super.setEnabled(enabled);
        updateGallery();
    }

    private void updateGallery(){
        if(gallery==null)return;
        gallery.setVisibility(wrapped()?GONE:VISIBLE);
        gallery.setEnabled(isEnabled());
        gallery.setColorFilter(ink);
    }

    void onChange(Runnable render){
        redraw=render;
        setOnClickListener(v->changeDesign(1));
    }

    String designName(){return getContext().getString(design.label);}
    String designId(){return design.id;}

    private void showGallery(){
        if(isEnabled()&&!wrapped()&&getContext() instanceof Surface)
            CardGallery.show((Surface)getContext(),this,designs,design);
    }

    void refreshPhotos(String id){
        designs=CardDesign.available(getContext());
        for(CardDesign candidate:designs)if(candidate.id.equals(id)){select(candidate);return;}
        select(CardDesign.FOX);
    }

    private void changeDesign(int step){
        select(designs.get(Math.floorMod(designs.indexOf(design)+step,designs.size())));
    }

    void select(CardDesign selected){
        if(!isEnabled()||wrapped()||redraw==null)return;
        design=selected;
        redraw.run();
        design.remember(getContext());
        announceForAccessibility(designName());
    }

    @Override public boolean onTouchEvent(MotionEvent event){
        if(wrapped()||!isEnabled())return super.onTouchEvent(event);
        float dx=Math.abs(event.getX()-downX),dy=Math.abs(event.getY()-downY);
        switch(event.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                downX=event.getX();downY=event.getY();
                swiping=canceled=false;
                break;
            case MotionEvent.ACTION_MOVE:
                if(!swiping&&dx>slop&&dx>dy*1.5f){
                    swiping=true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                break;
            case MotionEvent.ACTION_UP:
                if(canceled)break;
                if(!swiping&&dx<slop&&dy<slop){
                    if(downX<getWidth()/2f)changeDesign(-1);
                    else performClick();
                }
                else if(dx>Math.max(slop*2,getWidth()/10)&&dx>dy*1.5f)
                    changeDesign(event.getX()<downX?1:-1);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                canceled=true;
                break;
        }
        return true;
    }

    Bitmap image(){return art;}

    boolean wrapped(){return false;}

    @Override protected void onMeasure(int width,int height){
        int w=MeasureSpec.getSize(width);
        setMeasuredDimension(w,w*H/W);
    }
    @Override protected void onDraw(Canvas c){
        c.save();
        c.scale(getWidth()/(float)W,getHeight()/(float)H);
        c.drawBitmap(art,0,0,previewPaint);
        c.restore();
    }

    int ink,accent;
    abstract void drawContent(Canvas canvas);

    // Draw on the decoded JPEG, leaving the active card and its saved choice intact.
    void drawPhotoPreview(Bitmap photo){
        int oldInk=ink,oldAccent=accent;
        try{
            Canvas canvas=new Canvas(photo);
            shadePhoto(canvas,photo);
            drawContent(canvas);
        }finally{
            ink=oldInk;
            accent=oldAccent;
        }
    }

    private void shadePhoto(Canvas c,Bitmap photo){
        boolean light=lightArea(photo,.05f,.58f);
        boolean lightFooter=lightArea(photo,.91f,.99f);
        int shade=light?0x85fff9ee:0x9e091220;
        p.setAlpha(255);
        p.setShader(new LinearGradient(0,0,0,H,new int[]{shade,shade,Color.TRANSPARENT,lightFooter?0xccfff9ee:0xc3091220},
            new float[]{0,.58f,.81f,1},Shader.TileMode.CLAMP));
        c.drawRect(0,0,W,H,p);
        p.setShader(null);
        ink=light?0xff152337:Color.WHITE;
        accent=light?0xff692510:0xffffe0aa;
        brand(c,lightFooter?0xff152337:Color.WHITE);
    }

    Canvas begin(){
        Canvas c=new Canvas(art);
        if(design.photo!=null){
            Bitmap photo=BitmapFactory.decodeFile(design.photo.getPath());
            if(photo!=null){
                p.setAlpha(255);
                c.drawBitmap(photo,null,new Rect(0,0,W,H),p);
                shadePhoto(c,photo);
                photo.recycle();
                updateGallery();
                invalidate();
                return c;
            }
            Toast.makeText(getContext(),R.string.read_image_failed,Toast.LENGTH_SHORT).show();
            design=CardDesign.FOX;
        }
        Drawable backdrop=getContext().getDrawable(design.drawable);
        backdrop.setBounds(0,0,W,H);
        backdrop.draw(c);
        ink=design.ink;
        accent=design.accent;
        brand(c,ink);
        updateGallery();
        invalidate();
        return c;
    }

    private static boolean lightArea(Bitmap image,float top,float bottom){
        int light=0;
        for(int row=0;row<8;row++){
            int y=(int)(image.getHeight()*(top+(bottom-top)*(row+.5f)/8));
            for(int col=0;col<12;col++){
                int x=(int)(image.getWidth()*(col+.5f)/12);
                if(Color.luminance(image.getPixel(x,y))>.4f)light++;
            }
        }
        return light>=60;
    }

    private void brand(Canvas c,int ink){
        String name=getContext().getString(R.string.year_brand);
        p.setColor(ink);
        p.setTextAlign(Paint.Align.LEFT);
        p.setTypeface(LABEL);
        p.setTextSize(51);
        float labelWidth=p.measureText(name);
        float left=(W-labelWidth-68)/2;
        Drawable books=getContext().getDrawable(R.drawable.pochitay_bookshelf_foreground).mutate();
        books.setTint(ink);
        // The launcher foreground includes the adaptive icon safe area.
        int center=Math.round(left+25);
        books.setBounds(center-54,1240,center+54,1348);
        books.draw(c);
        c.drawText(name,left+68,1294-(p.ascent()+p.descent())/2,p);
    }
}
