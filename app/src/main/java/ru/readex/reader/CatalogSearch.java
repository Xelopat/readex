package ru.readex.reader;

import android.os.Handler;
import android.os.Looper;

import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Owned by one open sheet. Each feed has independent credentials and cancellation. */
final class CatalogSearch {
    static final class Source {
        static final String FANTASY="https://fantasy-worlds.org/opds";
        static final String COOLLIB="https://coollib.net/opds";
        final String name,url;
        final boolean calibre;
        boolean enabled=true;
        volatile URL template;
        private String user="",password="";
        static String canonical(String url){
            for(String root:new String[]{FANTASY,COOLLIB})
                if(url.equals(root)||url.equals(root+"/"))return root;
            return url;
        }
        Source(String name,String url,boolean calibre){this.name=name;this.url=canonical(url);this.calibre=calibre;}
        boolean directSearch(){return url.equals(FANTASY)||url.equals(COOLLIB);}
        android.content.res.AssetManager assets;
        boolean builtin(){return directSearch()||url.equals(Opds.MOSHKOV)||url.equals(Opds.GUTENBERG)||
                url.equals(CatalogBooks.WIKI)||url.equals(CatalogBooks.TOLSTOY);}
        boolean index(){return url.equals(CatalogBooks.WIKI)||url.equals(CatalogBooks.TOLSTOY);}
        CatalogClient connection() throws MalformedURLException{
            CatalogClient client=new CatalogClient(Opds.url(url,false));
            client.username=user;client.password=password;
            return client;
        }
        void signedIn(CatalogClient client){
            user=client.username;password=client.password;
        }
        void signOut(){user=password="";}

        // Both catalogs also advertise generic search links on subpages.
        // CoolLib's generic link returns two navigation folders, never works.
        URL directTemplate() throws MalformedURLException{
            if(url.equals(FANTASY))return new URL("https://fantasy-worlds.org/opdssearch?q={searchTerms}");
            if(url.equals(COOLLIB))return new URL(COOLLIB+"/search?searchType=books&searchTerm={searchTerms}");
            throw new MalformedURLException();
        }

        Opds.Page find(CatalogClient client,String query) throws Exception {
            if(url.equals(CatalogBooks.WIKI))return CatalogBooks.wiki(client,query);
            if(url.equals(CatalogBooks.TOLSTOY))return CatalogBooks.tolstoy(assets,query);
            URL root=Opds.url(url,false);
            URL search=directSearch()?directTemplate():template;
            if(search==null){
                if(url.equals(Opds.MOSHKOV))search=Opds.resolve(root,"GrepSearch?Search={searchTerms}");
                else if(url.equals(Opds.GUTENBERG))search=Opds.resolve(root,"/ebooks/search.opds/?query={searchTerms}");
                else search=client.page(root,null).search;
                if(search==null)throw new CatalogClient.Problem(R.string.net_browse_only);
                template=search;
            }
            Opds.Page page=client.page(search,query);
            CatalogBooks.books(client,page,query,url.equals(Opds.MOSHKOV));
            if(url.equals(COOLLIB)&&page.rows.isEmpty()&&page.next==null&&CatalogBooks.key(query).length()>=3){
                URL authors=new URL(COOLLIB+"/search?searchType=authors&searchTerm={searchTerms}");
                URL shelf=CatalogBooks.coolAuthor(client.page(authors,query),query);
                if(shelf!=null)page=CatalogBooks.books(client,client.page(shelf,null),query,false);
            }
            if(directSearch()||page.search==null)page.search=search;
            return page;
        }
    }

    static final class Result {
        final Source source;
        final Opds.Page page;
        final int error,status;
        Result(Source source,Opds.Page page,int error){
            this(source,page,error,0);
        }
        Result(Source source,Opds.Page page,int error,int status){
            this.source=source;this.page=page;this.error=error;this.status=status;
        }
    }

    private final ExecutorService pool=Executors.newFixedThreadPool(4);
    private final Handler main=new Handler(Looper.getMainLooper());
    private final List<Future<?>> work=new ArrayList<>();
    private final List<CatalogClient> connections=new ArrayList<>();
    private int generation;

    void start(List<Source> sources,String query,Consumer<Result> receive){
        cancel();
        int id=generation;
        for(Source source:sources){
            if(!source.enabled)continue;
            CatalogClient client;
            try{client=source.connection();}
            catch(MalformedURLException invalid){
                receive.accept(new Result(source,null,R.string.net_address_error));continue;
            }
            connections.add(client);
            work.add(pool.submit(()->{
                Opds.Page page=null;
                int error=0,status=0;
                try{page=source.find(client,query);}
                catch(Exception failure){
                    error=CatalogClient.reason(failure);
                    if(failure instanceof CatalogClient.Problem)status=((CatalogClient.Problem)failure).status;
                }
                Result result=new Result(source,page,error,status);
                main.post(()->{if(generation==id)receive.accept(result);});
            }));
        }
    }
    void cancel(){
        generation++;
        for(Future<?> job:work)job.cancel(true);
        for(CatalogClient client:connections)client.cancel();
        work.clear();connections.clear();
    }
    void close(){cancel();pool.shutdownNow();}
}
