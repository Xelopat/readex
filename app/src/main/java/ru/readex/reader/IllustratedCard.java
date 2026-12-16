package ru.readex.reader;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.BitmapDrawable;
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

    String designName(){return design.name(getContext());}
    CardCatalog.Entry layoutEntry(){return design.download;}
    boolean accepts(CardDesign candidate){return true;}

    // Preserve the saved choice if a particular quote is too long for it.
    void useBuiltIn(){design=CardDesign.FOX;}

    void reloadDesigns(){
        designs=CardDesign.available(getContext());
        for(CardDesign candidate:designs)if(candidate.id.equals(design.id)){
            design=candidate;
            return;
        }
        select(CardDesign.FOX);
    }
    String designId(){return design.id;}

    List<CardDesign> backgrounds(){return java.util.Collections.unmodifiableList(designs);}

    private void showGallery(){
        if(isEnabled()&&!wrapped()&&getContext() instanceof Surface){
            reloadDesigns();
            CardGallery.show((Surface)getContext(),this);
        }
    }

    void refreshPhotos(String id){
        designs=CardDesign.available(getContext());
        for(CardDesign candidate:designs)if(candidate.id.equals(id)){select(candidate);return;}
        select(CardDesign.FOX);
    }

    private void changeDesign(int step){
        int start=designs.indexOf(design);
        for(int i=1;i<designs.size();i++){
            CardDesign next=designs.get(Math.floorMod(start+step*i,designs.size()));
            if(accepts(next)){select(next);return;}
        }
    }

    void select(CardDesign selected){
        if(!isEnabled()||wrapped()||redraw==null)return;
        if(!accepts(selected)){
            Toast.makeText(getContext(),R.string.card_too_long,Toast.LENGTH_SHORT).show();
            return;
        }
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
        CardDesign original=design;
        design=CardDesign.FOX;
        int oldInk=ink,oldAccent=accent;
        try{
            Canvas canvas=new Canvas(photo);
            shadePhoto(canvas,photo);
            drawContent(canvas);
        }finally{
            design=original;
            ink=oldInk;
            accent=oldAccent;
        }
    }

    private void shadePhoto(Canvas c,Bitmap photo){
        boolean light=lightArea(photo,.05f,.58f);
        int shade=light?0x85fff9ee:0x9e091220;
        p.setAlpha(255);
        p.setShader(new LinearGradient(0,.58f*H,0,.81f*H,shade,shade&0x00ffffff,Shader.TileMode.CLAMP));
        c.drawRect(0,0,W,H,p);
        p.setShader(null);
        ink=light?0xff152337:Color.WHITE;
        accent=light?0xff692510:0xffffe0aa;
        brand(c,photo,Color.BLACK,Color.WHITE);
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
        if(design.download!=null){
            Bitmap image=design.download.decode(1);
            if(image!=null){
                c.drawBitmap(image,null,new Rect(0,0,W,H),previewPaint);
                image.recycle();
                ink=design.ink;
                accent=design.accent;
                brand(c,art,0xff152337,0xfffff7e9);
                updateGallery();
                invalidate();
                return c;
            }
            Toast.makeText(getContext(),R.string.card_invalid,Toast.LENGTH_SHORT).show();
            useBuiltIn();
        }
        BitmapDrawable backdrop=(BitmapDrawable)getContext().getDrawable(design.drawable);
        design.drawIllustration(c,backdrop.getBitmap());
        ink=design.ink;
        accent=design.accent;
        brand(c,art,ink,0xfffff7e9);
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

    // A single mask keeps the outline local to the icon and letters.
    private Bitmap signature;
    private java.nio.ByteBuffer signatureAlpha;

    private Bitmap signatureMask(){
        Paint label=new Paint(Paint.ANTI_ALIAS_FLAG);
        label.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));
        label.setTextSize(37);
        String name=getContext().getString(R.string.year_brand);
        int width=52+(int)Math.ceil(label.measureText(name));
        Bitmap mask=Bitmap.createBitmap(width,54,Bitmap.Config.ALPHA_8);
        Canvas canvas=new Canvas(mask);
        Drawable books=getContext().getDrawable(R.drawable.pochitay_bookshelf_foreground).mutate();
        books.setBounds(-20,-12,58,66);
        books.draw(canvas);
        canvas.drawText(name,49,27-(label.ascent()+label.descent())/2,label);
        signatureAlpha=java.nio.ByteBuffer.allocate(mask.getByteCount());
        mask.copyPixelsToBuffer(signatureAlpha);
        return mask;
    }

    // Compare both inks only where the logo or letters will be painted.
    // Use one colour for the entire wordmark, even on a split background.
    private boolean preferDarkInk(Bitmap background,int x,int y,int dark,int light){
        int w=signature.getWidth(),h=signature.getHeight();
        int stride=signature.getRowBytes();
        int[] pixels=new int[w*h];
        background.getPixels(pixels,0,w,x,y,w,h);
        double crossover=Math.sqrt((Color.luminance(dark)+.05)*(Color.luminance(light)+.05))-.05;
        int balance=0;
        for(int row=0;row<h;row+=2){
            for(int col=0;col<w;col+=2){
                int coverage=signatureAlpha.get(row*stride+col)&0xff;
                if(coverage==0)continue;
                balance+=Color.luminance(pixels[row*w+col])>=crossover?coverage:-coverage;
            }
        }
        return balance>=0;
    }

    private void brand(Canvas canvas,Bitmap background,int color,int paper){
        if(signature==null)signature=signatureMask();
        int x=W-38-signature.getWidth(),y=H-30-signature.getHeight();
        boolean dark=preferDarkInk(background,x,y,color,paper);
        Paint stamp=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        // Trace a narrow contrasting edge so the mark survives busy artwork.
        stamp.setColor(dark?paper:color);
        stamp.setAlpha(145);
        for(int i=0;i<8;i++){
            double angle=i*Math.PI/4;
            canvas.drawBitmap(signature,x+2.25f*(float)Math.cos(angle),y+2.25f*(float)Math.sin(angle),stamp);
        }
        stamp.setColor(dark?color:paper);
        canvas.drawBitmap(signature,x,y,stamp);
    }
}
