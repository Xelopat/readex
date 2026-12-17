package ru.readex.reader;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class BookTreeSources {
    private static final String[] COLUMNS={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE,Document.COLUMN_LAST_MODIFIED,Document.COLUMN_SIZE};
    private final ContentResolver resolver;
    private final SharedPreferences preferences;
    private final SharedPreferences parents;

    BookTreeSources(Context context){
        resolver=context.getContentResolver();
        preferences=context.getSharedPreferences("book-folders",Context.MODE_PRIVATE);
        parents=context.getSharedPreferences("book-tree-parents",Context.MODE_PRIVATE);
    }

    Map<String,?> parents(){return parents.getAll();}

    Map<Uri,String> folders(){
        Map<Uri,String> folders=new LinkedHashMap<>();
        for(Map.Entry<String,?> entry:preferences.getAll().entrySet())
            if(entry.getValue() instanceof String)folders.put(Uri.parse(entry.getKey()),(String)entry.getValue());
        return folders;
    }

    void connect(Uri tree){
        if(!DocumentsContract.isTreeUri(tree))throw new IllegalArgumentException();
        resolver.takePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);
        String id=DocumentsContract.getTreeDocumentId(tree);
        String name=null;
        try(Cursor row=resolver.query(DocumentsContract.buildDocumentUriUsingTree(tree,id),
            new String[]{Document.COLUMN_DISPLAY_NAME},null,null,null)){
            if(row!=null&&row.moveToFirst())name=row.getString(0);
        }catch(RuntimeException ignored){}
        preferences.edit().putString(tree.toString(),name==null||name.isEmpty()?id:name).apply();
    }

    void disconnect(Uri tree){
        preferences.edit().remove(tree.toString()).apply();
        parents.edit().remove(tree.toString()).apply();
        try{resolver.releasePersistableUriPermission(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION);}
        catch(SecurityException ignored){}
    }

    // Through 0.18.149 the backup folder could also be a library source.
    // Retire only the old job and its grant. Archives belong to the user.
    static void retireScheduledBackup(Context context){
        SharedPreferences old=context.getSharedPreferences("auto-backup",Context.MODE_PRIVATE);
        String path=old.getString("tree",null);
        if(path==null)return;
        context.getSystemService(android.app.job.JobScheduler.class).cancel(19410);
        Uri folder=Uri.parse(path);
        int flags=Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        if(!new BookTreeSources(context).folders().containsKey(folder))flags|=Intent.FLAG_GRANT_READ_URI_PERMISSION;
        try{context.getContentResolver().releasePersistableUriPermission(folder,flags);}
        catch(SecurityException ignored){/* Already revoked. */}
        old.edit().clear().apply();
    }

    static Set<Uri> readGrants(ContentResolver resolver){
        Set<Uri> grants=new LinkedHashSet<>();
        for(UriPermission permission:resolver.getPersistedUriPermissions())
            if(permission.isReadPermission())grants.add(permission.getUri());
        return grants;
    }

    static boolean canRead(Set<Uri> grants,Uri document){
        if(grants.contains(document))return true;
        if(!DocumentsContract.isTreeUri(document))return false;
        Uri tree=DocumentsContract.buildTreeDocumentUri(document.getAuthority(),DocumentsContract.getTreeDocumentId(document));
        return grants.contains(tree);
    }

    static Set<Uri> scan(Context context,List<Uri> trees,CatalogRules rules,Map<String,Book> cached,
                        Map<String,Book> books,boolean refreshMetadata,boolean refreshArchives,BookIndex.Report report) throws InterruptedIOException {
        Set<Uri> unavailable=new LinkedHashSet<>();
        Set<Uri> grants=readGrants(context.getContentResolver());
        for(Uri tree:trees){
            if(!grants.contains(tree)){unavailable.add(tree);continue;}
            try{
                Map<String,Book> found=new LinkedHashMap<>();
                // Cloud providers may use opaque document IDs. Remember the path
                // observed while walking the tree, never guess it from an ID.
                org.json.JSONObject paths=new org.json.JSONObject();
                readTree(context,tree,rules,cached,found,refreshMetadata,refreshArchives,report,paths);
                new BookTreeSources(context).parents.edit().putString(tree.toString(),paths.toString()).apply();
                found.forEach(books::putIfAbsent);
            }catch(InterruptedIOException interrupted){
                throw interrupted;
            }catch(RuntimeException|IOException failure){
                unavailable.add(tree);
                if(!readGrants(context.getContentResolver()).contains(tree))continue;
                Set<Uri> source=Collections.singleton(tree);
                for(Book book:cached.values())
                    if(book.isDocument()&&canRead(source,Uri.parse(book.location))&&rules.allows(book))
                        books.putIfAbsent(book.identity,book);
            }
        }
        return unavailable;
    }

    private static void readTree(Context context,Uri tree,CatalogRules rules,Map<String,Book> cached,
                                 Map<String,Book> books,boolean refreshMetadata,boolean refreshArchives,BookIndex.Report report,
                                 org.json.JSONObject paths) throws IOException {
        String root=DocumentsContract.getTreeDocumentId(tree);
        String path=Book.storagePath(DocumentsContract.buildDocumentUriUsingTree(tree,root));
        ArrayDeque<Directory> pending=new ArrayDeque<>();
        pending.add(new Directory(root,path==null?"":path));
        Set<String> visited=new HashSet<>();
        ContentResolver resolver=context.getContentResolver();
        while(!pending.isEmpty()){
            checkInterrupted();
            Directory folder=pending.removeLast();
            if(!visited.add(folder.id)||rules.blocksFolder(folder.path))continue;
            Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,folder.id);
            try(Cursor rows=resolver.query(children,COLUMNS,null,null,null)){
                if(rows==null)throw new IOException();
                while(rows.moveToNext()){
                    checkInterrupted();
                    String id=rows.getString(0),name=rows.getString(1);
                    if(id==null||name==null)continue;
                    if(Document.MIME_TYPE_DIR.equals(rows.getString(2))){
                        pending.add(new Directory(id,folder.path+"/"+name,folder.relative+Uri.encode(name)+"/"));
                        continue;
                    }
                    if(!rules.allowsExtension(name))continue;
                    Uri document=DocumentsContract.buildDocumentUriUsingTree(tree,id);
                    String location=document.toString();
                    Book prior=cached.get(location);
                    long modified=rows.isNull(3)?-1:rows.getLong(3);
                    long size=rows.isNull(4)?-1:rows.getLong(4);
                    boolean archive=Book.extension(name).equals("zip");
                    boolean unchanged=prior!=null&&modified>0&&size>=0&&prior.modified==modified
                        &&prior.size==size&&prior.name.equals(name);
                    Book book=new Book(name,location);
                    if(path==null||!book.identity.startsWith(path+"/")){
                        try{paths.put(location,folder.relative);}
                        catch(org.json.JSONException impossible){throw new IOException(impossible);}
                    }
                    if(books.containsKey(book.identity))continue;
                    if(unchanged&&!refreshMetadata&&!(archive&&refreshArchives)){
                        books.put(book.identity,prior);
                        continue;
                    }
                    if(size==0){report.add(context,name,R.string.scan_empty_file);continue;}
                    if(archive&&!containsBook(context,book,size,rules,report))continue;
                    Book metadata=BookMetadata.read(context,book,rules);
                    Book indexed=new Book(name,location,metadata.title,metadata.author,modified,size,
                        "",metadata.series,metadata.volume);
                    books.put(book.identity,prior==null?indexed:indexed.withAddedAt(prior.addedAt));
                }
            }
        }
    }

    private static boolean containsBook(Context context,Book book,long size,CatalogRules rules,BookIndex.Report report) throws IOException {
        if(size>BookMetadata.CONTAINER_LIMIT)return true;
        try(InputStream stream=BookMetadata.open(context,book)){
            File temp=BookMetadata.copyPackage(context,stream);
            if(temp==null)return true;
            try{return BookIndex.containsBook(context,temp,rules,report,book.name);}
            finally{temp.delete();}
        }catch(InterruptedIOException interrupted){throw interrupted;}
        catch(IOException|SecurityException missing){
            report.add(context,book.name,R.string.scan_file_denied);
            return false;
        }
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
    }

    private static final class Directory {
        final String id,path,relative;
        Directory(String id,String path){this(id,path,"");}
        Directory(String id,String path,String relative){this.id=id;this.path=path;this.relative=relative;}
    }
}
