package ru.readex.reader;

import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import java.text.Collator;
import java.util.*;
import org.json.JSONObject;

/** A projection of the existing library index. Browsing never touches a provider. */
final class LibraryFolders {
    static final class Row {
        final String path,name;
        final boolean denied;
        int count;
        Row(String path,String name,boolean denied){this.path=path;this.name=name;this.denied=denied;}
    }
    private final Map<String,String> titles=new HashMap<>(),opaque=new HashMap<>();
    private final Map<String,String> roots=new LinkedHashMap<>();
    private final Set<String> denied=new HashSet<>();
    private final String storage=Environment.getExternalStorageDirectory().getAbsolutePath()+"/";
    private final boolean device;
    private final String privateFiles;

    LibraryFolders(Context context,BookTreeSources sources,boolean device){
        this(context,sources.folders(),sources.parents(),BookTreeSources.readGrants(context.getContentResolver()),device);
    }
    LibraryFolders(Context context,Map<Uri,String> trees,Map<String,?> parents,Set<Uri> grants,boolean device){
        this.device=device;
        privateFiles=context.getFilesDir().getAbsolutePath()+"/";
        for(Map.Entry<Uri,String> source:trees.entrySet()){
            Uri tree=source.getKey();
            String key=Uri.encode(tree.toString())+"/";
            titles.put(key,source.getValue());
            if(!grants.contains(tree)){denied.add(key);continue;}
            String path=Book.storagePath(DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree)));
            if(path!=null)roots.put(path+"/",key);
            Object stored=parents.get(tree.toString());
            if(stored instanceof String)try{
                JSONObject mapping=new JSONObject((String)stored);
                for(Iterator<String> it=mapping.keys();it.hasNext();){
                    String location=it.next();
                    opaque.put(location,key+mapping.optString(location));
                }
            }catch(org.json.JSONException ignored){}
        }
    }

    private final Map<String,String> routes=new HashMap<>();
    String route(Book book){
        return routes.computeIfAbsent(book.location,k->parent(book));
    }
    private String parent(Book book){
        String path=book.identity;
        String root=null;
        for(String candidate:roots.keySet())
            if(path.startsWith(candidate)&&(root==null||candidate.length()>root.length()))root=candidate;
        if(root!=null)return roots.get(root)+relative(path.substring(root.length()));
        String cached=opaque.get(book.location);
        if(cached!=null)return cached;
        if(book.isDocument()&&DocumentsContract.isTreeUri(Uri.parse(book.location))){
            Uri doc=Uri.parse(book.location);
            String key=Uri.encode(DocumentsContract.buildTreeDocumentUri(doc.getAuthority(),DocumentsContract.getTreeDocumentId(doc)).toString())+"/";
            if(titles.containsKey(key)&&!denied.contains(key))return key;
        }
        if(!device||path.startsWith(privateFiles))return "";
        if(path.startsWith(storage))return relative(path.substring(storage.length()));
        if(path.startsWith("/storage/"))return relative(path.substring(9));
        return "";
    }
    private static String relative(String path){
        StringBuilder result=new StringBuilder();
        int at=0,next;
        while((next=path.indexOf('/',at))>=0){
            if(next>at)result.append(Uri.encode(path.substring(at,next))).append('/');
            at=next+1;
        }
        return result.toString();
    }
    private String name(String path){
        String known=titles.get(path);
        if(known!=null)return known;
        return Uri.decode(path.substring(path.lastIndexOf('/',path.length()-2)+1,path.length()-1));
    }
    String title(String path){
        List<String> names=new ArrayList<>();
        for(int i=path.indexOf('/');i>=0;i=path.indexOf('/',i+1))names.add(name(path.substring(0,i+1)));
        return String.join("  ›  ",names);
    }
    static String up(String path){
        return path.substring(0,path.lastIndexOf('/',path.length()-2)+1);
    }
    // Return direct books to the normal list and accumulate each subfolder once.
    final class Level {
        private final Map<String,Row> rows=new HashMap<>();
        private final String path;
        Level(String path,boolean showRoots){
            this.path=path;
            if(path.isEmpty()&&showRoots)for(String key:titles.keySet())
                rows.put(key,new Row(key,name(key),denied.contains(key)));
        }
        boolean include(Book book,boolean recursive){
            String parent=route(book);
            if(parent.isEmpty()||!parent.startsWith(path))return false;
            if(recursive||path.equals(parent))return true;
            String key=parent.substring(0,parent.indexOf('/',path.length())+1);
            rows.computeIfAbsent(key,k->new Row(k,name(k),false)).count++;
            return false;
        }
        List<Row> children(){
            List<Row> result=new ArrayList<>(rows.values());
            Collator order=Collator.getInstance();
            result.sort(Comparator.comparing(r->r.name,order));
            return result;
        }
    }
}
