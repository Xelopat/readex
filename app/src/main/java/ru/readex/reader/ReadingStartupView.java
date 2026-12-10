package ru.readex.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.AtomicFile;
import android.widget.TextView;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Shows the last clean reading frame while the WebView restores that book. */
final class ReadingStartupView extends TextView {
    private static final String FILE_NAME="last-reading-page";
    private static final Object DISK=new Object();
    private static final ExecutorService WRITER=Executors.newSingleThreadExecutor();
    private static volatile Frame latest;
    private final Paint paint=new Paint();
    private final Rect destination=new Rect();
    private Bitmap preview;
    private int topInset;

    ReadingStartupView(Context context){super(context);}

    void showPreview(Book book){
        preview=book==null?null:read(getContext(),signature(getContext(),book));
        invalidate();
    }

    boolean showMatchingPreview(Book book,String position,int width,int height){
        Frame frame=latest;
        if(frame==null||position==null||!position.equals(frame.position)||
            !frame.signature.equals(signature(getContext(),book))||
            frame.image.getWidth()!=width||frame.image.getHeight()!=height-topInset)return false;
        preview=frame.image;
        invalidate();
        return true;
    }

    void setPreviewInset(int inset){
        if(inset==topInset)return;
        topInset=inset;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas){
        if(preview!=null&&preview.getWidth()==getWidth()&&preview.getHeight()==getHeight()-topInset){
            destination.set(0,topInset,getWidth(),getHeight());
            canvas.drawBitmap(preview,null,destination,paint);
        }else super.onDraw(canvas);
    }

    static String signature(Context context,Book book){
        long modified=book.modified,size=book.size;
        if(!book.isDocument()){
            File source=new File(book.location);
            if(!source.isFile())return null;
            modified=source.lastModified();
            size=source.length();
        }
        String identity=book.identity+"\n"+book.name+"\n"+modified+":"+size+"\n"+
            context.getResources().getDisplayMetrics().densityDpi+"\n"+
            context.getResources().getConfiguration().getLocales().toLanguageTags()+"\n"+
            ReadingSettingsActivity.activeOptions(context);
        return UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static Bitmap read(Context context,String signature){
        if(signature==null)return null;
        Frame memory=latest;
        if(memory!=null)return signature.equals(memory.signature)?memory.image:null;
        synchronized(DISK){
            try(DataInputStream input=new DataInputStream(new AtomicFile(new File(context.getCacheDir(),FILE_NAME)).openRead())){
                if(!signature.equals(input.readUTF()))return null;
                String position=input.readUTF();
                Bitmap image=BitmapFactory.decodeStream(input);
                if(image!=null)latest=new Frame(signature,position,image);
                return image;
            }catch(IOException|RuntimeException|OutOfMemoryError unavailable){return null;}
        }
    }

    static void save(Context context,String signature,String position,Bitmap image){
        if(signature==null||position==null||image==null)return;
        Frame frame=new Frame(signature,position,image);
        latest=frame;
        File path=new File(context.getCacheDir(),FILE_NAME);
        WRITER.execute(()->{
            synchronized(DISK){
                if(latest!=frame)return;
                AtomicFile file=new AtomicFile(path);
                FileOutputStream stream=null;
                try{
                    stream=file.startWrite();
                    DataOutputStream header=new DataOutputStream(stream);
                    header.writeUTF(frame.signature);
                    header.writeUTF(frame.position);
                    if(!frame.image.compress(Bitmap.CompressFormat.PNG,100,stream))throw new IOException("Cannot encode page");
                    file.finishWrite(stream);
                }catch(IOException|RuntimeException ignored){
                    if(stream!=null)file.failWrite(stream);
                }
            }
        });
    }

    static void discardIfMoved(Context context,String signature,String position){
        if(signature==null||position==null)return;
        Frame memory=latest;
        if(memory!=null){
            if(!signature.equals(memory.signature)||position.equals(memory.position))return;
            latest=null;
        }
        File path=new File(context.getCacheDir(),FILE_NAME);
        WRITER.execute(()->{
            synchronized(DISK){
                AtomicFile file=new AtomicFile(path);
                boolean stale;
                try(DataInputStream input=new DataInputStream(file.openRead())){
                    stale=signature.equals(input.readUTF())&&!position.equals(input.readUTF());
                }catch(IOException unavailable){return;}
                if(stale)file.delete();
            }
        });
    }

    private static final class Frame {
        final String signature,position;
        final Bitmap image;
        Frame(String signature,String position,Bitmap image){this.signature=signature;this.position=position;this.image=image;}
    }
}
