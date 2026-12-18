package ru.readex.reader;

import java.io.*;
import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.zip.*;

public final class DictionaryArchiveTest {
    static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}

    private static void entry(ZipOutputStream zip,String label,String value) throws IOException {
        zip.putNextEntry(new ZipEntry(label));
        zip.write(value.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static void reject(DictionaryArchive archive,byte[] bytes) throws Exception {
        try{
            archive.install(new ByteArrayInputStream(bytes),n->{});
            throw new AssertionError("Invalid download accepted");
        }catch(IOException expected){}
        check(archive.lookup("книгу").title.equals("книга"),"old dictionary retained");
    }

    public static void main(String[] args) throws Exception {
        Path dir=Files.createTempDirectory("tapex-dictionary-");
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        try(ZipOutputStream zip=new ZipOutputStream(data)){
            entry(zip,"index","book\nкнигу\nмир");
            entry(zip,"0","book\t=книга\nкнига\t=том • издание");
            entry(zip,"1","книгу\t@книга");
            entry(zip,"2","мир\t=свет");
        }
        byte[] source=data.toByteArray();
        StringBuilder hash=new StringBuilder();
        for(byte b:MessageDigest.getInstance("SHA-256").digest(source))hash.append(String.format(Locale.ROOT,"%02x",b));
        File file=dir.resolve("ru.zip").toFile();
        DictionaryArchive archive=new DictionaryArchive(file,source.length,hash.toString());
        archive.install(new ByteArrayInputStream(source),n->{});
        check(archive.lookup(" КНИ́ГУ ").text.equals("том\n\nиздание"),"form across blocks");
        check(archive.lookup("BOOK").text.equals("книга"),"first key");
        check(archive.lookup("мир").text.equals("свет"),"last block");
        check(archive.lookup("книг")==null&&archive.lookup("ook")==null&&archive.lookup("я")==null,"whole keys");
        check(archive.lookup("книгу\nмир")==null,"invalid input");
        reject(archive,Arrays.copyOf(source,source.length-1));
        reject(archive,Arrays.copyOf(source,source.length+1));
        byte[] corrupt=source.clone();
        corrupt[70]^=1;
        reject(archive,corrupt);
        archive.close();
        Files.write(file.toPath(),corrupt);
        try{
            archive.lookup("book");
            throw new AssertionError("Changed file trusted");
        }catch(IOException expected){}
        archive.remove();
        check(!archive.present(),"delete");
        Files.delete(dir);
        for(int i=0;i<args.length;i+=6){
            try(DictionaryArchive real=new DictionaryArchive(new File(args[i]),Long.parseLong(args[i+1]),args[i+2])){
                DictionaryArchive.Hit hit=real.lookup(args[i+3]);
                check(hit!=null&&args[i+4].equals(hit.title)&&hit.text.contains(args[i+5]),args[i+3]);
            }
        }
        System.out.println("PASS archive integrity, atomic replacement, removal, lookup and "+args.length/6+" real dictionaries");
    }
}