package ru.readex.reader;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import java.io.File;
import java.io.ByteArrayInputStream;
import java.net.URL;
import static java.nio.charset.StandardCharsets.UTF_8;
import java.nio.file.Files;
import java.util.*;
import org.json.JSONObject;

/** Run on a disposable Android emulator with the app and test APK signed alike. */
public final class ShelfTransferTest extends Instrumentation {
    private boolean rotation;
    @Override public void onCreate(Bundle args){
        super.onCreate(args);
        rotation=args!=null&&"TapexQA".equals(args.getString("rotation"));
        start();
    }
    @Override public void onStart(){
        Bundle result=new Bundle();
        try{
            if(rotation){
                rotation(getTargetContext());
                result.putString("stream","PASS automatic rotation, unchanged data, failure, manual archive and progress restore");
                finish(-1,result);
                return;
            }
            java.util.concurrent.FutureTask<Void> selection=new java.util.concurrent.FutureTask<>(()->{
                textActions(getTargetContext());
                cardSignature(getTargetContext());
                return null;
            });
            runOnMainSync(selection);
            selection.get();
            BookFileEditTest.run(getTargetContext());
            editions(getTargetContext());
            sampleNotices();
            networkCatalogs(getTargetContext());
            searchAndComics(getTargetContext());
            combinedSearch();
            catalogHashes(getTargetContext());
            test(getTargetContext());
            result.putString("stream","PASS shelf order, copy counts, edition matching, duplicate merge, file edits, ZIP, renamed files, shortcut resolution, reading styles, reading filters, widget privacy, speech pauses, voice filtering, vocabulary, selection defaults, card signature, OPDS, Calibre, Fantasy Worlds, CoolLib, wrapped CBZ and catalog digests");
            finish(-1,result);
        }catch(Throwable failure){
            result.putString("stream",android.util.Log.getStackTraceString(failure));
            finish(0,result);
        }
    }
    private void editions(Context context)throws Exception{
        File root=Files.createTempDirectory(context.getCacheDir().toPath(),"edition").toFile();
        String passage="У подножия горы начиналась длинная тропа, по которой герой шагал к морю.";
        String line="Дверь открылась.";
        String fb="<?xml version='1.0' encoding='utf-8'?><FictionBook xmlns='http://www.gribuser.ru/xml/fictionbook/2.0'><description><title-info><book-title>Тест</book-title></title-info></description><body><section><p>"+line+"</p><p>"+passage+"</p><p>"+line+"</p></section></body></FictionBook>";
        java.util.concurrent.ExecutorService worker=java.util.concurrent.Executors.newSingleThreadExecutor();
        try{
            Book old=new Book("one.txt",new File(root,"one.txt").getPath());
            Book newer=new Book("two.fb2",new File(root,"two.fb2").getPath());
            Book third=new Book("three.fb2",new File(root,"three.fb2").getPath());
            Book copy=new Book("copy.fb2",new File(root,"copy.fb2").getPath());
            Files.write(new File(old.location).toPath(),passage.getBytes(UTF_8));
            Files.write(new File(newer.location).toPath(),fb.getBytes(UTF_8));
            Files.write(new File(third.location).toPath(),fb.replace("Тест","Тест 2").getBytes(UTF_8));
            Files.write(new File(copy.location).toPath(),fb.getBytes(UTF_8));
            JSONObject anchor=new JSONObject().put("index",0).put("offset",0);
            org.json.JSONArray notes=new org.json.JSONArray();
            for(String quote:Arrays.asList(passage,line))notes.put(new JSONObject().put("position",anchor).put("quote",quote));
            JSONObject seed=new JSONObject().put("bookmarks:position:"+old.readerId(),notes);
            java.util.concurrent.CompletableFuture<String> init=new java.util.concurrent.CompletableFuture<>();
            runOnMainSync(()->ReadingBackup.importState(context,seed,init::complete));
            check("true".equals(init.get(23,java.util.concurrent.TimeUnit.SECONDS)),"seed");
            JSONObject preview=review(context,worker,newer,old,false,0);
            check(preview.getInt("total")==2&&preview.getInt("missed")==1,"only the unique quote can be located "+preview);
            JSONObject snapshot=editionSnapshot(context);
            JSONObject located=snapshot.getJSONArray("bookmarks:position:"+newer.readerId()).getJSONObject(0);
            check(located.has("highlightCfi"),"matched FB2 highlight");
            JSONObject position=new JSONObject().put("position:"+newer.readerId(),located.getJSONObject("position"));
            java.util.concurrent.CompletableFuture<String> saved=new java.util.concurrent.CompletableFuture<>();
            runOnMainSync(()->ReadingBackup.importState(context,position,saved::complete));
            check("true".equals(saved.get(23,java.util.concurrent.TimeUnit.SECONDS)),"set position");
            JSONObject change=review(context,worker,third,newer,false,1);
            check(change.getJSONArray("books").getJSONObject(1).getBoolean("position"),"find new reading position");
            JSONObject merge=review(context,worker,copy,newer,true,1);
            check(merge.getBoolean("exact"),"same file");
            JSONObject end=editionSnapshot(context);
            check(end.has("position:"+copy.readerId())&&end.has("position:"+third.readerId()),"reading positions");
            check(end.getJSONArray("bookmarks:position:"+copy.readerId()).length()==2,"merged bookmarks");
            check(!end.has("bookmarks:position:"+newer.readerId()),"single owner");
            check(end.has("bookmarks:position:"+old.readerId()),"preserve original edition");
            EditionSession[] stale=new EditionSession[1];
            java.util.concurrent.CompletableFuture<JSONObject> ready=new java.util.concurrent.CompletableFuture<>();
            runOnMainSync(()->stale[0]=new EditionSession(context,worker,Arrays.asList(newer,copy),true,ready::complete));
            check(ready.get(40,java.util.concurrent.TimeUnit.SECONDS)!=null,"preview duplicate");
            Files.write(new File(newer.location).toPath(),fb.replace("Тест","Тост").getBytes(UTF_8));
            java.util.concurrent.CompletableFuture<Boolean> rejected=new java.util.concurrent.CompletableFuture<>();
            runOnMainSync(()->stale[0].commit(1,rejected::complete));
            check(!rejected.get(30,java.util.concurrent.TimeUnit.SECONDS),"reject changed book");
            check(editionSnapshot(context).getJSONArray("bookmarks:position:"+copy.readerId()).length()==2,"no changes on rejection");
            LibraryShelves shelves=new LibraryShelves(context);
            shelves.addTo("QA editions",Collections.singletonList(old.identity));
            shelves.toggle(LibraryShelves.QUEUE,Collections.singletonList(old.identity),false);
            shelves.consolidate(Collections.singletonList(old.identity),newer.identity);
            LibraryShelves stored=new LibraryShelves(context);
            check(stored.archive.contains(old.identity)&&stored.groups.get("QA editions").contains(newer.identity)
                &&stored.order(LibraryShelves.QUEUE).containsKey(newer.identity),"shelves");
            stored.forget(Arrays.asList(old.identity,newer.identity));
        }finally{
            worker.shutdownNow();
            for(File f:root.listFiles())f.delete();
            root.delete();
        }
    }
    private JSONObject editionSnapshot(Context context)throws Exception{
        java.util.concurrent.CompletableFuture<String> result=new java.util.concurrent.CompletableFuture<>();
        runOnMainSync(()->ReadingBackup.exportState(context,result::complete));
        return new JSONObject(result.get(23,java.util.concurrent.TimeUnit.SECONDS));
    }
    private JSONObject review(Context context,java.util.concurrent.Executor worker,Book target,Book source,boolean exact,int choice)throws Exception{
        EditionSession[] session=new EditionSession[1];
        java.util.concurrent.CompletableFuture<JSONObject> result=new java.util.concurrent.CompletableFuture<>();
        runOnMainSync(()->session[0]=new EditionSession(context,worker,Arrays.asList(target,source),exact,result::complete));
        JSONObject info=result.get(40,java.util.concurrent.TimeUnit.SECONDS);
        check(info!=null,"review "+target.name);
        java.util.concurrent.CompletableFuture<Boolean> saved=new java.util.concurrent.CompletableFuture<>();
        runOnMainSync(()->session[0].commit(choice,saved::complete));
        check(saved.get(30,java.util.concurrent.TimeUnit.SECONDS),"commit "+target.name+" "+info);
        return info;
    }
    private void combinedSearch() throws Exception {
        // Two independent feeds on loopback. A disabled feed must not receive the query.
        try(java.net.ServerSocket local=new java.net.ServerSocket(0,8,java.net.InetAddress.getByName("127.0.0.1"))){
            List<String> paths=Collections.synchronizedList(new ArrayList<>());
            Thread server=new Thread(()->{
                while(!local.isClosed()){
                    try(java.net.Socket socket=local.accept()){
                        socket.setSoTimeout(2000);
                        java.io.BufferedReader request=new java.io.BufferedReader(new java.io.InputStreamReader(socket.getInputStream(),UTF_8));
                        String first=request.readLine();
                        if(first==null)continue;
                        String path=first.split(" ")[1];
                        paths.add(path);
                        while(true){String line=request.readLine();if(line==null||line.isEmpty())break;}
                        String feed=path.equals("/browse")?"<feed/>":path.startsWith("/query")?
                                "<feed><entry><title>River</title><link type='application/epub+zip' href='/file.epub' rel='http://opds-spec.org/acquisition'/></entry></feed>":
                                "<feed><link rel='search' href='/query?q={searchTerms}' type='application/atom+xml'/></feed>";
                        socket.getOutputStream().write(("HTTP/1.0 200 OK\r\nContent-Type: application/atom+xml\r\nContent-Length: "+
                                feed.getBytes(UTF_8).length+"\r\n\r\n"+feed).getBytes(UTF_8));
                    }catch(java.io.IOException closed){if(local.isClosed())return;}
                }
            });
            server.start();
            String base="http://127.0.0.1:"+local.getLocalPort();
            CatalogSearch.Source first=new CatalogSearch.Source("A",base+"/opds",true);
            CatalogSearch.Source second=new CatalogSearch.Source("B",base+"/catalog",false);
            CatalogSearch.Source disabled=new CatalogSearch.Source("C",base+"/disabled",false);
            CatalogSearch.Source browse=new CatalogSearch.Source("D",base+"/browse",false);
            disabled.enabled=false;
            CatalogSearch search=new CatalogSearch();
            java.util.concurrent.CountDownLatch ready=new java.util.concurrent.CountDownLatch(3);
            List<String> found=new ArrayList<>();
            try{
                runOnMainSync(()->{
                    search.start(Arrays.asList(first,second),"old",result->found.add("stale"));
                    search.start(Arrays.asList(first,second,disabled,browse),"River & Sea",result->{
                        if(result.error==R.string.net_browse_only)found.add("browse");
                        if(result.page!=null&&result.page.rows.size()==1)found.add(result.source.name);
                        ready.countDown();
                    });
                });
                check(ready.await(8,java.util.concurrent.TimeUnit.SECONDS),"combined search timeout");
            }finally{runOnMainSync(search::close);}
            Collections.sort(found);
            check(found.equals(Arrays.asList("A","B","browse")),"latest results and independent feeds");
            check(!paths.contains("/disabled")&&Collections.frequency(paths,"/query?q=River%20%26%20Sea")==2,"only enabled feeds");
        }
    }

    private static byte[] comicZip(String name,byte[] content) throws Exception {
        java.io.ByteArrayOutputStream data=new java.io.ByteArrayOutputStream();
        try(java.util.zip.ZipOutputStream out=new java.util.zip.ZipOutputStream(data)){
            out.putNextEntry(new java.util.zip.ZipEntry(name));
            out.write(content);
            out.closeEntry();
        }
        return data.toByteArray();
    }

    private static void searchAndComics(Context context) throws Exception {
        CatalogSearch.Source fantasy=new CatalogSearch.Source("Fantasy Worlds",CatalogSearch.Source.FANTASY+"/",false);
        CatalogSearch.Source cool=new CatalogSearch.Source("CoolLib",CatalogSearch.Source.COOLLIB,false);
        check(fantasy.builtin()&&cool.builtin(),"catalog defaults");
        check(Opds.query(cool.directTemplate(),"A & Б").toString().equals(
                "https://coollib.net/opds/search?searchType=books&searchTerm=A%20%26%20%D0%91"),"skip search folders");
        check(Opds.query(fantasy.directTemplate(),"A & Б").toString().equals(
                "https://fantasy-worlds.org/opdssearch?q=A%20%26%20%D0%91"),"fantasy template");
        URL root=new URL(cool.url);
        String feed="<feed><entry><title>Глушановский Алексей</title><link type='application/atom+xml' href='/opds/author/28081'/></entry></feed>";
        URL author=CatalogBooks.coolAuthor(Opds.parse(root,feed.getBytes(UTF_8)),"Глушановский");
        check(author!=null&&author.getPath().equals("/opds/author/28081"),"CoolLib author lookup");
        check(CatalogBooks.coolAuthor(Opds.parse(root,feed.replace("href='/","href='https://example.org/").getBytes(UTF_8)),
                "Глушановский")==null,"reject off-site author");
        String chapters="<feed><link rel='next' href='?pageNumber=1'/><entry><title>Глава 2</title>"+
                "<link type='application/atom+xml' rel='related' href='/opds/author/2'/>"+
                "<link type='application/cbz' rel='http://opds-spec.org/acquisition/open-access' href='/b/9/download'/>"+
                "</entry><entry><title>Format unavailable</title><link type='application/atom+xml' rel='related' href='/a'/>"+
                "<link type='text/html' rel='alternate' href='/b/10'/></entry></feed>";
        Opds.Page page=CatalogBooks.books(null,Opds.parse(root,chapters.getBytes(UTF_8)),"Глава",false);
        check(page.rows.size()==1&&page.next!=null,"only downloadable works");
        Opds.Entry chapter=page.rows.get(0);
        check(chapter.books.size()==1&&chapter.books.get(0).format.equals("cbz"),"CBZ with extensionless URL");
        Bitmap bitmap=Bitmap.createBitmap(64,96,Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.rgb(204,114,50));
        java.io.ByteArrayOutputStream data=new java.io.ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.PNG,100,data);bitmap.recycle();
        byte[] comic=comicZip("pages/01.png",data.toByteArray());
        byte[] outer=comicZip("vol/part.CBZ",comic);
        Book imported=BookImport.receive(context,new ByteArrayInputStream(outer),outer.length,chapter,"cbz",Collections.emptyList());
        try{
            check(imported.name.endsWith(".cbz")&&Arrays.equals(comic,Files.readAllBytes(new File(imported.location).toPath())),
                    "keep inner comic, not wrapper");
            for(String type:new String[]{"cbz","zip"}){
                byte[] source=type.equals("zip")?outer:comic;
                check(BookImport.receive(context,new ByteArrayInputStream(source),source.length,chapter,type,
                        Collections.singletonList(imported))==imported,"same SHA for wrapped and plain CBZ");
            }
        }finally{new File(imported.location).delete();}
        byte[] corrupt=outer.clone();
        for(int i=corrupt.length-46;i>=0;i--){
            if(corrupt[i]==80&&corrupt[i+1]==75&&corrupt[i+2]==1&&corrupt[i+3]==2){corrupt[i+16]^=1;break;}
        }
        for(byte[] invalid:new byte[][]{corrupt,comicZip("bad.cbz",new byte[]{1,2,3}),comicZip("bad.cbz",outer),
                comicZip("note.txt",new byte[]{1}),comicZip("1.jpg",new byte[]{1,2})}){
            try{
                BookImport.receive(context,new ByteArrayInputStream(invalid),invalid.length,chapter,"cbz",Collections.emptyList());
                throw new AssertionError("invalid comic accepted");
            }catch(CatalogClient.Problem expected){}
        }
    }

    private static void networkCatalogs(Context context) throws Exception {
        URL root=Opds.url("192.168.1.25",true);
        check(root.toString().equals("http://192.168.1.25:8080/opds"),"Calibre defaults");
        check(Opds.url("https://my.example/books/opds/?library_id=Mine",true).toString()
                .equals("https://my.example/books/opds?library_id=Mine"),"Calibre prefix and library");
        check(Opds.resolve(root,"file:///data/books")==null&&Opds.resolve(root,"https://a:b@host/books")==null,"reject unsafe links");
        String feed="<feed xmlns='http://www.w3.org/2005/Atom'><title>Books</title>"+
            "<link rel='search' href='/opds/search/{searchTerms}?library_id=Books' type='application/atom+xml'/>"+
            "<link rel='next' href='?offset=20'/><entry><title>All</title><link type='application/atom+xml;type=feed' href='/opds/nav'/></entry>"+
            "<entry><title>River</title><author><name>Author</name></author>"+
            "<link type='application/epub+zip' href='/get/epub/1' rel='http://opds-spec.org/acquisition'/>"+
            "<link type='application/pdf' href='/pay' rel='http://opds-spec.org/acquisition/buy'/>"+
            "<link type='image/jpeg' href='/get/thumb/1' rel='http://opds-spec.org/thumbnail'/></entry></feed>";
        Opds.Page page=Opds.parse(root,feed.getBytes(UTF_8));
        check(page.rows.size()==2&&page.rows.get(0).section.toString().equals("http://192.168.1.25:8080/opds/nav"),"Calibre links");
        check(page.next.getFile().equals("/opds?offset=20"),"relative pagination");
        check(Opds.query(page.search,"A & Б").getFile().equals("/opds/search/A%20%26%20%D0%91?library_id=Books"),"search escaping");
        Opds.Entry entry=page.rows.get(1);
        check(entry.author.equals("Author")&&entry.books.size()==1&&entry.books.get(0).format.equals("epub"),"only supported acquisition links");
        check(CatalogBooks.books(null,page,"River",false).rows.size()==1&&page.rows.get(0)==entry,
                "catalog navigation must not count as a book");
        String sample="<feed><entry><title>1. АЛЕКСАНДР ПУШКИН</title><link type='application/atom+xml' href='PUSHKIN/'/></entry>"+
                "<entry><title>Капитанская дочка (224k)</title><link type='application/epub' href='PUSHKIN/kapitan.epub' rel='acquisition'/></entry>"+
                "<entry><title>Repeat</title><link type='application/epub' href='PUSHKIN/kapitan.epub' rel='acquisition'/></entry>"+
                "<entry><title>Empty</title><content type='text'>( 0 )</content><link type='application/atom+xml' href='empty/'/></entry>";
        page=Opds.parse(new URL(Opds.MOSHKOV+"GrepSearch?Search=test"),sample.getBytes(UTF_8));
        check(page.rows.size()==3,"remove zero count section");
        CatalogBooks.books(null,page,"Капитанская дочка",true);
        check(page.rows.size()==1&&page.rows.get(0).author.equals("Александр Пушкин")&&
                page.rows.get(0).title.equals("Капитанская дочка"),"Lib.ru author and deduplication");
        String detail="<feed><entry><title>Emma</title><link type='application/atom+xml' href='/ebooks/158.opds'/></entry>"+
                "<entry><title>Subjects</title><link type='application/atom+xml' href='/subjects.opds'/></entry></feed>";
        page=Opds.parse(new URL(Opds.GUTENBERG),detail.getBytes(UTF_8));
        CatalogBooks.books(null,page,"Emma",false);
        check(page.rows.size()==1&&page.rows.get(0).detail,"keep Gutenberg detail, drop folders");
        JSONObject wiki=new JSONObject("{\"query\":{\"pages\":{"+
                "\"1\":{\"title\":\"Онегин\",\"ns\":0,\"pageprops\":{\"disambiguation\":\"\"}},"+
                "\"2\":{\"title\":\"Евгений Онегин (Пушкин)/Глава 1\",\"ns\":0},"+
                "\"3\":{\"title\":\"Евгений Онегин (Пушкин)\",\"ns\":0}}}}");
        page=CatalogBooks.wikiPage(wiki,"Онегин");
        check(page.rows.size()==1&&page.rows.get(0).title.equals("Евгений Онегин")&&
                page.rows.get(0).author.equals("Пушкин")&&page.rows.get(0).books.get(0).format.equals("epub")&&
                Uri.decode(page.rows.get(0).books.get(0).url.getQuery()).endsWith("Евгений Онегин (Пушкин)"),"wiki export");
        page=CatalogBooks.tolstoy(context.getAssets(),"");
        check(page.rows.size()==91,"90 volumes plus index");
        for(Opds.Entry volume:page.rows){
            check(!volume.books.isEmpty(),"no empty volumes");
            for(Opds.Edition ed:volume.books)check(ed.url.toString().startsWith("https://tolstoy.ru/upload/iblock/")&&
                    Arrays.asList("fb2","epub","pdf").contains(ed.format),"valid publisher files");
        }
        check(CatalogBooks.tolstoy(context.getAssets(),"Толстой Война и мир").rows.size()>=4&&
                CatalogBooks.tolstoy(context.getAssets(),"Пушкин").rows.isEmpty(),"local author/title search");
        check(CatalogBooks.rank("Мертвые души","Гоголь","мертвые души")==0,"ё and е");
        String lib="<feed><entry><title>Книга (24k)</title><content type='text'>( &nbsp;6 )</content>"+
                "<link rel='http://opds-spec.org/acquisition/open-access' href='a.fb2.zip' type='application/fb2+zip'/></entry>";
        entry=Opds.parse(new URL(Opds.MOSHKOV),lib.getBytes(UTF_8)).rows.get(0);
        check(entry.title.equals("Книга")&&entry.books.get(0).format.equals("fbz"),"Lib.ru markup");
        String author="<feed><entry><title>1. ЧАРЛЬЗ ДИККЕНС</title><link type='application/atom+xml' href='a/'/></entry></feed>";
        check(Opds.parse(new URL(Opds.MOSHKOV),author.getBytes(UTF_8)).rows.get(0).title.equals("Чарльз Диккенс"),"combined author title");
        String json="{\"metadata\":{\"title\":\"List\"},\"links\":[{\"rel\":\"search\",\"href\":\"/find{?query}\"}],"+
            "\"publications\":[{\"metadata\":{\"title\":\"Text\",\"author\":{\"name\":\"Jane\"}},\"links\":[{\"href\":\"book.txt\",\"type\":\"text/plain\","+
            "\"rel\":[\"http://opds-spec.org/acquisition/open-access\"]}]}]}";
        page=Opds.parse(root,json.getBytes(UTF_8));
        check(Opds.query(page.search,"A").getFile().equals("/find?query=A")&&page.rows.get(0).author.equals("Jane"),"OPDS 2");
        String os="<OpenSearchDescription><Url type='application/atom+xml' template='https://example.org/books?q={searchTerms}'/></OpenSearchDescription>";
        check(Opds.query(Opds.openSearch(root,os.getBytes(UTF_8)),"tea").getQuery().equals("q=tea"),"OpenSearch");
        byte[] book=("QA text "+UUID.randomUUID()).getBytes(UTF_8);
        Book copy=BookImport.receive(context,new ByteArrayInputStream(book),book.length,entry,"txt",Collections.emptyList());
        try{
            Book again=BookImport.receive(context,new ByteArrayInputStream(book),-1,entry,"txt",Collections.singletonList(copy));
            check(again==copy&&BookImport.isCatalogCopy(context,copy),"reuse catalog download");
            try{
                BookImport.receive(context,new ByteArrayInputStream(book),book.length+1,entry,"txt",Collections.emptyList());
                throw new AssertionError("truncated download");
            }catch(CatalogClient.Problem expected){}
            try{
                BookImport.receive(context,new ByteArrayInputStream(book),-1,entry,"epub",Collections.emptyList());
                throw new AssertionError("bad EPUB");
            }catch(CatalogClient.Problem expected){}
        }finally{new File(copy.location).delete();}
    }

    private static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
    }
    private static Book fixture(File root,String name,String text) throws Exception{
        File file=new File(root,name+".txt");
        Files.write(file.toPath(),text.getBytes("UTF-8"));
        return new Book(file.getName(),file.getAbsolutePath());
    }
    // Opt in with -e rotation TapexQA after choosing Documents/TapexQA in a disposable AVD.
    private void rotation(Context context) throws Exception{
        Uri tree=AutoBackupJob.tree(context);
        check(android.os.Build.MODEL.contains("sdk_gphone")&&tree!=null&&
            "primary:Documents/TapexQA".equals(android.provider.DocumentsContract.getTreeDocumentId(tree)),
            "requires a disposable emulator and its dedicated test folder");
        File folder=new File(android.os.Environment.getExternalStorageDirectory(),"Documents/TapexQA");
        File manual=new File(folder,"manual-"+UUID.randomUUID()+".zip");
        Map<String,Book> books=LibraryTransfer.library(context);
        Book sample=books.values().stream().filter(b->b.name.equals("QA-Long.fb2")).findFirst().get();
        AutoBackupStore store=new AutoBackupStore(context,tree);
        java.util.concurrent.CompletableFuture<String> json=new java.util.concurrent.CompletableFuture<>();
        runOnMainSync(()->ReadingBackup.transferSnapshot(context,json::complete));
        JSONObject snapshot=new JSONObject(json.get(23,java.util.concurrent.TimeUnit.SECONDS));
        ReadingStatus status=new ReadingStatus(context);
        int original=status.progress(sample.identity);
        check(!status.isRead(sample.identity),"use an unfinished test book");
        store.save(snapshot);
        File first=folder.listFiles(f->f.getName().startsWith("Tapex-auto-"))[0];
        Files.copy(first.toPath(),manual.toPath());
        long date=store.last();
        check(date>0&&!store.save(snapshot)&&date==store.last(),"unchanged backup skipped");
        try{
            int base=original==1?10:0;
            for(int i=1;i<=4;i++){
                status.saveProgress(sample.identity,base+i);
                check(store.save(snapshot),"changed progress");
            }
            File[] files=folder.listFiles(f->f.getName().startsWith("Tapex-auto-"));
            check(files.length==3&&!first.exists()&&manual.isFile(),"keep last three and manual copy");
            date=store.last();
            status.saveProgress(sample.identity,base+5);
            JSONObject broken=new JSONObject(snapshot.toString());
            broken.remove("defaults");
            try{store.save(broken);throw new AssertionError("invalid profile accepted");}
            catch(org.json.JSONException expected){}
            check(date==store.last()&&Arrays.stream(files).allMatch(File::exists),"failure preserves all copies");
            Set<Integer> found=new TreeSet<>();
            for(File file:files){
                try(LibraryTransfer.Preview preview=LibraryTransfer.inspect(context,Uri.fromFile(file),books)){
                    check(preview.sections==AutoBackupStore.SECTIONS&&(preview.sections&LibraryTransfer.FILES)==0,
                        "portable archive without book files");
                    preview.prepare(context,preview.sections);
                    for(LibraryTransfer.Item item:preview.items)if(item.name.equals(sample.name)){
                        check(item.target!=null,"book matched for restore");
                        int saved=item.json.getJSONObject("status").getInt("progress:portable-book");
                        found.add(saved-base);
                        preview.commit(context,LibraryTransfer.READING,false);
                        check(status.progress(sample.identity)==saved,"restore progress from automatic ZIP");
                    }
                }
            }
            check(found.equals(new TreeSet<>(Arrays.asList(2,3,4))),"last three progress values");
        }finally{
            // Instrumentation can exit before a pending SharedPreferences.apply() is flushed.
            android.content.SharedPreferences.Editor restore=context.getSharedPreferences("reading-status",0).edit();
            String key=ReadingStatus.PROGRESS+sample.identity;
            if(original<0)restore.remove(key);else restore.putInt(key,original);
            check(restore.commit(),"restore fixture state");
        }
    }

    private static void readingStyles(Context context,Book a,Book b) throws Exception{
        android.content.SharedPreferences prefs=context.getSharedPreferences("test-styles",Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        ReadingStyles styles=new ReadingStyles(prefs);
        String first=ReadingStyles.key(a,""),second=ReadingStyles.key(b,"");
        check(!first.equals(second)&&!first.equals(ReadingStyles.key(a,"part.fb2"))&&
            !ReadingStyles.key(a,"part.fb2").equals(ReadingStyles.key(a,"other.fb2")),"book and ZIP scopes");
        JSONObject current=new JSONObject().put("font",18).put("face","serif").put("dayTheme","paper")
            .put("nightTheme","night").put("theme","paper").put("volumeKeys","system")
            .put("themeScheduleEnabled",true).put("textColorDay",JSONObject.NULL).put("inline",12);
        styles.save("One",current);
        check(styles.matches("One",current),"saved snapshot");
        styles.enable(first,current);
        current.put("font",23).put("dayTheme","linen").put("theme","linen").put("inline",24)
            .put("textColorDay","#112233").put("volumeKeys","up-next");
        styles.store(first,current);
        JSONObject global=new JSONObject(prefs.getString("options",""));
        check(global.getInt("font")==18&&global.getInt("inline")==12&&global.getString("theme").equals("paper")&&
            global.isNull("textColorDay")&&global.getString("volumeKeys").equals("up-next"),"scope isolation");
        JSONObject changes=new JSONObject(prefs.getString(first,""));
        check(changes.length()==4&&changes.getInt("font")==23&&!changes.has("face")&&
            !changes.has("volumeKeys"),"book stores only differing appearance fields");
        styles.save("Two",current);
        current.put("theme","night").put("themeScheduleEnabled",false);
        styles.apply("One",current);
        check(current.getInt("font")==18&&current.getString("theme").equals("night")&&
            !current.getBoolean("themeScheduleEnabled")&&current.getString("volumeKeys").equals("up-next"),
            "profiles preserve mode, clock and controls");
        styles.store(first,current);
        check(styles.local(first)&&new JSONObject(prefs.getString(first,"")).length()==0,
            "returning all fields to shared values keeps the scope but clears overrides");
        styles.apply("Two",current);
        check(current.getInt("font")==23&&current.getString("theme").equals("night"),"apply saved style");
        styles.remove("Two");
        check(styles.names().size()==1&&current.getInt("font")==23,"deleting a snapshot leaves the book alone");
        styles.store(first,current);
        check(styles.local(first)&&!styles.local(second),"only one book customized");
        styles.forgetAsset("face","serif","sans");
        styles.disable(first,current);
        check(!styles.local(first)&&current.getInt("font")==18&&current.getString("theme").equals("night")&&
            current.getString("face").equals("sans"),"restore global without missing media");
        current.put("face","mono");
        styles.apply("One",current);
        check(current.getString("face").equals("sans"),"removed media cleared from saved styles");
        prefs.edit().clear().commit();
    }
    private static void quickAccess(Context context,Book book){
        for(int progress:new int[]{-1,0,1,99,100}){
            int matches=0;
            for(LibraryActivity.StatusFilter filter:LibraryActivity.StatusFilter.values()){
                boolean accepted=filter.accepts(progress);
                if(filter==LibraryActivity.StatusFilter.ALL)check(accepted,"all statuses");
                else if(accepted)matches++;
            }
            check(matches==1,"overlap or gap for "+progress);
        }
        check(LibraryActivity.StatusFilter.READING.accepts(0)&&
            LibraryActivity.StatusFilter.NEW.accepts(-1)&&
            LibraryActivity.StatusFilter.FINISHED.accepts(100),"reading boundaries");
        android.content.Intent open=ContinueWidget.openIntent(context);
        check(ContinueWidget.requested(open)&&open.getExtras()==null,"widget intent contains no title or file");
        check(ContinueWidget.title(context,book,true).equals(context.getString(R.string.widget_continue))&&
            ContinueWidget.title(context,book,false).equals(book.displayTitle()),"widget title privacy");
        for(LauncherIcon icon:LauncherIcon.values()){
            check(!open.getComponent().equals(icon.component(context)),"widget independent of launcher alias");
        }
        check(open.getComponent().getClassName().equals(LibraryHomeActivity.class.getName()),"shared library entry");
    }
    private static void catalogHashes(Context context) throws Exception{
        List<CardCatalog.Entry> album=CardCatalog.entries(context);
        check(album.size()==102,"twelve downloadable albums");
        for(CardCatalog.Album set:CardCatalog.Album.values()){
            int count=0;
            for(CardCatalog.Entry item:album)if(item.album==set)count++;
            int expected;
            switch(set){
                case COZY: case NATURE: expected=12; break;
                case NIGHT: case MINIMAL: expected=10; break;
                case SUNSETS: case ROMANCE: case SEA: case MELANCHOLY: case ANIMALS: expected=8; break;
                case BOTANICAL: case CITY: case FANTASY: expected=6; break;
                default: throw new AssertionError("Missing album count for "+set.id);
            }
            check(count==expected,"background count for "+set.id);
        }
        for(CardCatalog.Entry item:album){
            check(item.source.hash.matches("[a-f0-9]{64}"),"pinned background digest");
            check(item.source.width==1080&&item.source.height==1350,"full-size background");
            check(item.primary.startsWith("https://tapex.xelopat.ru/quote-backgrounds/"+item.album.id+"/"),"album URL");
            check(item.mirror.startsWith("https://i.postimg.cc/"),"background mirror");
        }
        CardCatalog.Source background=album.get(0).source;
        for(int size:new int[]{background.length-1,background.length,background.length+1}){
            try{
                background.verified(new java.io.ByteArrayInputStream(new byte[size]));
                throw new AssertionError("invalid background accepted");
            }catch(java.io.IOException expected){}
        }
        String id="catalog-lora";
        File file=File.createTempFile("invalid-font-",null,context.getCacheDir());
        try{
            try(java.io.RandomAccessFile out=new java.io.RandomAccessFile(file,"rw")){
                out.setLength(ReadingFonts.entry(context,id).getLong("bytes"));
            }
            try{
                ReadingFonts.validate(context,id,file);
                throw new AssertionError("same-length invalid font accepted");
            }catch(java.io.IOException expected){}
        }finally{file.delete();}
    }

    private static void sampleNotices() throws Exception{
        String notice="Конец ознакомительного фрагмента.";
        String message=notice+"\nПрочитайте книгу, купив полную легальную версию (https://www.litres.ru/book/test/)."
            +"\nБезопасно оплатить книгу можно удобным способом.";
        String promo="<section id=\"litres_trial_promo\"><p>"+message+"</p></section>";
        byte[] prefix=new byte[526757];
        Arrays.fill(prefix,(byte)'a');
        java.io.ByteArrayOutputStream data=new java.io.ByteArrayOutputStream();
        data.write(prefix);
        data.write((promo+"</body><binary>").getBytes("UTF-8"));
        check(BookSample.inspect(new java.io.ByteArrayInputStream(data.toByteArray()),"fb2"),"FB2 promo beyond 512 KiB");
        data.reset();
        data.write(prefix,0,36860);
        data.write((promo+"</body>").getBytes("UTF-8"));
        check(BookSample.inspect(new java.io.ByteArrayInputStream(data.toByteArray()),"epub"),"split EPUB marker");
        byte[] plain=(message+"\r\n\r\nnotes\r\n\r\nПримечания\r\n1. Сноска").getBytes("windows-1251");
        check(BookSample.inspect(new java.io.ByteArrayInputStream(plain),"txt"),"legacy TXT with endnotes");
        String rider="Бесплатный фрагмент закончился. Купите книгу, чтобы продолжить чтение.";
        String lean="This content is not available in the sample book. The book can be purchased on Leanpub at "
            +"<a href=\"https://leanpub.com/test\">ссылка</a>";
        check(sample("Глава первая\n\n"+rider,"txt"),"closing paragraph");
        check(sample(lean+lean,"epub"),"repeated chapter replacements");
        for(String negative:new String[]{
                "Демо. Купить полную версию. Литрес.", "Демон, красавица и дракон",
                "Эта книга продается на leanpub.com", "Полная версия: https://example.com/",
                "Купить книгу, бесплатные главы, новинки", "Ознакомительный фрагмент из архива. Глава вторая.",
                "Автор цитирует «"+notice+"» и продолжает рассказ.",notice,"— "+notice+" Купить полную версию?",
                "Цитата:\n"+message+"\nГлава 2. Продолжение", "Пример:\n"+rider+"\nДалее автор поясняет.",
                "Он прочитал: «"+rider+"»", "<binary>"+promo, promo+"<p>А теперь продолжим</p></body>",
                "<section id=\"litres_trial_promo\">Пример</section></body>",lean}){
            check(!sample(negative,"fb2")&&!sample(negative,"txt")&&!sample(negative,"epub"),"false sample: "+negative);
        }
        check(!BookSample.pdfNotice("Сравним фразы: "+notice+" Приобрести полную версию книги можно здесь.",0),"PDF quote");
        String link="Полная версия: https://alpinabook.ru/catalog/book-test/";
        check(BookSample.pdfNotice(link,0)&&!BookSample.pdfNotice(link,1)&&
            !BookSample.pdfNotice(link+" Далее приведён текст статьи.",0),"PDF link only at end");
    }

    private static boolean sample(String text,String format) throws Exception{
        return BookSample.inspect(new java.io.ByteArrayInputStream(text.getBytes("UTF-8")),format);
    }

    private static void cardSignature(Context context){
        check("tapex".equals(context.getString(R.string.year_brand)),"lowercase card signature");
        QuoteCard quote=new QuoteCard(context,"A test quote","Source");
        YearCard year=new YearCard(context);
        year.render(2026,"42 h","77",12,false);
        int w=IllustratedCard.W,h=IllustratedCard.H;
        Bitmap photo=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        try{
            for(int background:new int[]{0xff1a273d,0xffeee6da,0xff808080}){
                int[] band=signatureBand(quote,photo,background);
                check(Arrays.equals(band,signatureBand(year,photo,background)),"identical quote and year signatures");
            }
        }finally{photo.recycle();}
    }

    private static int[] signatureBand(IllustratedCard card,Bitmap photo,int background){
        int w=photo.getWidth(),h=photo.getHeight();
        photo.eraseColor(background);
        card.drawPhotoPreview(photo);
        int[] footer=new int[w*110];
        photo.getPixels(footer,0,w,0,h-110,w,110);
        for(int pixel:footer)check(pixel==background,"no footer over the artwork");

        // On a flat photo the first non-uniform row starts the wordmark.
        // Its position follows the quote length or the year heading.
        int paper=photo.getPixel(0,0);
        int[] row=new int[w];
        int top=0;
        outer: for(;top<h/2;top++){
            photo.getPixels(row,0,w,0,top,w,1);
            for(int pixel:row)if(pixel!=paper)break outer;
        }
        check(top<h/2,"signature above the text");
        int[] band=new int[w*44];
        photo.getPixels(band,0,w,0,top,w,44);
        int readable=0,left=w,right=0,peakDelta=0;
        boolean lightInk=Color.luminance(paper)<.4f;
        for(int i=0;i<band.length;i++){
            int pixel=band[i],x=i%w;
            if(pixel==paper)continue;
            check(Math.abs(x-w/2)<150,"no backing beyond the wordmark");
            peakDelta=Math.max(peakDelta,Math.abs(Color.red(pixel)-Color.red(paper)));
            float ratio=(Color.luminance(pixel)+.05f)/(Color.luminance(paper)+.05f);
            if(lightInk?ratio>=4.5f:ratio<=1/4.5f){
                readable++;left=Math.min(left,x);right=Math.max(right,x);
            }
        }
        check(readable>900&&Math.abs(left+right-w)<=10,"contrasting wordmark at top center");
        int fullDelta=Math.abs(Color.red(lightInk?Color.WHITE:0xff152337)-Color.red(paper));
        check(Math.abs(peakDelta-fullDelta*.68f)<=2,"signature at 68 percent opacity");
        return band;
    }

    private static void textActions(Context context) throws Exception{
        android.content.SharedPreferences prefs=context.getSharedPreferences("test-selection-toolbar",0);
        prefs.edit().clear().commit();
        Surface host=new Surface(){
            {attachBaseContext(context);}
            @Override public android.content.SharedPreferences getSharedPreferences(String name,int mode){
                return name.equals("selection-toolbar")?prefs:super.getSharedPreferences(name,mode);
            }
        };
        TextActions actions=new TextActions(host);
        check(actions.pinned.size()==3&&actions.pinned.get(0).id.equals(TextActions.COPY)&&
            actions.pinned.get(1).id.equals(TextActions.BOOKMARK)&&actions.pinned.get(2).id.equals(TextActions.TRANSLATE),
            "compact selection defaults");
        check(actions.overflowItems().get(0).id.equals(TextActions.WEB),"web search first in More");
        actions.move(actions.overflowItems().get(0),TextActions.Place.PANEL,0,()->{});
        actions=new TextActions(host);
        check(actions.pinned.size()==4&&actions.pinned.get(0).id.equals(TextActions.WEB),"manual layout survives");
        Vocabulary words=new Vocabulary(prefs);
        prefs.edit().clear().commit();
        check(words.save("Ключ","ru","Ключ от двери.","Книга 1")==R.string.dictionary_saved,"word saved");
        check(words.save("ключ","ru","Ключ от двери.","Книга 1")==R.string.dictionary_exists,"same example");
        check(words.save("ключ","ru","Лесной ключ.","Книга 2")==R.string.dictionary_example,"second context");
        check(words.save("ключ","uk","Інший ключ.","Книга 3")==R.string.dictionary_saved,"language distinction");
        check(words.all().size()==2,"one card per language");
        Vocabulary.Word key=words.all().stream().filter(w->w.examples.length()==2).findFirst().get();
        words.meaning(key,"Моё пояснение");
        check(new Vocabulary(prefs).all().stream().anyMatch(w->w.meaning.equals("Моё пояснение")),"meaning persists");
        String extract="= Русский =\n==== Значение ====\nпредмет для замка ◆ Лишний пример\n"+
            "подсказка [1]\n==== Синонимы ====\nлишнее\n==== Значение ====\nисточник\n= Английский =\n==== Значение ====\nother";
        check(WordDefinitions.definitions(extract).equals("предмет для замка\n\nисточник\n\nподсказка"),"Russian senses");
        check(WordDefinitions.lemma("= Русский =\nформа прошедшего времени глагола идти").equals("идти"),"explicit lemma");
        check(WordDefinitions.term(" Ёлка ").equals("ёлка")&&WordDefinitions.term("ключ от двери").isEmpty()
            &&WordDefinitions.term("ключ|дверь").isEmpty()&&WordDefinitions.term("keyboard").isEmpty(),"single Russian term");
        check(WordDefinitions.variants("диковину").contains("диковина"),"accusative candidate");
        WordDefinitions result=new WordDefinitions("ключ","предмет для замка",false);
        check(words.cache(key,result),"cache result");
        words.meaning(key,"Моя запись");
        check(new Vocabulary(prefs).all().stream().anyMatch(w->w.meaning.equals("Моя запись")&&
            w.definition.equals(result.definition)&&w.examples.length()==2&&w.search().contains("замка")),"keep note and examples");
        words.delete(key);
        check(!words.cache(key,result),"late response must not restore a deleted word");
        words.save("ключ","ru","Новый ключ.","Книга 4");
        check(!words.cache(key,result),"late response must not replace a new card");
        words.delete(words.all().stream().filter(w->w.key.equals(key.key)).findFirst().get());
        check(words.all().size()==1,"delete just one card");
        prefs.edit().clear().commit();
    }

    private static void test(Context context) throws Exception{
        check(ReadAloudService.remainingBreak(false,false,0)==0,"no gap within a paragraph");
        check(ReadAloudService.remainingBreak(false,true,70)==110,"subtract preparation time");
        check(ReadAloudService.remainingBreak(true,true,80)==540,"chapter gap overrides paragraph");
        check(ReadAloudService.remainingBreak(true,false,700)==0,"late clip starts immediately");
        for(boolean online:new boolean[]{true,false})for(boolean missing:new boolean[]{true,false}){
            android.speech.tts.Voice v=new android.speech.tts.Voice("qa",Locale.US,300,200,online,
                missing?Collections.singleton(android.speech.tts.TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED):Collections.emptySet());
            check(SpeechVoices.installed(v)==(!online&&!missing),"filter remote and missing voices");
        }
        File root=Files.createTempDirectory(context.getCacheDir().toPath(),"shelves").toFile();
        String group=root.getName(),key="group:"+group;
        Book a=fixture(root,"a",group+"a"),b=fixture(root,"b",group+"b");
        Book x=fixture(root,"x",group+"a"),y=fixture(root,"y",group+"b");
        JSONObject snapshot=new JSONObject().put("records",new JSONObject("{\"a\":1,\"b\":2}")).put("sources",new JSONObject());
        String signature=AutoBackupStore.signature(context,Arrays.asList(a,b),snapshot);
        snapshot.put("records",new JSONObject("{\"b\":2,\"a\":1}"));
        check(signature.equals(AutoBackupStore.signature(context,Arrays.asList(a,b),snapshot)),"stable backup signature");
        snapshot.getJSONObject("records").put("a",3);
        check(!signature.equals(AutoBackupStore.signature(context,Arrays.asList(a,b),snapshot)),"changed record");
        readingStyles(context,a,b);
        quickAccess(context,a);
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
        check(LibraryActivity.distinctBooks(Arrays.asList(a,x))==2,"unknown content remains separate");
        check(LibraryActivity.distinctBooks(Arrays.asList(a.withFingerprint(digest),
            x.withFingerprint(BookContent.hash(context,x,"")),b.withFingerprint(BookContent.hash(context,b,""))))==2,
            "three files with two distinct book hashes");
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
