package ru.readex.reader;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Publishes a finished card without the preview controls or the original photo. */
final class QuoteGallery {
    private static final String ALBUM="Tapex";
    private static final String MIME="image/png";

    static void save(Context context,Bitmap card) throws IOException {
        String name="Tapex-"+new SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.ROOT).format(new Date());
        if(Build.VERSION.SDK_INT<29){
            saveLegacy(context,card,name);
            return;
        }
        ContentResolver resolver=context.getContentResolver();
        ContentValues values=new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME,name+".png");
        values.put(MediaStore.Images.Media.MIME_TYPE,MIME);
        values.put(MediaStore.Images.Media.RELATIVE_PATH,Environment.DIRECTORY_PICTURES+"/"+ALBUM);
        values.put(MediaStore.Images.Media.IS_PENDING,1);
        Uri uri=resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values);
        if(uri==null)throw new IOException("Cannot create gallery image");
        boolean published=false;
        try{
            try(OutputStream out=resolver.openOutputStream(uri)){write(card,out);}
            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING,0);
            if(resolver.update(uri,values,null,null)!=1)throw new IOException("Cannot publish gallery image");
            published=true;
        }finally{
            if(!published)resolver.delete(uri,null,null);
        }
    }

    private static void write(Bitmap card,OutputStream out) throws IOException {
        if(out==null||!card.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("Cannot write PNG");
    }

    @SuppressWarnings("deprecation")
    private static void saveLegacy(Context context,Bitmap card,String name) throws IOException {
        File album=new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),ALBUM);
        if(!album.isDirectory()&&!album.mkdirs()&&!album.isDirectory())throw new IOException("Cannot create album");
        File image=new File(album,name+".png");
        if(!image.createNewFile())throw new IOException("Image already exists");
        try(FileOutputStream out=new FileOutputStream(image)){write(card,out);}
        catch(IOException|RuntimeException failure){
            image.delete();
            throw failure;
        }
        MediaScannerConnection.scanFile(context,new String[]{image.getPath()},new String[]{MIME},null);
    }
}
