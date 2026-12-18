package ru.readex.reader;

import android.app.PendingIntent;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.Scope;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.function.BooleanSupplier;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** All entry points and transitions run on main. Network and Keystore work never do. */
final class CloudSync {
    static final String GOOGLE="google", YANDEX="yandex";
    static final String TYPE="type", LAST="success", AUTO="auto", ERROR="error", COUNT="books";
    private static final String ALIAS="tapex.webdav.v1";
    private static final String SCOPE="https://www.googleapis.com/auth/drive.appdata";
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final ExecutorService IO=Executors.newSingleThreadExecutor();
    private static boolean running;
    private static long lastAttempt;
    private static boolean read;

    interface Listener {
        void finished(int error);
        void authorize(PendingIntent intent);
        void conflict(JSONArray conflicts,java.util.function.Consumer<String> resolve);
    }

    static SharedPreferences prefs(Context c){
        return c.getSharedPreferences("cloud-sync",Context.MODE_PRIVATE);
    }
    static void bookClosed(){read=true;}
    static void onLibrary(Context context,BooleanSupplier visible){
        SharedPreferences p=prefs(context);
        if(!p.contains(TYPE)||!p.getBoolean(AUTO,true))return;
        Context app=context.getApplicationContext();
        MAIN.postDelayed(()->{
            if(!visible.getAsBoolean()||running||!p.contains(TYPE)||!p.getBoolean(AUTO,true))return;
            if(!read&&android.os.SystemClock.elapsedRealtime()-lastAttempt<60000&&lastAttempt!=0)return;
            read=false;
            start(app,null,null,null,visible,null);
        },600);
    }
    static boolean active(){return running;}

    static void disconnect(Context context,java.util.function.Consumer<Boolean> done){
        if(running){done.accept(false);return;}
        running=true;
        Context app=context.getApplicationContext();
        ReadingBackup.synchronize(app,"",new JSONArray(),"",()->true,result->{
            if(result==null){running=false;done.accept(false);return;}
            prefs(app).edit().clear().apply();
            IO.execute(()->{
                try{store().deleteEntry(ALIAS);}catch(Exception ignored){}
                MAIN.post(()->{running=false;done.accept(true);});
            });
        });
    }

    static void start(Context c,String type,String login,String password,
                      BooleanSupplier visible,Listener listener){
        if(running){
            if(listener!=null)listener.finished(R.string.sync_running);
            return;
        }
        SharedPreferences p=prefs(c);
        String provider=p.getString(TYPE,type);
        if(provider==null)return;
        running=true;
        lastAttempt=android.os.SystemClock.elapsedRealtime();
        CloudSync sync=new CloudSync(c,provider,visible,listener);
        if(GOOGLE.equals(provider))sync.google();
        else sync.yandex(login,password);
    }

    private final Context app;
    private final SharedPreferences p;
    private final String provider,device;
    private final BooleanSupplier visible;
    private final Listener listener;
    private CloudSync(Context context,String provider,BooleanSupplier visible,Listener listener){
        this.app=context.getApplicationContext();
        this.p=prefs(app);
        this.provider=provider;
        this.visible=visible;
        this.listener=listener;
        device=p.getString("device",UUID.randomUUID().toString().replace("-",""));
    }
    static void googleResult(Context c,android.content.Intent data,BooleanSupplier visible,Listener listener){
        if(running){listener.finished(R.string.sync_running);return;}
        running=true;
        CloudSync sync=new CloudSync(c,GOOGLE,visible,listener);
        try{
            sync.authorized(Identity.getAuthorizationClient(c).getAuthorizationResultFromIntent(data).getAccessToken());
        }catch(Exception e){sync.finish(R.string.sync_google_denied);}
    }
    private void authorized(String token){
        if(token==null||token.isEmpty()){finish(R.string.sync_google_denied);return;}
        IO.execute(()->fetch(CloudFiles.google(token,device),null));
    }
    private void google(){
        AuthorizationRequest request=AuthorizationRequest.builder()
            .setRequestedScopes(Collections.singletonList(new Scope(SCOPE))).build();
        Identity.getAuthorizationClient(app).authorize(request)
            .addOnSuccessListener(result->{
                if(result.hasResolution()){
                    if(listener!=null&&visible.getAsBoolean()&&result.getPendingIntent()!=null){
                        running=false;
                        listener.authorize(result.getPendingIntent());
                    }else finish(R.string.sync_google_denied);
                    return;
                }
                authorized(result.getAccessToken());
            }).addOnFailureListener(error->finish(R.string.sync_google_setup));
    }

    private static KeyStore store() throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        return ks;
    }
    static String protect(String login,String password) throws Exception {
        KeyGenerator g=KeyGenerator.getInstance("AES","AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,g.generateKey());
        byte[] raw=new JSONArray().put(login).put(password).toString().getBytes(StandardCharsets.UTF_8);
        return Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP)+"."+
            Base64.encodeToString(cipher.doFinal(raw),Base64.NO_WRAP);
    }
    static JSONArray unlock(String saved) throws Exception {
        String[] parts=saved.split("\\.");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,(SecretKey)store().getKey(ALIAS,null),
            new GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)));
        return new JSONArray(new String(cipher.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),StandardCharsets.UTF_8));
    }
    private void yandex(String login,String password){
        IO.execute(()->{
            try{
                if(p.contains(TYPE)){
                    JSONArray pair=unlock(p.getString("auth",""));
                    fetch(CloudFiles.yandex(pair.getString(0),pair.getString(1),device),null);
                }else fetch(CloudFiles.yandex(login,password,device),protect(login,password));
            }catch(Exception e){MAIN.post(()->finish(R.string.sync_key));}
        });
    }
    private void fetch(CloudFiles files,String protectedAuth){
        try{
            JSONArray docs=files.fetch(p.getString("account",null));
            MAIN.post(()->{
                if(!visible.getAsBoolean()){finish(R.string.sync_paused);return;}
                if(!p.contains(TYPE))p.edit().putString(TYPE,provider).putString("device",device)
                    .putString("account",files.account()).putString("auth",protectedAuth).apply();
                merge(files,docs,"");
            });
        }catch(Exception e){fail(e);}
    }

    private void merge(CloudFiles files,JSONArray docs,String answers){
        ReadingBackup.synchronize(app,device,docs,answers,visible,result->{
            if(result==null){finish(visible.getAsBoolean()?R.string.sync_invalid:R.string.sync_paused);return;}
            JSONArray conflicts=result.optJSONArray("conflicts");
            if(conflicts!=null){
                finish(R.string.sync_conflict);
                if(listener!=null)listener.conflict(conflicts,decisions->{
                    if(running||!visible.getAsBoolean()||!device.equals(p.getString("device",null)))return;
                    running=true;
                    merge(files,docs,decisions);
                });
                return;
            }
            JSONObject progress=result.optJSONObject("progress");
            JSONObject document=result.optJSONObject("upload");
            IO.execute(()->{
                try{
                    if(progress!=null&&progress.length()>0){
                        ReadingStatus status=new ReadingStatus(app);
                        for(Book book:LibraryTransfer.library(app).values()){
                            int percent=progress.optInt(book.readerId(),-1);
                            if(percent>=0)status.saveProgress(book.identity,percent);
                        }
                        ContinueWidget.refresh(app);
                    }
                    if(document!=null)files.upload(document);
                    MAIN.post(()->{
                        p.edit().putLong(LAST,System.currentTimeMillis()).putInt(COUNT,result.optInt("count")).apply();
                        finish(0);
                    });
                }catch(Exception e){fail(e);}
            });
        });
    }
    private void fail(Exception e){
        int error=e instanceof CloudFiles.Problem?((CloudFiles.Problem)e).label:
            e instanceof java.io.IOException?R.string.sync_network:R.string.sync_invalid;
        MAIN.post(()->finish(error));
    }
    private void finish(int error){
        running=false;
        if(p.contains(TYPE)&&error!=R.string.sync_paused)
            p.edit().putString(ERROR,error==0?null:app.getResources().getResourceEntryName(error)).apply();
        if(listener!=null)listener.finished(error);
    }
}
