package ru.readex.reader;

import android.content.Context;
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
