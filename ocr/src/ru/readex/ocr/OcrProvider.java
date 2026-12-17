package ru.readex.ocr;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import com.googlecode.tesseract.android.TessBaseAPI;

import java.io.*;
import java.util.Arrays;

/** Stateless IPC. Only the engine and language models survive a request. */
public final class OcrProvider extends ContentProvider {
    private TessBaseAPI engine;
    private String loaded;

    @Override public boolean onCreate(){return true;}

    @Override public synchronized Bundle call(String method,String language,Bundle args){
        if(!"ru.readex.reader".equals(getCallingPackage()))throw new SecurityException();
        if(!"page-v1".equals(method)||args==null||
                !Arrays.asList("rus","eng","rus+eng").contains(language))throw new IllegalArgumentException();
        Bundle result=new Bundle();
        ParcelFileDescriptor fd=args.getParcelable("page");
        if(fd==null)throw new IllegalArgumentException();
        Bitmap bitmap=null;
        try(ParcelFileDescriptor file=fd){
            if(file.getStatSize()<=0||file.getStatSize()>16*1024*1024)throw new IOException();
            BitmapFactory.Options options=new BitmapFactory.Options();
            options.inJustDecodeBounds=true;
            BitmapFactory.decodeFileDescriptor(file.getFileDescriptor(),null,options);
            if(options.outWidth<1||options.outHeight<1||(long)options.outWidth*options.outHeight>5_000_000)
                throw new IOException();
            options.inJustDecodeBounds=false;
            options.inPreferredConfig=Bitmap.Config.ARGB_8888;
            bitmap=BitmapFactory.decodeFileDescriptor(file.getFileDescriptor(),null,options);
            if(bitmap==null)throw new IOException();
            prepare(language);
            engine.setImage(bitmap);
            String text=engine.getUTF8Text();
            if(text==null||text.length()>100_000)throw new IOException();
            result.putString("text",text);
        }catch(IOException|RuntimeException|LinkageError failure){
            result.putBoolean("failed",true);
        }finally{
            if(engine!=null)engine.clear();
            if(bitmap!=null)bitmap.recycle();
        }
        return result;
    }

    private void prepare(String language)throws IOException{
        if(language.equals(loaded))return;
        if(engine!=null){engine.recycle();engine=null;loaded=null;}
        File root=new File(getContext().getFilesDir(),"fast-1");
        File models=new File(root,"tessdata");
        if(!models.isDirectory()&&!models.mkdirs())throw new IOException();
        for(String code:language.split("\\+")){
            String asset=code+".traineddata";
            File dest=new File(models,asset);
            if(dest.isFile())continue;
            File temp=new File(models,asset+".part");
            try(InputStream in=getContext().getAssets().open(asset);OutputStream out=new FileOutputStream(temp)){
                byte[] buffer=new byte[65536];
                for(int n;(n=in.read(buffer))!=-1;)out.write(buffer,0,n);
            }
            if(!temp.renameTo(dest))throw new IOException();
        }
        TessBaseAPI api=new TessBaseAPI();
        if(!api.init(root.getAbsolutePath(),language)){api.recycle();throw new IOException();}
        engine=api;
        loaded=language;
    }

    @Override public String getType(Uri uri){return null;}
    @Override public Cursor query(Uri u,String[] p,String s,String[] a,String o){throw new UnsupportedOperationException();}
    @Override public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    @Override public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
    @Override public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
}
