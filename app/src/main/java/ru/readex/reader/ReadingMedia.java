package ru.readex.reader;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.WebResourceResponse;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class ReadingMedia {
    static final String FONT="font";
    static final String BACKGROUND="background";
    private static final String PREFIX="/reading-media/";
    private static final long MAX_BYTES=25L*1024*1024;

    static final class Entry {
        final String id,name;
        Entry(String id,String name){this.id=id;this.name=name;}
    }

    private static File root(Context context){return new File(context.getFilesDir(),"reading-media");}
    static File file(Context context,String kind,String id){return new File(root(context),kind+"-"+id);}

    static List<Entry> entries(Context context,String kind){
        String prefix=kind+"-";
        List<Entry> result=new ArrayList<>();
        for(Map.Entry<String,?> row:context.getSharedPreferences("reading-media",Context.MODE_PRIVATE).getAll().entrySet()){
            if(!row.getKey().startsWith(prefix)||!(row.getValue() instanceof String))continue;
            String id=row.getKey().substring(prefix.length());
            if(file(context,kind,id).isFile())result.add(new Entry(id,(String)row.getValue()));
        }
        result.sort(Comparator.comparing(entry->entry.name,String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    static WebResourceResponse response(Context context,String path){
        if(path==null)return null;
        try{
            if(path.matches("/fonts/[a-z-]+\\.ttf"))
                return new WebResourceResponse("font/ttf",null,context.getAssets().open(path.substring(1)));
            if(path.matches(PREFIX+"font-custom-[a-f0-9]{32}"))
                return new WebResourceResponse("font/ttf",null,new FileInputStream(new File(root(context),path.substring(PREFIX.length()))));
            if(path.matches(PREFIX+"background-custom-(?:dark-)?[a-f0-9]{32}"))
                return new WebResourceResponse("image/jpeg",null,new FileInputStream(new File(root(context),path.substring(PREFIX.length()))));
        }catch(IOException ignored){}
        return null;
    }

    static Entry importFile(Context context,String kind,Uri uri) throws IOException {
        File directory=root(context);
        if(!directory.isDirectory()&&!directory.mkdirs())throw new IOException("Нет доступа к хранилищу");
        File input=File.createTempFile("import-",null,directory);
        File image=null;
        try{
            try(InputStream in=context.getContentResolver().openInputStream(uri);
                FileOutputStream out=new FileOutputStream(input)){
                if(in==null)throw new IOException("Не удалось открыть файл");
                byte[] buffer=new byte[64*1024];
                long total=0;
                for(int count;(count=in.read(buffer))!=-1;){
                    total+=count;
                    if(total>MAX_BYTES)throw new IOException("Размер файла больше 25 МБ");
                    out.write(buffer,0,count);
                }
            }
            String token=UUID.randomUUID().toString().replace("-","");
            String id="custom-"+token;
            File source=input;
            if(FONT.equals(kind)){
                validateFont(input);
            }else{
                image=File.createTempFile("background-",null,directory);
                if(prepareBackground(input,image))id="custom-dark-"+token;
                source=image;
            }
            String name=displayName(context,uri,FONT.equals(kind)?"Мой шрифт":"Мой фон");
            if(!source.renameTo(file(context,kind,id)))throw new IOException("Не удалось сохранить файл");
            context.getSharedPreferences("reading-media",Context.MODE_PRIVATE).edit().putString(kind+"-"+id,name).apply();
            return new Entry(id,name);
        }finally{
            input.delete();
            if(image!=null)image.delete();
        }
    }

    private static void validateFont(File input) throws IOException {
        try(FileInputStream font=new FileInputStream(input)){
            byte[] header=new byte[4];
            if(font.read(header)!=4)throw new IOException("Выбери шрифт в формате TTF или OTF");
            boolean ttf=header[0]==0&&header[1]==1&&header[2]==0&&header[3]==0;
            boolean otf=header[0]=='O'&&header[1]=='T'&&header[2]=='T'&&header[3]=='O';
            if(!ttf&&!otf)throw new IOException("Выбери шрифт в формате TTF или OTF");
        }
        try{Typeface.createFromFile(input);}
        catch(RuntimeException e){throw new IOException("Не удалось прочитать шрифт",e);}
    }

    private static boolean prepareBackground(File input,File output) throws IOException {
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(input.getAbsolutePath(),options);
        if(options.outWidth<1||options.outHeight<1)throw new IOException("Выбери изображение");
        options.inJustDecodeBounds=false;
        options.inSampleSize=1;
        int longest=Math.max(options.outWidth,options.outHeight);
        while(longest/options.inSampleSize>2048)options.inSampleSize*=2;
        Bitmap bitmap=BitmapFactory.decodeFile(input.getAbsolutePath(),options);
        if(bitmap==null)throw new IOException("Не удалось прочитать изображение");
        try(FileOutputStream out=new FileOutputStream(output)){
            if(!bitmap.compress(Bitmap.CompressFormat.JPEG,90,out))throw new IOException("Не удалось сохранить фон");
            int luminance=0;
            for(int y=0;y<8;y++){
                for(int x=0;x<8;x++){
                    int c=bitmap.getPixel(x*bitmap.getWidth()/8,y*bitmap.getHeight()/8);
                    luminance+=(Color.red(c)*3+Color.green(c)*6+Color.blue(c))/10;
                }
            }
            return luminance/64<115;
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
