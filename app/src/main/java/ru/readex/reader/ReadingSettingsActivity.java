package ru.readex.reader;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Bundle;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public final class ReadingSettingsActivity extends Surface {
    private static final String OPTIONS="options";
    private JSONObject settings;
    private LinearLayout list;
    private Switch guard;
    private WebView preview;
    private static final Set<String> PREVIEW_ASSETS=new HashSet<>(Arrays.asList("reading-preview.html","reading-preview.js",
        "reader-appearance.js","textures/paper.png","textures/linen.png","textures/night.png"));

    static String savedOptions(Context context){
        return context.getSharedPreferences("reading-options",Context.MODE_PRIVATE).getString(OPTIONS,"");
    }
    static void storeOptions(Context context,JSONObject options){
        context.getSharedPreferences("reading-options",Context.MODE_PRIVATE).edit().putString(OPTIONS,options.toString()).apply();
    }

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        String saved=state==null?getIntent().getStringExtra(OPTIONS):state.getString(OPTIONS);
        try{settings=new JSONObject(saved==null?"{}":saved);}
        catch(JSONException e){finish();return;}

        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout toolbar=new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(toolbar,new LinearLayout.LayoutParams(-1,dp(56)));
        TextView back=text("‹",32,INK);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription("Назад к книге");
        back.setOnClickListener(v->finish());
        toolbar.addView(back,new LinearLayout.LayoutParams(dp(52),-1));
        TextView title=text("Настройки чтения",21,INK);
        title.setTypeface(null,Typeface.BOLD);
        toolbar.addView(title);
        addPreview(root);

        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        list=new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(18),0,dp(18),dp(20));
        scroll.addView(list);

        section("Страница");
        if(getIntent().getBooleanExtra("flow",false))
            choice("Режим","flow",new String[]{"Страницы","Прокрутка"},new String[]{"pages","scroll"});
        choice("Фон страницы","theme",new String[]{"Тёплая бумага","Светлое полотно","Чистый белый","Ночной графит"},
            new String[]{"paper","linen","white","night"});
        if(getIntent().getBooleanExtra("typography",false)){
            section("Текст");
            choice("Шрифт","face",new String[]{"Без засечек","С засечками","Моноширинный"},new String[]{"sans","serif","mono"});
            slider("Размер текста","font",14,40,1," px");
            slider("Межстрочный интервал","leading",24,40,20,"");
            slider("Отступ первой строки","indent",0,40,20," em");
            choice("Выравнивание","align",new String[]{"По ширине","По началу строки"},new String[]{"justify","start"});
            slider("Поля по бокам","inline",0,36,1," px");
            slider("Поля сверху и снизу","block",0,32,1," px");
        }
        section("Управление");
        guard=new Switch(this);
        guard.setText("Защита от резкого свайпа");
        guard.setTextColor(INK);
        guard.setMinHeight(dp(48));
        guard.setChecked(settings.optBoolean("guard",true));
        guard.setOnCheckedChangeListener((v,checked)->update("guard",checked));
        list.addView(guard,new LinearLayout.LayoutParams(-1,-2));
        updateGuardVisibility();
        Button system=new Button(this);
        system.setAllCaps(false);
        system.setText("Вернуть системную яркость");
        system.setOnClickListener(v->{
            ReadingBrightness.useSystemBrightness(this);
            Toast.makeText(this,"Используется системная яркость",Toast.LENGTH_SHORT).show();
        });
        list.addView(system,new LinearLayout.LayoutParams(-1,dp(48)));
        mount(root);
    }
    private void addPreview(LinearLayout root){
        TextView label=text("Предпросмотр",13,GREEN);
        label.setTypeface(null,Typeface.BOLD);
        label.setPadding(dp(18),dp(3),dp(18),dp(5));
        root.addView(label);
        preview=new WebView(this);
        preview.setContentDescription("Предпросмотр текста");
        preview.getSettings().setJavaScriptEnabled(true);
        preview.getSettings().setAllowFileAccess(false);
        preview.getSettings().setAllowContentAccess(false);
        preview.getSettings().setTextZoom(100);
        preview.setBackgroundColor(PAPER);
        preview.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView web,WebResourceRequest request){return true;}
            @Override public void onPageFinished(WebView web,String url){updatePreview();}
            @Override public WebResourceResponse shouldInterceptRequest(WebView web,WebResourceRequest request){
                String url=request.getUrl().toString(),prefix=ReaderActivity.ROOT+"/";
                if("GET".equals(request.getMethod())&&url.startsWith(prefix)){
                    String asset=url.substring(prefix.length());
                    if(PREVIEW_ASSETS.contains(asset)){
                        String mime=asset.endsWith(".png")?"image/png":asset.endsWith(".js")?"application/javascript":"text/html";
                        try{return new WebResourceResponse(mime,mime.equals("image/png")?null:"UTF-8",getAssets().open(asset));}
                        catch(IOException ignored){}
                    }
                }
                return new WebResourceResponse("text/plain","UTF-8",new ByteArrayInputStream(new byte[0]));
            }
        });
        LinearLayout.LayoutParams panel=new LinearLayout.LayoutParams(-1,dp(137));
        panel.setMargins(dp(18),0,dp(18),dp(6));
        root.addView(preview,panel);
        preview.loadUrl(ReaderActivity.ROOT+"/reading-preview.html");
    }
    private void updatePreview(){
        if(preview!=null)preview.evaluateJavascript(
            "globalThis.applyReadingPreview?.(JSON.parse("+JSONObject.quote(settings.toString())+"))",null);
    }

    private TextView text(String value,int size,int color){
        TextView label=new TextView(this);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(color);
        return label;
    }
    private void section(String name){
        TextView label=text(name,13,GREEN);
        label.setTypeface(null,Typeface.BOLD);
        label.setPadding(0,dp(18),0,dp(5));
        list.addView(label);
    }
    private void choice(String label,String key,String[] captions,String[] values){
        LinearLayout row=new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0,dp(8),0,dp(8));
        row.setMinimumHeight(dp(52));
        row.addView(text(label,16,INK));
        TextView value=text(captions[indexOf(values,settings.optString(key))],13,MUTED);
        row.addView(value);
        row.setOnClickListener(v->{
            new AlertDialog.Builder(this).setTitle(label)
                .setSingleChoiceItems(captions,indexOf(values,settings.optString(key)),(dialog,which)->{
                    update(key,values[which]);
                    value.setText(captions[which]);
                    if("flow".equals(key))updateGuardVisibility();
                    dialog.dismiss();
                }).show();
        });
        list.addView(row,new LinearLayout.LayoutParams(-1,-2));
    }
    private static int indexOf(String[] values,String target){
        for(int i=0;i<values.length;i++)if(values[i].equals(target))return i;
        return 0;
    }
    private void slider(String label,String key,int min,int max,int scale,String suffix){
        LinearLayout heading=new LinearLayout(this);
        heading.setPadding(0,dp(8),0,0);
        heading.addView(text(label,16,INK),new LinearLayout.LayoutParams(0,-2,1));
        SeekBar bar=new SeekBar(this);
        bar.setContentDescription(label);
        bar.setMin(min);
        bar.setMax(max);
        bar.setProgress((int)Math.round(settings.optDouble(key,(double)min/scale)*scale));
        TextView value=text(valueLabel(bar.getProgress(),scale,suffix),13,MUTED);
        heading.addView(value);
        list.addView(heading);
        list.addView(bar,new LinearLayout.LayoutParams(-1,dp(38)));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar view,int progress,boolean fromUser){
                value.setText(valueLabel(progress,scale,suffix));
                if(fromUser)update(key,(double)progress/scale);
            }
            public void onStartTrackingTouch(SeekBar view){}
            public void onStopTrackingTouch(SeekBar view){}
        });
    }
    private static String valueLabel(int progress,int scale,String suffix){
        if(progress%scale==0)return progress/scale+suffix;
        return String.format(Locale.getDefault(),"%.2f%s",(double)progress/scale,suffix);
    }
    private void updateGuardVisibility(){
        guard.setVisibility(getIntent().getBooleanExtra("flow",false)&&"scroll".equals(settings.optString("flow"))?View.VISIBLE:View.GONE);
    }
    private void update(String key,Object value){
        try{settings.put(key,value);}
        catch(JSONException e){throw new IllegalArgumentException(e);}
        updatePreview();
    }
    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);
        if(settings!=null)state.putString(OPTIONS,settings.toString());
    }
    @Override protected void onPause(){
        if(settings!=null)storeOptions(this,settings);
        super.onPause();
    }
    @Override protected void onDestroy(){
        if(preview!=null){preview.destroy();preview=null;}
        super.onDestroy();
    }
}
