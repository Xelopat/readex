package ru.readex.reader;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** One schedule per installation. Manual checks share the same writer and snapshot path. */
public final class AutoBackupJob extends JobService {
    private static final int ID=19410;
    private static final int READ=Intent.FLAG_GRANT_READ_URI_PERMISSION, WRITE=Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private static final ExecutorService writer=Executors.newSingleThreadExecutor();
    private static final Handler main=new Handler(Looper.getMainLooper());
    // Accessed only from the main thread.
    private static Run active;
    private Run scheduled;

    static SharedPreferences prefs(Context context){
        return context.getSharedPreferences("auto-backup",MODE_PRIVATE);
    }

    static Uri tree(Context context){
        String value=prefs(context).getString("tree",null);
        return value==null?null:Uri.parse(value);
    }

    private static void release(Context context,Uri folder){
        if(folder==null)return;
        boolean shared=new BookTreeSources(context).folders().containsKey(folder);
        try{context.getContentResolver().releasePersistableUriPermission(folder,shared?WRITE:READ|WRITE);}
        catch(SecurityException ignored){}
    }

    static boolean configure(Context context,Uri folder){
        if(active!=null)return false;
        Uri old=tree(context);
        JobScheduler scheduler=context.getSystemService(JobScheduler.class);
        try{
            if(folder==null)scheduler.cancel(ID);
            else{
                if(!DocumentsContract.isTreeUri(folder))return false;
                context.getContentResolver().takePersistableUriPermission(folder,READ|WRITE);
                JobInfo job=new JobInfo.Builder(ID,new ComponentName(context,AutoBackupJob.class))
                    .setPeriodic(TimeUnit.DAYS.toMillis(1)).setPersisted(true)
                    .setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true).build();
                if(scheduler.schedule(job)!=JobScheduler.RESULT_SUCCESS)throw new IllegalStateException();
            }
        }catch(RuntimeException unavailable){
            if(folder!=null&&!folder.equals(old))release(context,folder);
            return false;
        }
        prefs(context).edit().clear().putString("tree",folder==null?null:folder.toString()).apply();
        if(old!=null&&!old.equals(folder))release(context,old);
        if(folder!=null)check(context);
        return true;
    }

    static boolean running(){return active!=null;}

    static void check(Context context){
        Uri folder=tree(context);
        if(folder!=null&&active==null)new Run(context,folder,null).start();
    }

    @Override public boolean onStartJob(JobParameters params){
        Uri folder=tree(this);
        if(folder==null||active!=null)return false;
        scheduled=new Run(this,folder,()->{
            scheduled=null;
            jobFinished(params,false);
        });
        scheduled.start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters params){
        if(scheduled!=null&&active==scheduled){
            active=null;
            if(scheduled.work!=null)scheduled.work.cancel(true);
            scheduled=null;
            prefs(this).edit().putString("state","failed").apply();
        }
        return tree(this)!=null;
    }

    private static final class Run {
        final Context app;
        final Uri folder;
        final Runnable done;
        Future<?> work;

        Run(Context context,Uri folder,Runnable done){
            app=context.getApplicationContext();
            this.folder=folder;
            this.done=done;
        }

        void start(){
            active=this;
            prefs(app).edit().putString("state","checking").apply();
            try{
                ReadingBackup.transferSnapshot(app,json->{
                    if(active!=this)return;
                    work=writer.submit(()->{
                        try{
                            AutoBackupStore store=new AutoBackupStore(app,folder);
                            String label=store.label();
                            boolean saved=store.save(new JSONObject(json));
                            main.post(()->finish(saved?"saved":"unchanged",label));
                        }catch(Exception error){main.post(()->finish("failed",null));}
                    });
                });
            }catch(RuntimeException error){main.post(()->finish("failed",null));}
        }

        void finish(String state,String label){
            if(active!=this)return;
            active=null;
            SharedPreferences.Editor edit=prefs(app).edit().putString("state",state);
            if(label!=null)edit.putString("label",label);
            edit.apply();
            if(done!=null)done.run();
        }
    }
}
