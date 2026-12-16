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
        final String name,url;
        final boolean calibre;
        boolean enabled=true;
        volatile URL template;
        private String user="",password="";
        Source(String name,String url,boolean calibre){this.name=name;this.url=url;this.calibre=calibre;}
        boolean builtin(){return url.equals(Opds.MOSHKOV)||url.equals(Opds.GUTENBERG);}
        CatalogClient connection() throws MalformedURLException{
            CatalogClient client=new CatalogClient(Opds.url(url,false));
            client.username=user;client.password=password;
            return client;
        }
        void signedIn(CatalogClient client){
            user=client.username;password=client.password;
        }
        void signOut(){user=password="";}

        Opds.Page find(CatalogClient client,String query) throws Exception {
            URL root=Opds.url(url,false);
            URL search=template;
            if(search==null){
                if(url.equals(Opds.MOSHKOV))search=Opds.resolve(root,"GrepSearch?Search={searchTerms}");
                else if(url.equals(Opds.GUTENBERG))search=Opds.resolve(root,"/ebooks/search.opds/?query={searchTerms}");
                else search=client.page(root,null).search;
                if(search==null)throw new CatalogClient.Problem(R.string.net_browse_only);
                template=search;
            }
            Opds.Page page=client.page(search,query);
            if(page.search==null)page.search=search;
            return page;
        }
    }

    static final class Result {
        final Source source;
        final Opds.Page page;
        final int error;
        Result(Source source,Opds.Page page,int error){
            this.source=source;this.page=page;this.error=error;
        }
    }

    private final ExecutorService pool=Executors.newFixedThreadPool(3);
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
                int error=0;
                try{page=source.find(client,query);}
                catch(CatalogClient.Problem failure){error=failure.message;}
                catch(javax.net.ssl.SSLException invalid){error=R.string.net_tls;}
                catch(Exception unavailable){error=R.string.net_offline;}
                Result result=new Result(source,page,error);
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
