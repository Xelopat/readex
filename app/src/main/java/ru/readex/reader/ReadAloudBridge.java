package ru.readex.reader;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.webkit.WebMessage;
import android.webkit.WebMessagePort;
import android.webkit.WebView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.UUID;

final class ReadAloudBridge {
    private final ReaderActivity host;
    private final WebView web;
    private final String book, title;
    private WebMessagePort port;
    private String session;
    private final BroadcastReceiver status=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            if(!ReadAloudService.reads(book))closePort();
            refresh();
        }
    };

    ReadAloudBridge(ReaderActivity host,WebView web,String book,String title){
        this.host=host;this.web=web;this.book=book;this.title=title;
        IntentFilter filter=new IntentFilter(ReadAloudService.STATUS);
        if(Build.VERSION.SDK_INT>=33)host.registerReceiver(status,filter,Context.RECEIVER_NOT_EXPORTED);
        else host.registerReceiver(status,filter);
    }

    void refresh(){
        web.evaluateJavascript("globalThis.setReadAloudActive?.("+ReadAloudService.reads(book)+")",null);
    }

    void toggle(){
        if(ReadAloudService.reads(book)||port!=null){
            submit(command(ReadAloudService.STOP));
            closePort();
            return;
        }
        session=UUID.randomUUID().toString();
        try{
            host.startForegroundService(command(ReadAloudService.START).putExtra("title",title));
            WebMessagePort[] channel=web.createWebMessageChannel();
            port=channel[0];
            port.setWebMessageCallback(new WebMessagePort.WebMessageCallback(){
                @Override public void onMessage(WebMessagePort source,WebMessage message){
                    if(source==port)receive(message.getData());
                }
            });
            web.postWebMessage(new WebMessage("readex-start-tts",new WebMessagePort[]{channel[1]}),Uri.parse(ReaderActivity.ROOT));
        }catch(IllegalArgumentException|IllegalStateException|SecurityException e){
            submit(command(ReadAloudService.STOP));
            closePort();
            Toast.makeText(host,host.getString(R.string.start_read_aloud_failed),Toast.LENGTH_SHORT).show();
        }
    }

    private void receive(String data){
        try{
            if(data==null||data.length()>40_000)throw new JSONException("Invalid speech batch");
            JSONObject message=new JSONObject(data);
            if(message.optBoolean("done")){
                finish(message.optBoolean("error"));
                return;
            }
            JSONArray parts=message.getJSONArray("parts");
            if(parts.length()>12)throw new JSONException("Too many utterances");
            ArrayList<String> text=new ArrayList<>(parts.length());
            for(int i=0;i<parts.length();i++){
                String part=parts.getString(i);
                if(part.length()>500)throw new JSONException("Utterance too long");
                if(!part.trim().isEmpty())text.add(part);
            }
            String language=message.optString("language");
            if(!text.isEmpty())submit(command(ReadAloudService.APPEND).putExtra("language",language)
                .putStringArrayListExtra("parts",text));
        }catch(JSONException e){finish(true);}
    }

    private Intent command(String action){
        return new Intent(host,ReadAloudService.class).setAction(action).putExtra("session",session).putExtra("book",book);
    }

    private void submit(Intent intent){
        try{host.startService(intent);}catch(IllegalStateException|SecurityException ignored){
            // The foreground session may have ended before the WebView sent its last batch.
        }
    }

    private void finish(boolean error){
        submit(command(ReadAloudService.FINISH).putExtra("error",error));
        closePort();
    }

    private void closePort(){
        if(port==null)return;
        try{port.postMessage(new WebMessage("cancel"));}catch(IllegalStateException ignored){}
        port.close();
        port=null;
        session=null;
    }

    void close(){
        host.unregisterReceiver(status);
        if(port!=null)finish(true);
    }
}
