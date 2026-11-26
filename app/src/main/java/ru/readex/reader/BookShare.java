package ru.readex.reader;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class BookShare extends ContentProvider {
    private static final String AUTHORITY="ru.readex.reader.share";
    private static final long TOKEN_LIFETIME=24*60*60*1000L;

    private static SharedPreferences shares(Context context){
        return context.getSharedPreferences("book-shares",Context.MODE_PRIVATE);
    }

    static void openChooser(Activity activity,Book book){
        long size=book.size;
        if(!book.isDocument()){
            File file=new File(book.location);
            if(!file.isFile()||!file.canRead()){
                Toast.makeText(activity,"Файл книги недоступен",Toast.LENGTH_SHORT).show();
                return;
            }
            size=file.length();
        }
        String token=UUID.randomUUID().toString();
        String mime=mimeType(book.name);
        long now=System.currentTimeMillis();
        SharedPreferences prefs=shares(activity);
        SharedPreferences.Editor edit=prefs.edit();
        for(Map.Entry<String,?> entry:prefs.getAll().entrySet()){
            JSONArray saved=parse(entry.getValue());
            if(saved==null||saved.optLong(4)<=now)edit.remove(entry.getKey());
        }
        JSONArray saved=new JSONArray().put(book.name).put(book.location).put(size).put(mime).put(now+TOKEN_LIFETIME);
        if(!edit.putString(token,saved.toString()).commit()){
            Toast.makeText(activity,"Не удалось подготовить файл",Toast.LENGTH_SHORT).show();
            return;
        }
        Uri uri=new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath("book").appendPath(token).build();
        Intent send=new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM,uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(book.name,uri));
        try{activity.startActivity(Intent.createChooser(send,"Поделиться файлом книги"));}
        catch(ActivityNotFoundException e){
            prefs.edit().remove(token).apply();
            Toast.makeText(activity,"Нет приложения для отправки файла",Toast.LENGTH_SHORT).show();
        }
    }

    private static String mimeType(String name){
        String extension=name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        switch(extension){
            case "epub":return "application/epub+zip";
            case "fb2":return "application/x-fictionbook+xml";
            case "mobi":case "azw":case "azw3":return "application/x-mobipocket-ebook";
            default:
                String type=MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
                return type==null?"application/octet-stream":type;
        }
    }
    private static JSONArray parse(Object value){
        if(!(value instanceof String))return null;
        try{return new JSONArray((String)value);}
        catch(JSONException e){return null;}
    }
    private JSONArray find(Uri uri){
        if(!AUTHORITY.equals(uri.getAuthority())||uri.getPathSegments().size()!=2
                ||!"book".equals(uri.getPathSegments().get(0)))return null;
        JSONArray share=parse(shares(getContext()).getString(uri.getLastPathSegment(),null));
        return share!=null&&share.optLong(4)>System.currentTimeMillis()?share:null;
    }
    @Override public boolean onCreate(){return true;}
    @Override public String getType(Uri uri){
        JSONArray share=find(uri);
        return share==null?null:share.optString(3);
    }
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] selectionArgs,String sortOrder){
        JSONArray share=find(uri);
        if(share==null)return null;
        String[] columns=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
        MatrixCursor cursor=new MatrixCursor(columns,1);
        Object[] row=new Object[columns.length];
        for(int i=0;i<columns.length;i++){
            if(OpenableColumns.DISPLAY_NAME.equals(columns[i]))row[i]=share.optString(0);
            if(OpenableColumns.SIZE.equals(columns[i])&&share.optLong(2,-1)>=0)row[i]=share.optLong(2);
        }
        cursor.addRow(row);
        return cursor;
    }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        JSONArray share=find(uri);
        if(share==null||!"r".equals(mode))throw new FileNotFoundException();
        String source=share.optString(1);
        if(source.startsWith("content://")){
            try{
                ParcelFileDescriptor descriptor=getContext().getContentResolver().openFileDescriptor(Uri.parse(source),"r");
                if(descriptor!=null)return descriptor;
            }catch(SecurityException ignored){}
            throw new FileNotFoundException();
        }
        File file=new File(source);
        if(!file.isFile())throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
    @Override public int update(Uri uri,ContentValues values,String selection,String[] selectionArgs){throw new UnsupportedOperationException();}
    @Override public int delete(Uri uri,String selection,String[] selectionArgs){throw new UnsupportedOperationException();}
}
