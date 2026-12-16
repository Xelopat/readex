package ru.readex.reader;

import android.app.AlertDialog;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.format.Formatter;
import android.view.*;
import android.widget.*;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class CardGallery extends BaseAdapter {
    private static final int BUILTIN=0,COZY=1,PHOTOS=2;
    private final Surface host;
    private final IllustratedCard card;
    private final List<CardDesign> designs=new java.util.ArrayList<>();
    private final ExecutorService worker=Executors.newFixedThreadPool(3);
    private final ImageButton[] tabs=new ImageButton[3];
    private final GridView grid;
    private final TextView title,usage;
    private final Button download,add;
    private AlertDialog dialog;
    private int page,remaining,failed;
    private boolean checking;

    static void show(Surface host,IllustratedCard card){
        new CardGallery(host,card);
    }

    private CardGallery(Surface host,IllustratedCard card){
        this.host=host;
        this.card=card;
        int gap=host.dp(8);
        LinearLayout body=new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(gap*2,gap*2,gap*2,0);
        LinearLayout nav=new LinearLayout(host);
        body.addView(nav,-1,-2);
        String[] names={"Tapex",host.getString(R.string.card_cozy),host.getString(R.string.card_photos)};
        int[] icons={R.drawable.pochitay_bookshelf_foreground,R.drawable.card_cozy,R.drawable.card_gallery};
        for(int i=0;i<tabs.length;i++){
            int index=i;
            ImageButton tab=new ImageButton(host,null,android.R.attr.borderlessButtonStyle);
            tab.setPadding(0,0,0,0);
            tab.setImageResource(icons[i]);
            tab.setScaleType(i==BUILTIN?ImageView.ScaleType.FIT_CENTER:ImageView.ScaleType.CENTER);
            tab.setContentDescription(names[i]);
            tab.setTooltipText(names[i]);
            tab.setOnClickListener(v->selectPage(index));
            tabs[i]=tab;
            nav.addView(tab,new LinearLayout.LayoutParams(0,host.dp(48),1));
        }
        title=new TextView(host);
        title.setTextSize(18);
        host.themedText(title,Surface.INK,Typeface.BOLD);
        title.setPadding(gap/2,gap*2,gap/2,gap);
        body.addView(title,-1,-2);
        usage=new TextView(host);
        host.themedText(usage,Surface.MUTED,Typeface.NORMAL);
        usage.setPadding(gap/2,0,0,gap);
        body.addView(usage,-1,-2);

        download=action(R.drawable.font_download);
        download.setVisibility(View.GONE);
        body.addView(download,-1,-2);
        add=action(R.drawable.card_gallery);
        add.setText(R.string.card_add_photo);
        add.setOnClickListener(v->{dialog.dismiss();host.pickCardPhoto(card);});
        add.setEnabled(card.accepts(CardDesign.FOX));
        body.addView(add,-1,-2);

        grid=new GridView(host);
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(gap);
        grid.setVerticalSpacing(gap);
        grid.setAdapter(this);
        grid.setOnItemClickListener((parent,v,index,id)->{
            CardDesign choice=getItem(index);
            if(!card.accepts(choice)){
                Toast.makeText(host,R.string.card_too_long,Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            card.select(choice);
        });
        grid.setOnItemLongClickListener((parent,v,index,id)->remove(getItem(index)));
        body.addView(grid,new LinearLayout.LayoutParams(-1,0,1));
        FrameLayout panel=new FrameLayout(host);
        int height=Math.max(180,Math.min(548,host.getResources().getConfiguration().screenHeightDp-132));
        panel.addView(body,new FrameLayout.LayoutParams(-1,host.dp(height)));
        dialog=host.dialog().setView(panel).setNegativeButton(R.string.close,null).create();
        dialog.setOnDismissListener(d->{
            worker.shutdownNow();
            if(remaining>0&&card.isAttachedToWindow())card.reloadDesigns();
        });
        selectPage(BUILTIN);
        dialog.show();
    }

    private Button action(int icon){
        Button button=new Button(host,null,android.R.attr.borderlessButtonStyle);
        button.setAllCaps(false);
        button.setTextSize(15);
        host.themedText(button,Surface.GREEN,Typeface.BOLD);
        android.graphics.drawable.Drawable drawable=host.getDrawable(icon).mutate();
        drawable.setTint(host.appearance.accent);
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(drawable,null,null,null);
        button.setCompoundDrawablePadding(host.dp(8));
        button.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        button.setPaddingRelative(host.dp(6),0,host.dp(6),0);
        button.setMinHeight(host.dp(48));
        return button;
    }

    private void selectPage(int target){
        page=target;
        for(int i=0;i<tabs.length;i++){
            boolean active=page==i;
            tabs[i].setSelected(active);
            tabs[i].setColorFilter(active?host.appearance.accent:host.appearance.muted);
            GradientDrawable fill=new GradientDrawable();
            fill.setCornerRadius(host.dp(12));
            fill.setColor(active?host.appearance.control:Color.TRANSPARENT);
            tabs[i].setBackground(fill);
        }
        title.setText(tabs[page].getContentDescription());
        designs.clear();
        long bytes=0;
        for(CardDesign d:card.backgrounds()){
            int group=d.photo!=null?PHOTOS:d.download!=null?COZY:BUILTIN;
            if(group==page){
                designs.add(d);
                if(d.photo!=null)bytes+=d.photo.length();
            }
        }
        usage.setVisibility(bytes>0?View.VISIBLE:View.GONE);
        if(bytes>0)usage.setText(host.getString(R.string.card_storage,Formatter.formatShortFileSize(host,bytes)));
        add.setVisibility(page==PHOTOS?View.VISIBLE:View.GONE);
        download.setVisibility(page==COZY&&remaining>0?View.VISIBLE:View.GONE);
        grid.setNumColumns(page==BUILTIN&&host.getResources().getConfiguration().screenHeightDp>=620?2:3);
        notifyDataSetChanged();
        grid.setSelection(0);
        if(page==COZY&&remaining==0)checkAlbum();
    }

    private boolean remove(CardDesign item){
        if(item.photo==null&&(item.download==null||remaining>0||checking))return false;
        File file=item.photo!=null?item.photo:item.download.file;
        host.dialog().setMessage(item.photo!=null?R.string.card_delete_photo:R.string.card_delete_download)
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(R.string.delete,(d,b)->{
                if(!file.delete()&&file.exists()){
                    Toast.makeText(host,R.string.save_background_failed,Toast.LENGTH_SHORT).show();
                    return;
                }
                card.reloadDesigns();
                selectPage(page);
            }).show();
        return true;
    }

    private void checkAlbum(){
        if(checking)return;
        checking=true;
        worker.execute(()->{
            List<CardCatalog.Entry> missing=new java.util.ArrayList<>();
            for(CardCatalog.Entry item:CardCatalog.entries(host)){
                if(Thread.currentThread().isInterrupted())return;
                if(!item.validated())missing.add(item);
            }
            host.runOnUiThread(()->{
                checking=false;
                if(!dialog.isShowing()||page!=COZY||missing.isEmpty())return;
                long bytes=0;
                for(CardCatalog.Entry item:missing)bytes+=item.source.length;
                download.setEnabled(true);
                download.setVisibility(View.VISIBLE);
                download.setText(host.getString(R.string.card_pack_get,missing.size(),Formatter.formatShortFileSize(host,bytes)));
                download.setOnClickListener(v->download(missing));
            });
        });
    }

    private void download(List<CardCatalog.Entry> missing){
        if(remaining>0)return;
        remaining=missing.size();
        failed=0;
        download.setEnabled(false);
        download.setText(host.getString(R.string.card_pack_loading,0,remaining));
        for(CardCatalog.Entry item:missing)worker.execute(()->{
            if(Thread.currentThread().isInterrupted())return;
            boolean ok;
            try{item.fetch();ok=true;}
            catch(IOException|RuntimeException error){ok=false;}
            boolean success=ok;
            host.runOnUiThread(()->{
                if(!dialog.isShowing()||host.isFinishing()||host.isDestroyed())return;
                if(!success)failed++;
                remaining--;
                download.setText(host.getString(R.string.card_pack_loading,missing.size()-remaining,missing.size()));
                if(remaining>0)return;
                if(failed>0)Toast.makeText(host,host.getString(R.string.card_pack_failed,failed),Toast.LENGTH_LONG).show();
                card.reloadDesigns();
                if(page==COZY)selectPage(COZY);
            });
        });
    }

    @Override public int getCount(){return designs.size();}
    @Override public CardDesign getItem(int i){return designs.get(i);}
    @Override public long getItemId(int i){return i;}

    @Override public View getView(int i,View recycled,ViewGroup parent){
        ImageView tile=recycled instanceof ImageView?(ImageView)recycled:new ImageView(host){
            @Override protected void onMeasure(int width,int height){
                int w=MeasureSpec.getSize(width);
                setMeasuredDimension(w,w*5/4);
            }
        };
        CardDesign design=getItem(i);
        tile.setTag(design);
        tile.setContentDescription(design.name(host)+(design.photo==null?"":" "+(i+1)));
        tile.setScaleType(ImageView.ScaleType.FIT_XY);
        GradientDrawable edge=new GradientDrawable();
        edge.setCornerRadius(host.dp(9));
        boolean active=design.id.equals(card.designId());
        edge.setStroke(host.dp(active?3:1),active?host.appearance.accent:host.appearance.line);
        edge.setColor(Color.TRANSPARENT);
        tile.setForeground(edge);
        GradientDrawable background=new GradientDrawable();
        background.setColor(host.appearance.pressed);
        background.setCornerRadius(host.dp(9));
        tile.setBackground(background);
        tile.setClipToOutline(true);
        tile.setImageDrawable(null);
        if(!worker.isShutdown())worker.execute(()->{
            if(worker.isShutdown())return;
            Bitmap bitmap=thumbnail(design);
            host.runOnUiThread(()->{
                if(dialog.isShowing()&&tile.getTag()==design)tile.setImageBitmap(bitmap);
            });
        });
        return tile;
    }

    private Bitmap thumbnail(CardDesign design){
        BitmapFactory.Options opts=new BitmapFactory.Options();
        if(design.download!=null)return design.download.decode(4);
        opts.inSampleSize=design.photo==null?2:4;
        if(design.photo!=null)return BitmapFactory.decodeFile(design.photo.getPath(),opts);
        Bitmap source=BitmapFactory.decodeResource(host.getResources(),design.drawable,opts);
        Bitmap tile=Bitmap.createBitmap(source.getWidth(),source.getHeight(),Bitmap.Config.ARGB_8888);
        design.drawIllustration(new Canvas(tile),source);
        source.recycle();
        return tile;
    }

    static void importPhoto(Surface host,IllustratedCard card,Uri uri){
        if(card==null||!card.isAttachedToWindow())return;
        AlertDialog loading=host.dialog().setView(new ProgressBar(host)).setCancelable(false).show();
        new Thread(()->{
            try{
                byte[] jpeg=CardPhoto.prepare(host.getApplicationContext(),uri);
                BitmapFactory.Options opts=new BitmapFactory.Options();
                opts.inMutable=true;
                Bitmap photo=BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,opts);
                if(photo==null)throw new IOException("Cannot preview photo");
                host.runOnUiThread(()->{
                    if(host.isDestroyed()||host.isFinishing())return;
                    loading.dismiss();
                    if(card.isAttachedToWindow())preview(host,card,jpeg,photo);
                });
            }catch(IOException|RuntimeException failure){
                host.runOnUiThread(()->{
                    if(host.isDestroyed()||host.isFinishing())return;
                    loading.dismiss();
                    Toast.makeText(host,R.string.read_image_failed,Toast.LENGTH_SHORT).show();
                });
            }
        },"import-card-photo").start();
    }

    private static void preview(Surface host,IllustratedCard card,byte[] jpeg,Bitmap photo){
        card.drawPhotoPreview(photo);
        LinearLayout body=new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        ImageView image=new ImageView(host);
        image.setAdjustViewBounds(true);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImageBitmap(photo);
        image.setContentDescription(host.getString(R.string.preview));
        body.addView(image,new LinearLayout.LayoutParams(-1,-2,1));
        TextView size=new TextView(host);
        size.setText(host.getString(R.string.card_copy_size,Formatter.formatFileSize(host,jpeg.length)));
        size.setPadding(host.dp(20),host.dp(12),host.dp(20),0);
        body.addView(size,-1,-2);
        AlertDialog dialog=host.dialog().setView(body)
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(R.string.save,null).show();
        int width=Math.min(384,host.getResources().getConfiguration().screenWidthDp-24);
        dialog.getWindow().setLayout(host.dp(width),-2);
        dialog.getWindow().getDecorView().setClipToOutline(true);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            v.setEnabled(false);
            dialog.setCancelable(false);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
            new Thread(()->{
                try{
                    File file=CardPhoto.save(host.getApplicationContext(),jpeg);
                    host.runOnUiThread(()->{
                        if(host.isDestroyed()||host.isFinishing())return;
                        dialog.dismiss();
                        if(card.isAttachedToWindow())card.refreshPhotos(file.getName());
                    });
                }catch(IOException|SecurityException failure){
                    host.runOnUiThread(()->{
                        if(host.isDestroyed()||host.isFinishing())return;
                        dialog.setCancelable(true);
                        v.setEnabled(true);
                        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);
                        Toast.makeText(host,R.string.save_background_failed,Toast.LENGTH_SHORT).show();
                    });
                }
            },"save-card-photo").start();
        });
    }
}
