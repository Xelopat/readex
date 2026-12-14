package ru.readex.reader;

import android.app.Instrumentation;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import java.io.File;
import java.nio.file.Files;
import java.util.*;
import org.json.JSONObject;

/** Run on a disposable Android emulator with the app and test APK signed alike. */
public final class ShelfTransferTest extends Instrumentation {
    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    @Override public void onStart(){
        Bundle result=new Bundle();
        try{
            test(getTargetContext());
            result.putString("stream","PASS shelf order, ZIP, renamed files and shortcut resolution");
            finish(-1,result);
        }catch(Throwable failure){
            result.putString("stream",android.util.Log.getStackTraceString(failure));
            finish(0,result);
        }
    }
    private static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
    }
    private static Book fixture(File root,String name,String text) throws Exception{
        File file=new File(root,name+".txt");
        Files.write(file.toPath(),text.getBytes("UTF-8"));
        return new Book(file.getName(),file.getAbsolutePath());
    }
    private static void test(Context context) throws Exception{
        File root=Files.createTempDirectory(context.getCacheDir().toPath(),"shelves").toFile();
        String group=root.getName(),key="group:"+group;
        Book a=fixture(root,"a",group+"a"),b=fixture(root,"b",group+"b");
        Book x=fixture(root,"x",group+"a"),y=fixture(root,"y",group+"b");
        String queue=LibraryShelves.QUEUE,favorites=LibraryShelves.FAVORITES;
        List<String> ids=Arrays.asList(a.identity,b.identity);
        LibraryShelves shelves=new LibraryShelves(context);
        shelves.addTo(group,ids);
        shelves.toggle(queue,ids,false);
        shelves.toggle(queue,ids,false);
        shelves.toggle(favorites,Collections.singleton(a.identity),false);
        shelves.reorder(key,ids);
        shelves.reorder(queue,Arrays.asList(b.identity,a.identity));
        shelves=new LibraryShelves(context);
        check(shelves.order(queue).get(b.identity)<shelves.order(queue).get(a.identity),"queue order");
        check(shelves.order(key).get(a.identity)<shelves.order(key).get(b.identity),"group order");
        String digest=BookContent.hash(context,a,"");
        int section=LibraryTransfer.METADATA;
        File zip=LibraryTransfer.export(context,Arrays.asList(a,b),"",section,
            new JSONObject().put("records",new JSONObject()));
        shelves.forget(ids);
        Map<String,Book> inventory=new HashMap<>();
        inventory.put(x.identity,x);inventory.put(y.identity,y);
        try(LibraryTransfer.Preview preview=LibraryTransfer.inspect(context,Uri.fromFile(zip),inventory)){
            preview.prepare(context,section);
            preview.commit(context,section,true);
        }
        shelves=new LibraryShelves(context);
        check(shelves.order(queue).get(y.identity)<shelves.order(queue).get(x.identity),"imported queue order");
        check(shelves.order(key).get(x.identity)<shelves.order(key).get(y.identity),"imported group order");
        check(shelves.order(favorites).containsKey(x.identity)&&!shelves.order(favorites).containsKey(y.identity),"favorites");
        fixture(root,"a",group+"c");
        check(BookShortcuts.resolve(context,digest,a,Collections.singletonList(y),false)==null,"wrong edition");
        check(BookShortcuts.resolve(context,digest,a,Arrays.asList(y,x),false)==x,"moved file");
        shelves.relink(x.identity,a.identity);
        check(shelves.order(favorites).containsKey(a.identity)&&!shelves.order(favorites).containsKey(x.identity),"relink");
        shelves.forget(Arrays.asList(a.identity,b.identity,x.identity,y.identity));
        zip.delete();
        for(File file:root.listFiles())file.delete();
        root.delete();
    }
}
