package ru.readex.reader;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class DiscoveryKeyTest {
    private static File zip(int level,String... entries) throws Exception {
        File result=File.createTempFile("discovery",".zip");
        result.deleteOnExit();
        try(ZipOutputStream output=new ZipOutputStream(new FileOutputStream(result))){
            output.setLevel(level);
            for(String content:entries){
                output.putNextEntry(new ZipEntry(content+".fb2"));
                output.write(content.getBytes(StandardCharsets.UTF_8));
                output.closeEntry();
            }
        }
        return result;
    }

    public static void main(String[] args) throws Exception {
        String first=DiscoveryKey.archive(zip(0,"Первый","Второй"));
        if(!first.equals(DiscoveryKey.archive(zip(9,"Второй","Первый"))))
            throw new AssertionError("Reordering and recompression changed the key");
        if(first.equals(DiscoveryKey.archive(zip(9,"Первый","Третий"))))
            throw new AssertionError("A different member should affect the key");
        if(DiscoveryKey.file(1,2,100,5).equals(DiscoveryKey.file(1,2,101,5)))
            throw new AssertionError("Reused inode, different size");
    }
}
