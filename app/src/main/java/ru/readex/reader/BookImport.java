package ru.readex.reader;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

final class BookImport {
    private static final long MAX_COPY_SIZE=512L*1024*1024;

    private static File directory(Context context){return new File(context.getFilesDir(),"opened-books");}

    static boolean isLocalCopy(Context context,Book book){return directory(context).equals(new File(book.location).getParentFile());}

    // Chrome can grant a temporary MediaStore URI for a file we can already
    // read in Download. Only accept paths supplied by the system provider.
    static Book downloadedFile(Context context,Book source){
        if(!source.isDocument())return null;
        Uri uri=Uri.parse(source.location);
        if(!MediaStore.AUTHORITY.equals(uri.getAuthority()))return null;
        try(Cursor row=context.getContentResolver().query(uri,
                new String[]{MediaStore.MediaColumns.DATA},null,null,null)){
            if(row==null||!row.moveToFirst()||row.isNull(0))return null;
            File root=Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).getCanonicalFile();
            File file=new File(row.getString(0)).getCanonicalFile();
            if(!file.toPath().startsWith(root.toPath())||!file.getName().equals(source.name)||
                    !file.isFile()||!file.canRead())return null;
            return new Book(file.getName(),file.getAbsolutePath());
        }catch(IOException|RuntimeException unavailable){return null;}
    }

    static Book keep(Context context,Book source) throws IOException {
        if(source.identity.startsWith("/")){
            File file=new File(source.identity);
            if(file.isFile()&&file.canRead())return new Book(source.name,source.identity);
        }
        File directory=directory(context);
        if(!directory.isDirectory()&&!directory.mkdirs())throw new IOException("Cannot create the book import directory");
        String key=UUID.nameUUIDFromBytes(source.location.getBytes(StandardCharsets.UTF_8)).toString();
        File file=new File(directory,key+"."+Book.extension(source.name));
        AtomicFile copy=new AtomicFile(file);
        try(InputStream input=BookMetadata.open(context,source)){
            FileOutputStream output=copy.startWrite();
            try{
                byte[] buffer=new byte[64*1024];
                long size=0;
                for(int count;(count=input.read(buffer))!=-1;){
                    if(Thread.currentThread().isInterrupted()||(size+=count)>MAX_COPY_SIZE)
                        throw new IOException("Book import interrupted or too large");
                    output.write(buffer,0,count);
                }
                copy.finishWrite(output);
            }catch(IOException|RuntimeException failure){
                copy.failWrite(output);
                throw failure;
            }
        }
        return new Book(source.name,file.getAbsolutePath());
    }
}
