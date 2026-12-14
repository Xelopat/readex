package ru.readex.reader;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.List;
import java.util.function.Consumer;

final class LibraryCoverTile extends LinearLayout {
    private final Surface host;
    private final FrameLayout jacket;
    private final ImageView cover,selection,disclosure;
    private final ImageButton actions;
    private final TextView placeholder,title,byline;
    private final ProgressBar progress;
    private final GradientDrawable backdrop=new GradientDrawable();
    private CoverStack collectionCovers;
    private boolean selected,collection;

    LibraryCoverTile(Surface host){
        super(host);
        this.host=host;
        setOrientation(VERTICAL);
        setGravity(Gravity.TOP);
        setFocusable(true);
        setClickable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);

        jacket=new FrameLayout(host){
            @Override protected void onMeasure(int widthSpec,int heightSpec){
                int width=MeasureSpec.getSize(widthSpec);
                super.onMeasure(widthSpec,MeasureSpec.makeMeasureSpec(Math.round(width*1.46f),MeasureSpec.EXACTLY));
            }
        };
        backdrop.setCornerRadius(host.dp(8));
        jacket.setBackground(backdrop);
        jacket.setClipToOutline(true);
        addView(jacket,new LayoutParams(-1,-2));

        placeholder=text(15,Surface.MUTED,Typeface.BOLD);
        placeholder.setGravity(Gravity.CENTER);
        placeholder.setLetterSpacing(.08f);
        jacket.addView(placeholder,new FrameLayout.LayoutParams(-1,-1));
        cover=new WidthCropCover(host);
        jacket.addView(cover,new FrameLayout.LayoutParams(-1,-1));

        progress=new ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setMinimumHeight(0);
        progress.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        jacket.addView(progress,new FrameLayout.LayoutParams(-1,host.dp(4),Gravity.BOTTOM));
        host.bindAppearance(progress,a->{
            progress.setProgressTintList(ColorStateList.valueOf(a.accent));
            progress.setProgressBackgroundTintList(ColorStateList.valueOf(ReadingAppearance.mix(a.paper,a.muted,.32f)));
        });

        actions=new ImageButton(host);
        actions.setScaleType(ImageView.ScaleType.CENTER);
        actions.setImageResource(R.drawable.library_more);
        actions.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        actions.setPadding(0,0,0,0);
        actions.setStateListAnimator(null);
        actions.setBackground(cornerControl(0xb7232926));
        jacket.addView(actions,new FrameLayout.LayoutParams(host.dp(44),host.dp(44),Gravity.TOP|Gravity.END));

        selection=new ImageView(host);
        selection.setScaleType(ImageView.ScaleType.CENTER);
        selection.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        jacket.addView(selection,new FrameLayout.LayoutParams(host.dp(44),host.dp(44),Gravity.TOP|Gravity.END));

        disclosure=new ImageView(host);
        disclosure.setScaleType(ImageView.ScaleType.CENTER);
        disclosure.setImageResource(R.drawable.library_disclosure);
        disclosure.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        disclosure.setBackground(cornerControl(0xb7232926));
        disclosure.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        disclosure.setVisibility(GONE);
        jacket.addView(disclosure,new FrameLayout.LayoutParams(host.dp(44),host.dp(44),Gravity.TOP|Gravity.END));

        title=text(14,Surface.INK,Typeface.BOLD);
        title.setLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setGravity(Gravity.TOP|Gravity.START);
        LayoutParams heading=new LayoutParams(-1,-2);
        heading.topMargin=host.dp(6);
        addView(title,heading);
        byline=text(12,Surface.MUTED,Typeface.NORMAL);
        byline.setMaxLines(2);
        byline.setEllipsize(TextUtils.TruncateAt.END);
        addView(byline,new LayoutParams(-1,-2));
        host.bindAppearance(this,this::paint);
    }

    private TextView text(int size,int role,int weight){
        TextView view=new TextView(host);
        view.setTextSize(size);
        view.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        host.themedText(view,role,weight);
        return view;
    }

    private RippleDrawable cornerControl(int color){
        GradientDrawable disk=new GradientDrawable();
        disk.setShape(GradientDrawable.OVAL);
        disk.setColor(color);
        int margin=host.dp(8);
        return new RippleDrawable(ColorStateList.valueOf(0x66ffffff),new InsetDrawable(disk,margin),null);
    }

    private void paint(ReadingAppearance appearance){
        int tint=collection?Color.TRANSPARENT:ReadingAppearance.mix(appearance.control,appearance.accent,.09f);
        backdrop.setColor(tint);
        cover.setBackgroundColor(tint);
        backdrop.setStroke(selected&&!collection?host.dp(2):0,appearance.accent);
        selection.setBackground(cornerControl(selected?appearance.accent:0xb7232926));
        selection.setImageTintList(ColorStateList.valueOf(selected?appearance.paper:Color.WHITE));
    }

    void bind(Book book,String description,int percent,boolean selecting,boolean checked,CoverLoader covers,CatalogRules rules,
              Runnable activate,Runnable select,Consumer<View> menu){
        collection=false;
        placeholder.setVisibility(VISIBLE);
        disclosure.setVisibility(GONE);
        if(collectionCovers!=null)collectionCovers.setVisibility(GONE);
        String name=book.displayTitle();
        String progressLabel=percent==100?host.getString(R.string.finished):percent<0?"":percent+"%";
        title.setText(name);
        byline.setMaxLines(2);
        byline.setText(description);
        placeholder.setText(book.type());
        progress.setProgress(Math.max(0,percent));
        progress.setVisibility(percent>0?VISIBLE:GONE);
        selected=selecting&&checked;
        setActivated(selected);
        setContentDescription(progressLabel.isEmpty()?name+", "+description:name+", "+description+", "+progressLabel);
        if(Build.VERSION.SDK_INT>=30)setStateDescription(selecting?host.getString(checked?R.string.book_selected:R.string.book_not_selected):null);
        actions.setVisibility(menu==null?GONE:VISIBLE);
        if(menu!=null){
            String label=host.getString(R.string.actions_for_book,name);
            actions.setContentDescription(label);
            actions.setTooltipText(label);
            actions.setOnClickListener(menu::accept);
        }else actions.setOnClickListener(null);
        selection.setVisibility(selecting?VISIBLE:GONE);
        selection.setImageResource(checked?R.drawable.library_checked:R.drawable.library_unchecked);
        setOnClickListener(view->activate.run());
        setOnLongClickListener(view->{select.run();return true;});
        paint(host.appearance);
        covers.bind(cover,book,rules);
    }

    void bindCollection(String name,boolean group,boolean special,List<Book> books,boolean selecting,int selectedCount,boolean files,CoverLoader covers,CatalogRules rules,
                        Runnable open,Runnable longOpen){
        collection=true;
        selected=selecting&&selectedCount==books.size();
        setActivated(selected);
        title.setText(name);
        String kind=host.getString(group?R.string.group:R.string.series);
        String count=host.getString(files?R.string.files_count:group?R.string.books_count:R.string.volumes_count,books.size());
        String summary=selectedCount>0?host.getString(R.string.collection_selected_count,count,selectedCount):count;
        byline.setMaxLines(1);
        byline.setText(selectedCount>0&&!selected?selectedCount+"/"+books.size():
            special?count:host.getString(R.string.library_cover_collection,kind,books.size()));
        setContentDescription(name+", "+(special?"":kind+", ")+summary);
        if(Build.VERSION.SDK_INT>=30)setStateDescription(selecting?host.getString(selected?R.string.book_selected:R.string.book_not_selected):null);
        placeholder.setVisibility(GONE);
        cover.setTag(null);
        cover.setImageDrawable(null);
        cover.setVisibility(GONE);
        progress.setVisibility(GONE);
        selection.setVisibility(selecting?VISIBLE:GONE);
        selection.setImageResource(selected?R.drawable.library_checked:R.drawable.library_unchecked);
        actions.setVisibility(GONE);
        actions.setOnClickListener(null);
        if(collectionCovers==null){
            collectionCovers=new CoverStack(host);
            jacket.addView(collectionCovers,new FrameLayout.LayoutParams(-1,-1));
        }
        collectionCovers.setVisibility(VISIBLE);
        collectionCovers.bind(books,covers,rules);
        disclosure.setVisibility(selecting?GONE:VISIBLE);
        disclosure.bringToFront();
        selection.bringToFront();
        setOnClickListener(view->open.run());
        setOnLongClickListener(view->{longOpen.run();return true;});
        paint(host.appearance);
    }

    private static final class WidthCropCover extends ImageView {
        private Runnable onImage;
        private boolean hasImage;
        WidthCropCover(Surface host){
            super(host);
            setScaleType(ScaleType.MATRIX);
            setCropToPadding(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override public void setImageBitmap(Bitmap bitmap){
            super.setImageBitmap(bitmap);
            hasImage=bitmap!=null;
            fitCoverWidth();
            if(onImage!=null)onImage.run();
        }

        @Override protected void onSizeChanged(int width,int height,int oldWidth,int oldHeight){
            super.onSizeChanged(width,height,oldWidth,oldHeight);
            fitCoverWidth();
        }

        private void fitCoverWidth(){
            Drawable drawable=getDrawable();
            if(drawable==null||getWidth()==0||drawable.getIntrinsicWidth()<=0||drawable.getIntrinsicHeight()<=0)return;
            float scale=(float)getWidth()/drawable.getIntrinsicWidth();
            float top=(getHeight()-drawable.getIntrinsicHeight()*scale)/2;
            Matrix fit=new Matrix();
            fit.setScale(scale,scale);
            fit.postTranslate(0,top);
            setImageMatrix(fit);
        }
    }

    private static final class CoverStack extends ViewGroup {
        private final WidthCropCover front,back;
        private final TextView fallback;

        CoverStack(Surface host){
            super(host);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            back=new WidthCropCover(host);
            front=new WidthCropCover(host);
            addCard(host,back).setRotation(8f);
            FrameLayout jacket=addCard(host,front);
            fallback=new TextView(host);
            host.themedText(fallback,Surface.INK,Typeface.BOLD);
            fallback.setTextSize(13);
            fallback.setGravity(Gravity.CENTER);
            fallback.setPadding(host.dp(6),0,host.dp(6),0);
            fallback.setMaxLines(4);
            fallback.setEllipsize(TextUtils.TruncateAt.END);
            jacket.addView(fallback,new FrameLayout.LayoutParams(-1,-1));
            front.onImage=back.onImage=()->fallback.setVisibility(
                !front.hasImage&&!back.hasImage?VISIBLE:GONE);
        }

        private FrameLayout addCard(Surface host,WidthCropCover image){
            FrameLayout frame=new FrameLayout(host);
            GradientDrawable edge=new GradientDrawable();
            edge.setCornerRadius(host.dp(5));
            frame.setBackground(edge);
            frame.setClipToOutline(true);
            edge.setColor(Color.TRANSPARENT);
            frame.addView(image,new FrameLayout.LayoutParams(-1,-1));
            addView(frame);
            return frame;
        }

        void bind(List<Book> books,CoverLoader covers,CatalogRules rules){
            fallback.setText(books.get(0).displayTitle());
            getChildAt(0).setVisibility(books.size()>1?VISIBLE:GONE);
            if(books.size()>1)covers.bind(back,books.get(1),rules);
            else{
                back.setTag(null);
                back.setImageBitmap(null);
                back.setVisibility(INVISIBLE);
            }
            covers.bind(front,books.get(0),rules);
        }

        @Override protected void onMeasure(int widthSpec,int heightSpec){
            int width=MeasureSpec.getSize(widthSpec),height=MeasureSpec.getSize(heightSpec);
            int cardWidth=MeasureSpec.makeMeasureSpec(Math.round(width*.74f),MeasureSpec.EXACTLY);
            int cardHeight=MeasureSpec.makeMeasureSpec(Math.round(height*.74f),MeasureSpec.EXACTLY);
            for(int i=0;i<getChildCount();i++)getChildAt(i).measure(cardWidth,cardHeight);
            setMeasuredDimension(width,height);
        }

        @Override protected void onLayout(boolean changed,int left,int top,int right,int bottom){
            int width=right-left,height=bottom-top;
            place(getChildAt(0),Math.round(width*.18f),Math.round(height*.085f));
            place(getChildAt(1),Math.round(width*(getChildAt(0).getVisibility()==GONE?.13f:.06f)),Math.round(height*.17f));
        }

        private void place(View card,int x,int y){
            card.layout(x,y,x+card.getMeasuredWidth(),y+card.getMeasuredHeight());
        }
    }
}
