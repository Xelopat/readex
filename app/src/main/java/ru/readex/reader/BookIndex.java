package ru.readex.reader;

import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.util.AtomicFile;
import org.json.JSONArray;
import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

class BookIndex {
    static List<Book> scan(Context ctx, CatalogRules rules,boolean refreshMetadata) throws IOException {
        Map<String,Book> cached = new HashMap<>();
        if(!refreshMetadata)for(Book book:load(ctx))cached.put(book.location,book);
        ArrayDeque<File> pending=new ArrayDeque<>();
        if(Build.VERSION.SDK_INT>=30) {
            for(StorageVolume v:ctx.getSystemService(StorageManager.class).getStorageVolumes()) {
                File root=v.getDirectory();
                if(root!=null && root.canRead()) pending.add(root);
            }
        } else {
            for(File dir:ctx.getExternalFilesDirs(null)) {
                if(dir==null) continue;
                File root=dir;
                for(int i=0;i<4 && root!=null;i++) root=root.getParentFile();
                if(root!=null) pending.add(root);
            }
        }
        if(pending.isEmpty()) pending.add(Environment.getExternalStorageDirectory());
        Set<String> seen=new HashSet<>();
        List<Book> books=new ArrayList<>();
        boolean readable=false;
        while(!pending.isEmpty()) {
            if(Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            File dir=pending.removeLast();
            String path=dir.getAbsolutePath();
            if(rules.blocksFolder(path)||!seen.add(path)) continue;
            File[] files=dir.listFiles();
            if(files==null) continue;
            readable=true;
            for(File file:files) {
                if(java.nio.file.Files.isSymbolicLink(file.toPath())) continue;
                if(file.isDirectory()) pending.add(file);
                else if(rules.allowsExtension(file.getName()) && file.isFile() && isBook(file,rules)) {
                    String location=file.getAbsolutePath();
                    Book prior=cached.get(location);
                    books.add(prior!=null && prior.modified==file.lastModified() && prior.size==file.length()
                        && !Book.extension(file.getName()).equals("zip") ? prior :
                        BookMetadata.read(ctx,new Book(file.getName(),location),rules));
                }
            }
        }
        if(!readable) throw new IOException("Нет доступа к памяти");
        fingerprintCopies(books);
        java.text.Collator titles = java.text.Collator.getInstance();
        books.sort(Comparator.comparing(Book::displayTitle,titles).thenComparing(book->book.name));
        return books;
    }
    private static void fingerprintCopies(List<Book> books) throws InterruptedIOException {
        Map<Long,Integer> sizes=new HashMap<>();
        for(Book book:books)sizes.merge(book.size,1,Integer::sum);
        byte[] buffer=new byte[64*1024];
        for(int i=0;i<books.size();i++){
            Book book=books.get(i);
            String fingerprint=book.size>0&&sizes.get(book.size)>1?fingerprint(book,buffer):"";
            books.set(i,book.withFingerprint(fingerprint));
        }
    }
    private static String fingerprint(Book book,byte[] buffer) throws InterruptedIOException {
        File file=new File(book.location);
        try(InputStream in=new FileInputStream(file)){
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            int count;
            long size=0;
            while((count=in.read(buffer))!=-1){
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                digest.update(buffer,0,count);
                size+=count;
            }
            if(size!=book.size||file.length()!=book.size||file.lastModified()!=book.modified)return "";
            return Base64.getEncoder().encodeToString(digest.digest());
        }catch(InterruptedIOException e){throw e;}
        catch(IOException|NoSuchAlgorithmException|SecurityException e){return "";}
    }
    private static boolean isBook(File file, CatalogRules rules) {
        String type=Book.extension(file.getName());
        if(!Book.FORMATS.contains(type))return false;
        if(!type.equals("zip"))return true;
        try(java.util.zip.ZipFile zip=new java.util.zip.ZipFile(file)){
            return zip.stream().anyMatch(entry->BookMetadata.archiveBook(entry,rules));
        } catch(IOException | IllegalArgumentException e){return false;}
    }
    private static AtomicFile index(Context ctx) { return new AtomicFile(new File(ctx.getFilesDir(),"index.json")); }
    static synchronized List<Book> load(Context ctx) {
        List<Book> books=new ArrayList<>();
        try {
            JSONArray a=new JSONArray(new String(index(ctx).readFully(),StandardCharsets.UTF_8));
            for(int i=0;i<a.length();i++) books.add(Book.read(a.getJSONArray(i)));
        } catch(Exception ignored) {}
        return books;
    }
    static synchronized void save(Context ctx, List<Book> books) throws IOException {
        JSONArray a=new JSONArray();
        for(Book b:books) a.put(b.json());
        AtomicFile file=index(ctx);
        FileOutputStream out=file.startWrite();
        try { out.write(a.toString().getBytes(StandardCharsets.UTF_8)); file.finishWrite(out); }
        catch(IOException e) { file.failWrite(out); throw e; }
    }
}
