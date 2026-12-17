package ru.readex.reader;

import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.*;
import android.content.pm.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.widget.Toast;
import org.json.JSONObject;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Optional offline companion. One PDF page at a time, never a book URI. */
final class PdfOcr {
    static final String PACKAGE="ru.readex.ocr";
    static final Uri PROVIDER=Uri.parse("content://ru.readex.ocr.pages");
    static final String SIGNER="493c77dd7b25f64bd646c1c7daaf44e1c044a70bee918f26be7b662746905c86";
    static final String SITE="https://tapex.xelopat.ru/ocr/";
    private static final String[] LANGUAGES={"rus","eng","rus+eng"};
    private final ReaderActivity host;
    private final Consumer<String> changed;
    private final SharedPreferences preferences;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Map<Integer,Future<String>> jobs=new LinkedHashMap<>();
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile String language="",key="",entry;
    private volatile int generation;
    private boolean awaitingInstall;
    private AlertDialog downloadDialog;

    PdfOcr(ReaderActivity host,Consumer<String> changed){
        this.host=host;
        this.changed=changed;
        preferences=host.getSharedPreferences("pdf-ocr",Context.MODE_PRIVATE);
    }

    static boolean trusted(Context context){
        PackageManager manager=context.getPackageManager();
        try{
            ProviderInfo provider=manager.resolveContentProvider(PROVIDER.getAuthority(),0);
            if(provider==null||!PACKAGE.equals(provider.packageName))return false;
            PackageInfo app=manager.getPackageInfo(PACKAGE,Build.VERSION.SDK_INT>=28?
                PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES);
            Signature[] signatures=Build.VERSION.SDK_INT>=28?app.signingInfo.getApkContentsSigners():app.signatures;
            return app.versionCode>=1&&signatures!=null&&signatures.length==1&&
                SIGNER.equals(BookContent.hex(MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray())));
        }catch(Exception unavailable){return false;}
    }

    synchronized String bind(String hash,String document){
        if(!hash.equals(key)||!Objects.equals(entry,document))cancel();
        key=hash;
        entry=document;
        String saved=preferences.getString(hash,"");
        language=!hash.isEmpty()&&Arrays.asList(LANGUAGES).contains(saved)&&trusted(host)?saved:"";
        return language;
    }

    void options(){
        if(key.isEmpty()){message(R.string.ocr_failed);return;}
        if(!trusted(host)){
            try{
                host.getPackageManager().getPackageInfo(PACKAGE,0);
                message(R.string.ocr_untrusted);
                return;
            }catch(PackageManager.NameNotFoundException missing){offerDownload();return;}
        }
        String[] choices={host.getString(R.string.ocr_russian),host.getString(R.string.ocr_english),
            host.getString(R.string.ocr_both)};
        int[] selected={Math.max(0,Arrays.asList(LANGUAGES).indexOf(language))};
        AlertDialog.Builder dialog=host.dialog().setTitle(R.string.ocr_language)
            .setSingleChoiceItems(choices,selected[0],(d,i)->selected[0]=i)
            .setPositiveButton(R.string.ocr_start,(d,i)->apply(LANGUAGES[selected[0]]))
            .setNegativeButton(R.string.cancel,null);
        if(!language.isEmpty())dialog.setNeutralButton(R.string.ocr_disable,(d,i)->apply(""));
        dialog.show();
    }

    private synchronized void apply(String value){
        cancel();
        language=value;
        if(value.isEmpty()){
            preferences.edit().remove(key).apply();
            File directory=directory(key);
            worker.execute(()->{
                File[] files=directory.listFiles();
                if(files!=null)for(File file:files)file.delete();
                directory.delete();
            });
        }else preferences.edit().putString(key,value).apply();
        changed.accept(value);
    }

    private File directory(String hash){return new File(host.getCacheDir(),"ocr-v1/"+hash);}

    // Polling keeps slow local OCR off WebView's resource interception threads.
    synchronized JSONObject page(int index,String requested,String document)throws Exception{
        String lang=language,hash=key;
        if(index<0||hash.isEmpty()||lang.isEmpty()||!lang.equals(requested)||!Objects.equals(entry,document))
            throw new IOException();
        int request=generation;
        Future<String> job=jobs.get(index);
        if(job==null){
            if(jobs.size()>=4)jobs.values().removeIf(Future::isDone);
            if(jobs.size()>=4)return new JSONObject().put("pending",true);
            job=worker.submit(()->recognize(index,document,lang,hash,request));
            jobs.put(index,job);
        }
        if(!job.isDone())return new JSONObject().put("pending",true);
        jobs.remove(index);
        return new JSONObject().put("text",job.get());
    }

    private String recognize(int index,String document,String lang,String hash,int request)throws Exception{
        if(request!=generation)throw new InterruptedIOException();
        File dir=directory(hash);
        File cache=new File(dir,lang+"-"+index+".txt");
        if(cache.isFile()&&cache.length()<512000)return new String(Files.readAllBytes(cache.toPath()),StandardCharsets.UTF_8);
        if(!trusted(host))throw new SecurityException();
        File image=File.createTempFile("page-",".png",host.getCacheDir());
        String text;
        try{
            host.renderOcrPage(index,document,image);
            if(request!=generation)throw new InterruptedIOException();
            try(ParcelFileDescriptor file=ParcelFileDescriptor.open(image,ParcelFileDescriptor.MODE_READ_ONLY)){
                image.delete();
                Bundle args=new Bundle();
                args.putParcelable("page",file);
                Bundle result=host.getContentResolver().call(PROVIDER,"page-v1",lang,args);
                text=result==null?null:result.getString("text");
            }
        }finally{image.delete();}
        if(text==null||request!=generation)throw new IOException();
        if(dir.isDirectory()||dir.mkdirs()){
            android.util.AtomicFile saved=new android.util.AtomicFile(cache);
            FileOutputStream out=null;
            try{
                out=saved.startWrite();
                out.write(text.getBytes(StandardCharsets.UTF_8));
                saved.finishWrite(out);
            }catch(IOException full){saved.failWrite(out);}
        }
        return text;
    }

    private synchronized void cancel(){
        generation++;
        for(Future<String> job:jobs.values())job.cancel(true);
        jobs.clear();
    }

    void close(){
        cancel();
        worker.shutdownNow();
        main.removeCallbacksAndMessages(null);
        if(downloadDialog!=null)downloadDialog.dismiss();
    }

    private void message(int id){Toast.makeText(host,id,Toast.LENGTH_LONG).show();}

    private void offerDownload(){
        String abi=Build.SUPPORTED_ABIS[0];
        String size;
        switch(abi){
            case "arm64-v8a":size="6.8";break;
            case "armeabi-v7a":size="6.5";break;
            case "x86":case "x86_64":size="7.0";break;
            default:message(R.string.ocr_unsupported);return;
        }
        String name="tapex-ocr-1-"+abi+".apk";
        Uri uri=Uri.parse(SITE+name);
        DownloadManager manager=host.getSystemService(DownloadManager.class);
        long old=preferences.getLong("download",-1);
        if(manager!=null&&old!=-1&&progress(manager,old)>=0){watch(manager,old);return;}
        host.dialog().setTitle("Tapex OCR").setMessage(host.getString(R.string.ocr_install,size))
            .setPositiveButton(R.string.ocr_download,(d,i)->{
                try{
                    if(manager==null||Build.VERSION.SDK_INT<29)throw new IllegalStateException();
                    long id=manager.enqueue(new DownloadManager.Request(uri)
                        .setTitle(name).setMimeType("application/vnd.android.package-archive")
                        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,name)
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED));
                    preferences.edit().putLong("download",id).apply();
                    watch(manager,id);
                }catch(RuntimeException unavailable){
                    try{awaitingInstall=true;host.startActivity(new Intent(Intent.ACTION_VIEW,uri));}
                    catch(ActivityNotFoundException missing){message(R.string.ocr_download_error);}
                }
            }).setNegativeButton(R.string.cancel,null).show();
    }

    private int progress(DownloadManager manager,long id){
        try(Cursor row=manager.query(new DownloadManager.Query().setFilterById(id))){
            if(row==null||!row.moveToFirst())return -1;
            int state=row.getInt(row.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            if(state==DownloadManager.STATUS_FAILED)return -1;
            if(state==DownloadManager.STATUS_SUCCESSFUL)return 100;
            long total=row.getLong(row.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
            return total<=0?0:(int)Math.min(99,100L*row.getLong(row.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))/total);
        }catch(RuntimeException e){return -1;}
    }

    private void watch(DownloadManager manager,long id){
        awaitingInstall=true;
        AlertDialog dialog=host.dialog().setTitle("Tapex OCR").setMessage(host.getString(R.string.ocr_loading,0))
            .setNegativeButton(R.string.close,null).setPositiveButton(R.string.ocr_open_downloads,(d,i)->{
                try{host.startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS));}
                catch(ActivityNotFoundException e){message(R.string.ocr_downloaded);}
            }).show();
        downloadDialog=dialog;
        main.post(new Runnable(){
            public void run(){
                if(!dialog.isShowing())return;
                int value=progress(manager,id);
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(value==100);
                if(value<0){
                    preferences.edit().remove("download").apply();
                    dialog.setMessage(host.getString(R.string.ocr_download_error));
                }else if(value==100)dialog.setMessage(host.getString(R.string.ocr_downloaded));
                else{
                    dialog.setMessage(host.getString(R.string.ocr_loading,value));
                    main.postDelayed(this,600);
                }
            }
        });
    }

    void resume(){
        if(!awaitingInstall||!trusted(host))return;
        awaitingInstall=false;
        preferences.edit().remove("download").apply();
        if(downloadDialog!=null)downloadDialog.dismiss();
        options();
    }
}
