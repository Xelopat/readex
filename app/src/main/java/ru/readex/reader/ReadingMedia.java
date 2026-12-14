package ru.readex.reader;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.WebResourceResponse;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class ReadingMedia {
    static final String FONT="font";
    static final String BACKGROUND="background";
    private static final String PREFIX="/reading-media/";
    static final long MAX_BYTES=25L*1024*1024;

    static final class Entry {
        final String id,name;
        Entry(String id,String name){this.id=id;this.name=name;}
    }

    private static File root(Context context){return new File(context.getFilesDir(),"reading-media");}
    static File directory(Context context) throws IOException {
        File directory=root(context);
        if(!directory.isDirectory()&&!directory.mkdirs()&&!directory.isDirectory())
            throw new IOException(context.getString(R.string.media_storage_unavailable));
        return directory;
    }
    static File file(Context context,String kind,String id){return new File(root(context),kind+"-"+id);}

    static android.content.SharedPreferences mediaNames(Context context){
        return context.getSharedPreferences("reading-media",Context.MODE_PRIVATE);
    }

    static List<Entry> entries(Context context,String kind){
        String prefix=kind+"-";
        List<Entry> result=new ArrayList<>();
        for(Map.Entry<String,?> row:mediaNames(context).getAll().entrySet()){
            if(!row.getKey().startsWith(prefix)||!(row.getValue() instanceof String))continue;
            String id=row.getKey().substring(prefix.length());
            if(FONT.equals(kind)&&ReadingFonts.isCatalogId(id))continue;
            if(file(context,kind,id).isFile())result.add(new Entry(id,(String)row.getValue()));
        }
        result.sort(Comparator.comparing(entry->entry.name,String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    static boolean isCustom(String kind,String id){
        return FONT.equals(kind)&&id.matches("custom-[a-f0-9]{32}")||
            BACKGROUND.equals(kind)&&id.matches("custom-(?:dark-)?[a-f0-9]{32}");
    }

    static boolean deleteCustom(Context context,String kind,String id){
        if(!isCustom(kind,id))return false;
        File copy=file(context,kind,id);
        if(copy.exists()&&(!copy.isFile()||!copy.delete()))return false;
        mediaNames(context).edit().remove(kind+"-"+id).apply();
        return true;
    }

    static WebResourceResponse response(Context context,String path){
        if(path==null)return null;
        try{
            if(path.startsWith(PREFIX+"font-")){
                String id=path.substring((PREFIX+"font-").length());
                if(id.matches("custom-[a-f0-9]{32}")||ReadingFonts.isCatalogId(id))
                    return new WebResourceResponse("font/ttf",null,new FileInputStream(file(context,FONT,id)));
            }
            if(path.matches(PREFIX+"background-custom-(?:dark-)?[a-f0-9]{32}"))
                return new WebResourceResponse("image/jpeg",null,new FileInputStream(new File(root(context),path.substring(PREFIX.length()))));
        }catch(IOException ignored){}
        return null;
    }

    static Entry importFile(Context context,String kind,Uri uri,boolean dark) throws IOException {
        File directory=directory(context);
        File input=File.createTempFile("import-",null,directory);
        File image=null;
        try{
            try(InputStream in=context.getContentResolver().openInputStream(uri);
                FileOutputStream out=new FileOutputStream(input)){
                if(in==null)throw new IOException(context.getString(R.string.open_file_failed));
                byte[] buffer=new byte[64*1024];
                long total=0;
                for(int count;(count=in.read(buffer))!=-1;){
                    total+=count;
                    if(total>MAX_BYTES)throw new IOException(context.getString(R.string.media_file_size_limit));
                    out.write(buffer,0,count);
                }
            }
            String token=UUID.randomUUID().toString().replace("-","");
            String id="custom-"+token;
            File source=input;
            if(FONT.equals(kind)){
                validateFont(context,input);
            }else{
                image=File.createTempFile("background-",null,directory);
                prepareBackground(context,input,image);
                if(dark)id="custom-dark-"+token;
                source=image;
            }
            String name=displayName(context,uri,FONT.equals(kind)?context.getString(R.string.custom_font):context.getString(R.string.custom_background));
            if(!source.renameTo(file(context,kind,id)))throw new IOException(context.getString(R.string.save_file_failed));
            mediaNames(context).edit().putString(kind+"-"+id,name).apply();
            return new Entry(id,name);
        }finally{
            input.delete();
            if(image!=null)image.delete();
        }
    }

    static void validateFont(Context context,File input) throws IOException {
        try(FileInputStream font=new FileInputStream(input)){
            byte[] header=new byte[4];
            if(font.read(header)!=4)throw new IOException(context.getString(R.string.choose_supported_font));
            boolean ttf=header[0]==0&&header[1]==1&&header[2]==0&&header[3]==0;
            boolean otf=header[0]=='O'&&header[1]=='T'&&header[2]=='T'&&header[3]=='O';
            if(!ttf&&!otf)throw new IOException(context.getString(R.string.choose_supported_font));
        }
        try{Typeface.createFromFile(input);}
        catch(RuntimeException e){throw new IOException(context.getString(R.string.read_font_failed),e);}
    }

    static String sha256(File file) throws IOException {
        try{
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try(InputStream input=new FileInputStream(file)){
                byte[] buffer=new byte[32*1024];
                for(int count;(count=input.read(buffer))!=-1;)digest.update(buffer,0,count);
            }
            StringBuilder hex=new StringBuilder(64);
            for(byte value:digest.digest()){
                hex.append(Character.forDigit((value&0xff)>>>4,16));
                hex.append(Character.forDigit(value&0x0f,16));
            }
            return hex.toString();
        }catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }

    private static void prepareBackground(Context context,File input,File output) throws IOException {
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(input.getAbsolutePath(),options);
        if(options.outWidth<1||options.outHeight<1)throw new IOException(context.getString(R.string.choose_image));
        options.inJustDecodeBounds=false;
        options.inSampleSize=1;
        int longest=Math.max(options.outWidth,options.outHeight);
        while(longest/options.inSampleSize>2048)options.inSampleSize*=2;
        Bitmap bitmap=BitmapFactory.decodeFile(input.getAbsolutePath(),options);
        if(bitmap==null)throw new IOException(context.getString(R.string.read_image_failed));
        try(FileOutputStream out=new FileOutputStream(output)){
            if(!bitmap.compress(Bitmap.CompressFormat.JPEG,90,out))throw new IOException(context.getString(R.string.save_background_failed));
        }finally{bitmap.recycle();}
    }

    private static String displayName(Context context,Uri uri,String fallback){
        try(Cursor cursor=context.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(cursor!=null&&cursor.moveToFirst()){
                String value=cursor.getString(0);
                if(value!=null){
                    value=value.replaceAll("[\\p{Cntrl}]","").trim();
                    if(!value.isEmpty())return value.substring(0,Math.min(value.length(),100));
                }
            }
        }catch(RuntimeException ignored){}
        return fallback;
    }
}
