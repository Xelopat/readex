package ru.readex.reader;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.function.Consumer;

final class LibraryCoverTile extends LinearLayout {
    private final Surface host;
    private final FrameLayout jacket;
    private final ImageView cover,selection;
    private final ImageButton actions;
    private final TextView placeholder,title,byline;
    private final ProgressBar progress;
    private final GradientDrawable backdrop=new GradientDrawable();
    private boolean selected;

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
        cover=new ImageView(host);
        cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        cover.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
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

        title=text(14,Surface.INK,Typeface.BOLD);
        title.setLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setGravity(Gravity.TOP|Gravity.START);
        LayoutParams heading=new LayoutParams(-1,-2);
        heading.topMargin=host.dp(6);
        addView(title,heading);
        byline=text(12,Surface.MUTED,Typeface.NORMAL);
        byline.setSingleLine(true);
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
        backdrop.setColor(ReadingAppearance.mix(appearance.control,appearance.accent,.09f));
        backdrop.setStroke(selected?host.dp(2):0,appearance.accent);
        selection.setBackground(cornerControl(selected?appearance.accent:0xb7232926));
        selection.setImageTintList(ColorStateList.valueOf(selected?appearance.paper:Color.WHITE));
    }

    void bind(Book book,String description,int percent,boolean selecting,boolean checked,CoverLoader covers,CatalogRules rules,
              Runnable activate,Runnable select,Consumer<View> menu){
        String name=book.displayTitle();
        String progressLabel=percent==100?host.getString(R.string.finished):percent<0?"":percent+"%";
        title.setText(name);
        byline.setText(progressLabel.isEmpty()?description:progressLabel+" · "+description);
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
}
