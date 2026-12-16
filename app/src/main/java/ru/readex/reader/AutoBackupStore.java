package ru.readex.reader;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Owns only the documents recorded after a successful read-back in each tree. */
final class AutoBackupStore {
    static final int KEEP=3;
    static final int SECTIONS=LibraryTransfer.METADATA|LibraryTransfer.READING|LibraryTransfer.SETTINGS;
    private final Context context;
    private final ContentResolver resolver;
    private final Uri tree,folder;
    private final SharedPreferences history;

    AutoBackupStore(Context context,Uri tree){
        this.context=context;
        this.tree=tree;
        resolver=context.getContentResolver();
        folder=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
        String key=UUID.nameUUIDFromBytes(tree.toString().getBytes(StandardCharsets.UTF_8)).toString();
        history=context.getSharedPreferences("auto-history-"+key,Context.MODE_PRIVATE);
    }
    long last(){return history.getLong("success",0);}
    String label(){
        try(Cursor row=resolver.query(folder,new String[]{Document.COLUMN_DISPLAY_NAME},null,null,null)){
            if(row!=null&&row.moveToFirst()&&!row.isNull(0))return row.getString(0);
        }catch(RuntimeException ignored){}
        return DocumentsContract.getTreeDocumentId(tree);
    }

    private static void digest(MessageDigest hash,Object value) throws JSONException{
        if(value instanceof JSONObject){
            JSONObject object=(JSONObject)value;
            hash.update((byte)'{');
            List<String> keys=new ArrayList<>();
            object.keys().forEachRemaining(keys::add);
            Collections.sort(keys);
            for(String key:keys){digest(hash,key);digest(hash,object.get(key));}
            hash.update((byte)'}');
        }else if(value instanceof JSONArray){
            JSONArray items=(JSONArray)value;
            hash.update((byte)'[');
            for(int i=0;i<items.length();i++)digest(hash,items.get(i));
            hash.update((byte)']');
        }else{
            String text=value instanceof String?JSONObject.quote((String)value):String.valueOf(value);
            hash.update(text.getBytes(StandardCharsets.UTF_8));
            hash.update((byte)0);
        }
    }

    // Hash inputs rather than ZIP bytes, which include timestamps. No book reads on unchanged days.
    static String signature(Context context,List<Book> books,JSONObject snapshot) throws JSONException{
        MessageDigest hash;
        try{hash=MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
        digest(hash,snapshot.getJSONObject("records"));
        digest(hash,snapshot.getJSONObject("sources"));
        digest(hash,ReadingSettingsActivity.savedOptions(context));
        digest(hash,ReaderActivity.savedOrientation(context));
        for(String prefs:new String[]{"reading-status","library-shelves","book-edits"})
            digest(hash,new JSONObject(context.getSharedPreferences(prefs,0).getAll()));
        for(Book book:books){
            digest(hash,book.identity);
            digest(hash,book.name);
            digest(hash,book.size);
            digest(hash,book.modified);
        }
        return BookContent.hex(hash.digest());
    }

    static BookContent.Fingerprint fingerprint(File file) throws IOException{
        try(InputStream in=new FileInputStream(file)){return BookContent.read(in,null,file.length());}
    }
    private boolean intact(JSONObject entry) throws JSONException,IOException{
        Uri uri=Uri.parse(entry.getString("uri"));
        if(!tree.getAuthority().equals(uri.getAuthority())||
            !DocumentsContract.getTreeDocumentId(tree).equals(DocumentsContract.getTreeDocumentId(uri)))return false;
        try(InputStream in=resolver.openInputStream(uri)){
            if(in==null)return false;
            long bytes=entry.getLong("bytes");
            BookContent.Fingerprint actual=BookContent.read(in,null,bytes+1);
            return actual.length==bytes&&actual.hash.equals(entry.getString("sha"));
        }
    }

    boolean save(JSONObject snapshot) throws IOException,JSONException{
        List<Book> books=LibraryTransfer.backupBooks(context);
        books.sort(Comparator.comparing(book->book.identity));
        String signature=signature(context,books,snapshot);
        JSONArray previous=new JSONArray(history.getString("files","[]"));
        if(previous.length()>0&&signature.equals(history.getString("signature",""))){
            try{
                if(intact(previous.getJSONObject(0))){
                    prune(previous);
                    return false;
                }
            }catch(InterruptedIOException stopped){throw stopped;}
            catch(IOException missing){/* Recreate a missing or damaged copy. */}
        }
        // Never rotate after a partial export, including when a book has lost its grant.
        File archive=LibraryTransfer.exportAutomatic(context,books,snapshot);
        try{
            store(archive,books.size(),snapshot,signature,previous);
            return true;
        }finally{archive.delete();}
    }

    private void store(File archive,int count,JSONObject snapshot,String signature,JSONArray previous)
            throws IOException,JSONException{
        BookContent.Fingerprint expected=fingerprint(archive);
        String stamp=new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss",Locale.ROOT).format(new Date());
        String name="Tapex-auto-"+stamp+"-"+UUID.randomUUID().toString().substring(0,8)+".zip";
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
        Uri file=DocumentsContract.createDocument(resolver,folder,"application/zip",name);
        if(file==null)throw new IOException("Cannot create backup");
        boolean verified=false;
        try{
            LibraryTransfer.save(context,archive,file);
            try(LibraryTransfer.Preview preview=LibraryTransfer.inspect(context,file,Collections.emptyMap())){
                BookContent.Fingerprint actual=fingerprint(preview.archive);
                if(preview.legacy||preview.sections!=SECTIONS||preview.items.size()!=count||
                    expected.length!=actual.length||!expected.hash.equals(actual.hash))
                    throw new IOException("Incomplete backup");
                preview.settings(context,snapshot,false);
            }
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            verified=true;
            JSONArray files=new JSONArray().put(new JSONObject().put("uri",file.toString()).put("name",name)
                .put("bytes",expected.length).put("sha",expected.hash));
            for(int i=0;i<previous.length();i++)files.put(previous.get(i));
            // Commit the new file before considering any older document for deletion.
            if(!history.edit().putString("files",files.toString()).putString("signature",signature)
                    .putLong("success",System.currentTimeMillis()).commit())throw new IOException("History not saved");
            prune(files);
        }finally{
            if(!verified){
                try{DocumentsContract.deleteDocument(resolver,file);}catch(Exception ignored){}
            }
        }
    }

    private void prune(JSONArray files) throws JSONException{
        if(files.length()<=KEEP)return;
        for(int i=files.length()-1;i>=KEEP;i--){
            if(Thread.currentThread().isInterrupted())break;
            JSONObject entry=files.getJSONObject(i);
            Uri file=Uri.parse(entry.getString("uri"));
            try{
                // Leave renamed or edited files alone even if a provider reuses a document ID.
                String name;
                try(Cursor row=resolver.query(file,new String[]{Document.COLUMN_DISPLAY_NAME},null,null,null)){
                    if(row==null)continue;
                    name=row.moveToFirst()?row.getString(0):null;
                }
                if(entry.getString("name").equals(name)&&intact(entry)&&
                    !DocumentsContract.deleteDocument(resolver,file))continue;
                files.remove(i);
            }catch(java.io.FileNotFoundException gone){files.remove(i);}
            catch(IOException|RuntimeException unavailable){/* Retry on the next verified run. */}
        }
        history.edit().putString("files",files.toString()).commit();
    }
}
