package ru.readex.reader;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.UUID;
import java.util.zip.ZipFile;

final class DiscoveryKey {
    static String file(long device,long inode,long size,long modified){
        return "file:"+device+":"+inode+":"+size+":"+modified;
    }

    // Read only the central directory. Reordering entries, changing compression
    // or renaming the container must not give an existing book a newer date.
    static String archive(File file) throws IOException {
        ArrayList<String> contents=new ArrayList<>();
        try(ZipFile zip=new ZipFile(file)){
            zip.stream().filter(entry->!entry.isDirectory()).forEach(entry->
                contents.add(entry.getSize()+":"+entry.getCrc()));
        }
        if(contents.isEmpty())return null;
        Collections.sort(contents);
        return "zip:"+UUID.nameUUIDFromBytes(String.join(",",contents).getBytes(StandardCharsets.US_ASCII));
    }
}
