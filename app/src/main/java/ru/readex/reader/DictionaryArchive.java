package ru.readex.reader;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.*;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** One dictionary pinned by the APK. Lookups inflate at most two blocks, never the entire pack. */
final class DictionaryArchive implements Closeable {
    static final class Hit {
        final String title, text;
        Hit(String title,String text){this.title=title;this.text=text;}
    }

    private final File file;
    final long bytes;
    private final byte[] expected=new byte[32];
    private ZipFile zip;
    private String[] first;
    private long verifiedAt;

    DictionaryArchive(File file,long bytes,String hash){
        if(!hash.matches("[a-f0-9]{64}")||bytes<=0||bytes>64*1024*1024)throw new IllegalArgumentException();
        this.file=file;
        this.bytes=bytes;
        for(int i=0;i<32;i++)expected[i]=(byte)Integer.parseInt(hash.substring(i*2,i*2+2),16);
    }

    static String key(String text){
        return Normalizer.normalize(text.trim(),Normalizer.Form.NFC).replace("\u0301","")
            .replace('‑','-').replace('’','\'').toLowerCase(Locale.ROOT);
    }

    boolean present(){return file.isFile();}

    private static String read(ZipFile zip,String block) throws IOException {
        ZipEntry entry=zip.getEntry(block);
        if(entry==null||entry.getSize()<1||entry.getSize()>1024*1024)throw new IOException("Invalid dictionary block");
        byte[] data=new byte[(int)entry.getSize()];
        try(DataInputStream in=new DataInputStream(zip.getInputStream(entry))){
            in.readFully(data);
            if(in.read()!=-1)throw new IOException("Block overflow");
        }
        return new String(data,StandardCharsets.UTF_8);
    }

    private void verify(File source) throws IOException {
        if(source.length()!=bytes)throw new IOException("Wrong dictionary size");
        MessageDigest sha;
        try{sha=MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
        try(InputStream input=new FileInputStream(source)){
            byte[] buffer=new byte[65536];
            for(int n;(n=input.read(buffer))!=-1;)sha.update(buffer,0,n);
        }
        if(!MessageDigest.isEqual(expected,sha.digest()))throw new IOException("Dictionary checksum mismatch");
    }

    void install(InputStream data,IntConsumer progress) throws IOException {
        File tmp=File.createTempFile("pack-", ".part",file.getParentFile());
        try{
            try(FileOutputStream writer=new FileOutputStream(tmp)){
                byte[] buffer=new byte[65536];
                long total=0;
                int percent=0;
                for(int n;(n=data.read(buffer))!=-1;){
                    total+=n;
                    if(total>bytes)throw new IOException("Dictionary exceeds expected size");
                    writer.write(buffer,0,n);
                    int next=(int)(total*100/bytes);
                    if(next>percent){progress.accept(next);percent=next;}
                }
            }
            verify(tmp);
            try(ZipFile check=new ZipFile(tmp)){read(check,"index");}
            synchronized(this){
                close();
                Files.move(tmp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }
        }finally{tmp.delete();}
    }

    synchronized void open() throws IOException {
        if(zip!=null&&verifiedAt==file.lastModified()&&file.length()==bytes)return;
        close();
        long stamp=file.lastModified();
        verify(file);
        ZipFile fresh=new ZipFile(file);
        try{
            first=read(fresh,"index").split("\n");
            verifiedAt=stamp;
            zip=fresh;
        }catch(IOException failure){fresh.close();throw failure;}
    }

    private String row(String key) throws IOException {
        int i=Arrays.binarySearch(first,key);
        if(i<0)i=-i-2;
        if(i<0)return null;
        String rows=read(zip,Integer.toString(i));
        String prefix=key+"\t";
        int pos=0;
        if(!rows.startsWith(prefix)){
            int separator=rows.indexOf("\n"+prefix);
            if(separator<0)return null;
            pos=separator+1;
        }
        int from=pos+prefix.length(),end=rows.indexOf('\n',from);
        return rows.substring(from,end<0?rows.length():end);
    }

    synchronized Hit lookup(String text) throws IOException {
        String key=key(text);
        if(key.isEmpty()||key.length()>80||key.indexOf('\t')>=0||key.indexOf('\n')>=0)return null;
        open();
        String value=row(key);
        if(value!=null&&value.startsWith("@")){
            key=value.substring(1);
            value=row(key);
        }
        if(value==null||!value.startsWith("="))return null;
        return new Hit(key,value.substring(1).replace(" • ","\n\n"));
    }

    @Override public synchronized void close() throws IOException {
        ZipFile old=zip;
        zip=null;
        first=null;
        if(old!=null)old.close();
    }

    synchronized void remove() throws IOException {
        close();
        Files.deleteIfExists(file.toPath());
    }
}
