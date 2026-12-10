package ru.readex.reader;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.util.Log;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Locale;

public final class ReadAloudService extends Service {
    static final String START="start", APPEND="append", FINISH="finish", STOP="stop";
    static final String STATUS="ru.readex.reader.READ_ALOUD_STATUS";
    private static final String TOGGLE="toggle", CHANNEL="read-aloud", TAG="ReadexReadAloud";
    private static final int NOTIFICATION=22;
    private static String activeBook;

    static boolean reads(String book) { return activeBook!=null&&activeBook.equals(book); }

    private final Handler main=new Handler(Looper.getMainLooper());
    private final ArrayDeque<Speech> queue=new ArrayDeque<>();
    private final Runnable speechTimeout=()->fail(getString(R.string.tts_timeout));
    private final Runnable inputTimeout=()->fail(getString(R.string.prepare_speech_failed));
    private final BroadcastReceiver headphones=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            Log.i(TAG,"Audio output disconnected");
            pause();
        }
    };
    private MediaSession media;
    private AudioAttributes attributes;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private PowerManager.WakeLock wake;
    private TextToSpeech speech;
    private String session, title, utterance, language;
    private File synthesizing, ready, playingFile;
    private MediaPlayer player;
    private boolean prepared, playerStarted;
    private boolean initialized, initFailed, playing, inputEnded, inputFailed, focused, focusInterrupted, foreground;
    private int sequence, state=-1;

    private static final class Speech {
        final String text, language;
        Speech(String text,String language){ this.text=text;this.language=language; }
    }

    @Override public void onCreate(){
        super.onCreate();
        File[] stale=getCacheDir().listFiles((dir,name)->name.startsWith("read-aloud-")&&name.endsWith(".wav"));
        if(stale!=null)for(File file:stale)file.delete();
        audio=getSystemService(AudioManager.class);
        attributes=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
            .setWillPauseWhenDucked(true).setOnAudioFocusChangeListener(this::onAudioFocusChanged,main).build();
        wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Readex:ReadAloud");
        wake.setReferenceCounted(false);
        NotificationChannel channel=new NotificationChannel(CHANNEL,getString(R.string.reading_aloud),NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        media=new MediaSession(this,"ReadexReadAloud");
        media.setPlaybackToLocal(attributes);
        media.setCallback(new MediaSession.Callback(){
            @Override public void onPlay(){ play(); }
            @Override public void onPause(){ pause(); }
            @Override public void onStop(){ stopReading(); }
            @Override public void onCustomAction(String action,android.os.Bundle extras){
                if(STOP.equals(action))stopReading();
            }
        },main);
        IntentFilter filter=new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(headphones,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(headphones,filter);
        speech=new TextToSpeech(this,status->main.post(()->{
            if(speech==null)return;
            initialized=status==TextToSpeech.SUCCESS;
            initFailed=!initialized;
            if(initialized){
                speech.setAudioAttributes(attributes);
                speech.setOnUtteranceProgressListener(progress);
            }
            advance();
        }));
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId){
        String action=intent==null?null:intent.getAction();
        if(START.equals(action)){
            clearAudio();
            queue.clear();
            inputEnded=inputFailed=false;
            sequence=0;
            session=intent.getStringExtra("session");
            activeBook=intent.getStringExtra("book");
            title=intent.getStringExtra("title");
            state=-1;
            media.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST,getString(R.string.app_name)).build());
            media.setActive(true);
            playing=true;
            publish(PlaybackState.STATE_BUFFERING);
            broadcastStatus();
            advance();
        }else if(session==null){
            stopSelf(startId);
        }else if(intent!=null&&session.equals(intent.getStringExtra("session"))){
            if(APPEND.equals(action)){
                String locale=intent.getStringExtra("language");
                ArrayList<String> parts=intent.getStringArrayListExtra("parts");
                if(!inputEnded&&parts!=null)for(String part:parts)queue.addLast(new Speech(part,locale));
                advance();
            }else if(FINISH.equals(action)){
                inputEnded=true;
                inputFailed=intent.getBooleanExtra("error",false);
                advance();
            }else if(TOGGLE.equals(action)){
                if(playing&&!focusInterrupted)pause();else play();
            }else if(STOP.equals(action))stopReading();
        }else if(STOP.equals(action)&&reads(intent.getStringExtra("book")))stopReading();
        return START_NOT_STICKY;
    }

    private void advance(){
        if(session==null||!playing||focusInterrupted)return;
        // Keep the CPU awake through synthesis and player handoffs while the display is off.
        if(!wake.isHeld())wake.acquire(120_000);
        main.removeCallbacks(inputTimeout);
        if(initFailed){fail(getString(R.string.tts_unavailable));return;}
        if(player==null&&ready!=null){
            if(!openAudio())return;
        }
        if(prepared&&!playerStarted){
            if(!focused){
                focused=audio.requestAudioFocus(focus)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
                if(!focused){pause();return;}
            }
            wake.acquire(120_000);
            player.start();
            playerStarted=true;
            publish(PlaybackState.STATE_PLAYING);
        }
        if(initialized&&synthesizing==null&&ready==null&&!queue.isEmpty())synthesize(queue.removeFirst());
        if(session==null||player!=null)return;
        if(synthesizing!=null){publish(PlaybackState.STATE_BUFFERING);return;}
        if(inputEnded&&queue.isEmpty()){
            if(inputFailed)fail(getString(R.string.prepare_speech_failed));
            else if(sequence==0)fail(getString(R.string.no_text_to_read));
            else stopReading();
        }else{
            publish(PlaybackState.STATE_BUFFERING);
            main.postDelayed(inputTimeout,30_000);
        }
    }

    private boolean openAudio(){
        playingFile=ready;
        ready=null;
        MediaPlayer clip=new MediaPlayer();
        player=clip;
        clip.setAudioAttributes(attributes);
        clip.setOnPreparedListener(preparedClip->{
            if(preparedClip!=player)return;
            prepared=true;
            advance();
        });
        clip.setOnCompletionListener(completed->{
            if(completed!=player)return;
            closePlayer();
            advance();
        });
        clip.setOnErrorListener((failed,what,extra)->{
            if(failed==player)fail(getString(R.string.speech_playback_failed));
            return true;
        });
        try(FileInputStream input=new FileInputStream(playingFile)){
            clip.setDataSource(input.getFD());
            clip.prepareAsync();
            return true;
        }catch(IOException|IllegalStateException e){
            fail(getString(R.string.speech_playback_failed));
            return false;
        }
    }

    private void synthesize(Speech next){
        if(next.language!=null&&!next.language.isEmpty()&&!next.language.equals(language)){
            Locale locale=Locale.forLanguageTag(next.language);
            Voice preferred=speech.getDefaultVoice();
            int result=preferred!=null&&preferred.getLocale().getLanguage().equals(locale.getLanguage())
                ?speech.setVoice(preferred):speech.setLanguage(locale);
            if(result<TextToSpeech.LANG_AVAILABLE){fail(getString(R.string.book_voice_unavailable));return;}
            language=next.language;
        }else if((next.language==null||next.language.isEmpty())&&language!=null){
            Voice preferred=speech.getDefaultVoice();
            if(preferred!=null)speech.setVoice(preferred);
            language=null;
        }
        try{synthesizing=File.createTempFile("read-aloud-",".wav",getCacheDir());}
        catch(IOException e){fail(getString(R.string.prepare_speech_audio_failed));return;}
        utterance=session+":"+(++sequence);
        wake.acquire(120_000);
        main.postDelayed(speechTimeout,120_000);
        if(speech.synthesizeToFile(next.text,null,synthesizing,utterance)==TextToSpeech.ERROR)
            fail(getString(R.string.speak_text_failed));
    }

    private final UtteranceProgressListener progress=new UtteranceProgressListener(){
        @Override public void onStart(String id){}
        @Override public void onDone(String id){ main.post(()->{
            if(!id.equals(utterance))return;
            main.removeCallbacks(speechTimeout);
            utterance=null;
            ready=synthesizing;
            synthesizing=null;
            advance();
        }); }
        @Override public void onError(String id){ main.post(()->{
            if(id.equals(utterance))fail(getString(R.string.speak_text_failed));
        }); }
        @Override public void onError(String id,int code){ onError(id); }
    };

    private void play(){
        if(session==null||(playing&&!focusInterrupted))return;
        if(focusInterrupted)abandonFocus();
        playing=true;
        advance();
    }

    private void onAudioFocusChanged(int change){
        if(!focused||!playing)return;
        if(change==AudioManager.AUDIOFOCUS_GAIN){
            if(focusInterrupted){ focusInterrupted=false;advance(); }
        }else if(change==AudioManager.AUDIOFOCUS_LOSS){
            Log.i(TAG,"Audio focus lost");
            pause();
        }else if(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT||
                change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK){
            Log.i(TAG,"Audio focus interrupted");
            focusInterrupted=true;
            pausePlayer();
            publish(PlaybackState.STATE_PAUSED);
        }
    }

    private void pause(){
        if(session==null||!playing)return;
        playing=false;
        pausePlayer();
        abandonFocus();
        publish(PlaybackState.STATE_PAUSED);
    }

    private void pausePlayer(){
        if(playerStarted){ player.pause();playerStarted=false; }
        main.removeCallbacks(inputTimeout);
        releaseWake();
    }

    private void closePlayer(){
        prepared=playerStarted=false;
        if(player!=null){ player.release();player=null; }
        if(playingFile!=null){ playingFile.delete();playingFile=null; }
    }

    private void clearAudio(){
        main.removeCallbacks(speechTimeout);
        main.removeCallbacks(inputTimeout);
        utterance=null;
        if(initialized)speech.stop();
        closePlayer();
        if(synthesizing!=null){ synthesizing.delete();synthesizing=null; }
        if(ready!=null){ ready.delete();ready=null; }
        abandonFocus();
        releaseWake();
    }

    private void abandonFocus(){
        focusInterrupted=false;
        if(focused){ audio.abandonAudioFocusRequest(focus);focused=false; }
    }

    private void releaseWake(){ if(wake.isHeld())wake.release(); }

    private void publish(int next){
        if(state==next)return;
        state=next;
        boolean canPause=playing&&!focusInterrupted;
        long actions=PlaybackState.ACTION_STOP|PlaybackState.ACTION_PLAY_PAUSE|
            (canPause?PlaybackState.ACTION_PAUSE:PlaybackState.ACTION_PLAY);
        media.setPlaybackState(new PlaybackState.Builder().setActions(actions)
            .setState(state,PlaybackState.PLAYBACK_POSITION_UNKNOWN,state==PlaybackState.STATE_PLAYING?1f:0f)
            .addCustomAction(STOP,getString(R.string.stop),android.R.drawable.ic_menu_close_clear_cancel).build());
        int icon=canPause?android.R.drawable.ic_media_pause:android.R.drawable.ic_media_play;
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,LibraryHomeActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE);
        Notification notification=new Notification.Builder(this,CHANNEL).setSmallIcon(ru.readex.reader.R.drawable.book)
            .setContentTitle(title).setContentText(state==PlaybackState.STATE_BUFFERING?getString(R.string.preparing_text):getString(R.string.reading_aloud))
            .setContentIntent(open).setOngoing(canPause).setOnlyAlertOnce(true).setDeleteIntent(command(STOP))
            .addAction(new Notification.Action.Builder(icon,canPause?getString(R.string.pause):getString(R.string.resume),command(TOGGLE)).build())
            .addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,getString(R.string.stop),command(STOP)).build())
            .setStyle(new Notification.MediaStyle().setMediaSession(media.getSessionToken()).setShowActionsInCompactView(0,1))
            .build();
        if(!foreground){startForeground(NOTIFICATION,notification);foreground=true;}
        else getSystemService(NotificationManager.class).notify(NOTIFICATION,notification);
    }

    private PendingIntent command(String action){
        Intent intent=new Intent(this,ReadAloudService.class).setAction(action).putExtra("session",session);
        return PendingIntent.getService(this,0,intent,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void fail(String message){
        Log.w(TAG,message);
        Toast.makeText(this,message,Toast.LENGTH_SHORT).show();
        stopReading();
    }

    private void broadcastStatus(){ sendBroadcast(new Intent(STATUS).setPackage(getPackageName())); }

    private void stopReading(){
        clearAudio();
        session=null;
        activeBook=null;
        playing=false;
        queue.clear();
        media.setActive(false);
        if(foreground){ stopForeground(STOP_FOREGROUND_REMOVE);foreground=false; }
        broadcastStatus();
        stopSelf();
    }

    @Override public IBinder onBind(Intent intent){ return null; }

    @Override public void onDestroy(){
        if(session!=null)stopReading();
        main.removeCallbacksAndMessages(null);
        unregisterReceiver(headphones);
        if(speech!=null){ speech.shutdown();speech=null; }
        media.release();
        super.onDestroy();
    }
}
