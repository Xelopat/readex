package ru.readex.reader;

import android.app.AlertDialog;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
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
        adapter.dialog=host.dialog().setTitle(R.string.card_gallery).setView(grid)
            .setPositiveButton(R.string.card_add_photo,(d,i)->host.pickCardPhoto(card))
            .setNegativeButton(R.string.close,null).create();
        adapter.dialog.setOnDismissListener(d->adapter.worker.shutdownNow());
        adapter.dialog.show();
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
        if(design.photo!=null){
            BitmapFactory.Options opts=new BitmapFactory.Options();
            opts.inSampleSize=4;
            return BitmapFactory.decodeFile(design.photo.getPath(),opts);
        }
        Bitmap b=Bitmap.createBitmap(240,300,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(b);
        Drawable backdrop=card.palette.getDrawable(design.drawable).mutate();
        backdrop.setBounds(0,0,240,300);
        backdrop.draw(c);
        if(design==CardDesign.FOX){
            c.scale(240f/IllustratedCard.W,300f/IllustratedCard.H);
            IllustratedCard.drawFox(host,c,new Path(),new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG));
        }
        return b;
    }

    static void importPhoto(Surface host,IllustratedCard card,Uri uri){
        AlertDialog loading=host.dialog().setView(new ProgressBar(host)).setCancelable(false).show();
        new Thread(()->{
            try{
                File photo=CardPhoto.save(host.getApplicationContext(),uri);
                host.runOnUiThread(()->{
                    if(host.isDestroyed()||host.isFinishing())return;
                    loading.dismiss();
                    if(card!=null&&card.isAttachedToWindow())card.refreshPhotos(photo.getName());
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
}
