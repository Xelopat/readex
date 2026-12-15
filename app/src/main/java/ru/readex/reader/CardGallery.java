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
    private final Surface host;
    private final IllustratedCard card;
    private final List<CardDesign> designs;
    private final CardDesign current;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private AlertDialog dialog;

    private CardGallery(Surface host,IllustratedCard card,List<CardDesign> designs,CardDesign current){
        this.host=host;
        this.card=card;
        this.designs=designs;
        this.current=current;
    }

    static void show(Surface host,IllustratedCard card,List<CardDesign> designs,CardDesign current){
        CardGallery adapter=new CardGallery(host,card,designs,current);
        GridView grid=new GridView(host);
        int gap=host.dp(8);
        grid.setPadding(gap*2,gap*2,gap*2,gap);
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(gap);
        grid.setVerticalSpacing(gap);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent,v,index,id)->{
            adapter.dialog.dismiss();
            card.select(designs.get(index));
        });
        grid.setOnItemLongClickListener((parent,v,index,id)->{
            CardDesign item=designs.get(index);
            if(item.photo==null)return false;
            host.dialog().setMessage(R.string.card_delete_photo)
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(R.string.delete,(d,b)->{
                    if(!item.photo.delete()&&item.photo.exists()){
                        Toast.makeText(host,R.string.save_background_failed,Toast.LENGTH_SHORT).show();
                        return;
                    }
                    adapter.dialog.dismiss();
                    card.refreshPhotos(item==current?CardDesign.FOX.id:current.id);
                }).show();
            return true;
        });
        LinearLayout body=new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        TextView usage=new TextView(host);
        usage.setPadding(gap*3,gap, gap*3,0);
        usage.setVisibility(View.GONE);
        body.addView(usage,-1,-2);
        body.addView(grid,new LinearLayout.LayoutParams(-1,-2,1));
        adapter.dialog=host.dialog().setTitle(R.string.card_gallery).setView(body)
            .setPositiveButton(R.string.card_add_photo,(d,i)->host.pickCardPhoto(card))
            .setNegativeButton(R.string.close,null).create();
        adapter.dialog.setOnDismissListener(d->adapter.worker.shutdownNow());
        adapter.dialog.show();
        adapter.worker.execute(()->{
            long total=0;
            for(CardDesign item:designs)if(item.photo!=null)total+=item.photo.length();
            if(total==0)return;
            String size=Formatter.formatShortFileSize(host,total);
            host.runOnUiThread(()->{
                if(!adapter.dialog.isShowing())return;
                usage.setText(host.getString(R.string.card_storage,size));
                usage.setVisibility(View.VISIBLE);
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
        tile.setContentDescription(host.getString(design.label)+(design.photo==null?"":" "+(i+1)));
        tile.setScaleType(ImageView.ScaleType.FIT_XY);
        GradientDrawable edge=new GradientDrawable();
        edge.setCornerRadius(host.dp(9));
        edge.setStroke(host.dp(design==current?3:1),design==current?host.appearance.accent:host.appearance.line);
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
        opts.inSampleSize=design.photo==null?2:4;
        return design.photo==null?BitmapFactory.decodeResource(host.getResources(),design.drawable,opts):
            BitmapFactory.decodeFile(design.photo.getPath(),opts);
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
