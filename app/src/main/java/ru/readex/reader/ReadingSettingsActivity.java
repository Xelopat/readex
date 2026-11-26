package ru.readex.reader;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class ReadingSettingsActivity extends Surface {
    private static final String OPTIONS="options";
    private static final int PICK_FONT=1,PICK_BACKGROUND=2;
    private JSONObject settings,defaults,catalog;
    private LinearLayout list,backgrounds;
    private TextView fontName;
    private final Map<String,Typeface> fontFaces=new HashMap<>();
    private boolean importing;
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
        try{
            settings=new JSONObject(saved==null?"{}":saved);
            defaults=new JSONObject(getIntent().getStringExtra("defaults"));
            catalog=new JSONObject(getIntent().getStringExtra("catalog"));
        }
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
        TextView backgroundTitle=text("Фон страницы",16,INK);
        backgroundTitle.setPadding(0,dp(10),0,dp(4));
        list.addView(backgroundTitle);
        backgrounds=new LinearLayout(this);
        backgrounds.setOrientation(LinearLayout.VERTICAL);
        list.addView(backgrounds,new LinearLayout.LayoutParams(-1,-2));
        renderBackgrounds();
        action("Загрузить фон…",()->pick(PICK_BACKGROUND));
        if(getIntent().getBooleanExtra("typography",false)){
            section("Текст");
            LinearLayout fontRow=choiceRow("Шрифт");
            fontName=text(fontLabel(),13,MUTED);
            fontRow.addView(fontName);
            fontRow.setOnClickListener(v->showFonts());
            action("Загрузить шрифт…",()->pick(PICK_FONT));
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
        guard.setChecked(settings.optBoolean("guard",false));
        guard.setOnCheckedChangeListener((v,checked)->update("guard",checked));
        list.addView(guard,new LinearLayout.LayoutParams(-1,-2));
        updateGuardVisibility();
        action("Вернуть системную яркость",()->{
            ReadingBrightness.useSystemBrightness(this);
            Toast.makeText(this,"Используется системная яркость",Toast.LENGTH_SHORT).show();
        });
        action("Восстановить по умолчанию",()->new AlertDialog.Builder(this)
            .setTitle("Восстановить настройки чтения?")
            .setMessage("Вернутся исходные параметры оформления, управления, яркости и ориентации. Загруженные шрифты, фоны и позиции чтения сохранятся.")
            .setNegativeButton("Отмена",null).setPositiveButton("Восстановить",(dialog,which)->restoreDefaults()).show());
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
                    WebResourceResponse media=ReadingMedia.response(ReadingSettingsActivity.this,request.getUrl().getPath());
                    if(media!=null)return media;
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
    private LinearLayout choiceRow(String label){
        LinearLayout row=new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0,dp(8),0,dp(8));
        row.setMinimumHeight(dp(52));
        row.addView(text(label,16,INK));
        list.addView(row,new LinearLayout.LayoutParams(-1,-2));
        return row;
    }
    private void choice(String label,String key,String[] captions,String[] values){
        LinearLayout row=choiceRow(label);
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
    }
    private void action(String title,Runnable run){
        Button button=new Button(this);
        button.setAllCaps(false);
        button.setText(title);
        button.setOnClickListener(v->run.run());
        list.addView(button,new LinearLayout.LayoutParams(-1,dp(48)));
    }

    private JSONArray entries(String key){return catalog.optJSONArray(key);}

    private void renderBackgrounds(){
        backgrounds.removeAllViews();
        List<ReadingMedia.Entry> imported=ReadingMedia.entries(this,ReadingMedia.BACKGROUND);
        JSONArray stock=entries("themes");
        LinearLayout row=null;
        for(int i=0;i<stock.length()+imported.size();i++){
            if(i%4==0){
                row=new LinearLayout(this);
                backgrounds.addView(row,new LinearLayout.LayoutParams(-1,-2));
            }
            if(i<stock.length()){
                JSONObject option=stock.optJSONObject(i);
                addBackground(row,option.optString("id"),option.optString("name"),Color.parseColor(option.optString("color")),false);
            }else{
                ReadingMedia.Entry option=imported.get(i-stock.length());
                addBackground(row,option.id,option.name,PAPER,true);
            }
        }
        int remainder=(stock.length()+imported.size())%4;
        if(row!=null&&remainder>0)
            for(int i=remainder;i<4;i++)row.addView(new View(this),new LinearLayout.LayoutParams(0,1,1));
    }

    private void addBackground(LinearLayout row,String id,String name,int color,boolean custom){
        boolean selected=id.equals(settings.optString("theme"));
        LinearLayout tile=new LinearLayout(this);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(3),dp(4),dp(3),dp(4));
        ImageView swatch=new ImageView(this);
        GradientDrawable border=new GradientDrawable();
        border.setColor(color);
        border.setCornerRadius(dp(7));
        border.setStroke(dp(selected?3:1),selected?GREEN:0xffa9a194);
        swatch.setBackground(border);
        if(custom){
            BitmapFactory.Options thumbnail=new BitmapFactory.Options();
            thumbnail.inSampleSize=8;
            swatch.setImageBitmap(BitmapFactory.decodeFile(ReadingMedia.file(this,ReadingMedia.BACKGROUND,id).getAbsolutePath(),thumbnail));
            swatch.setScaleType(ImageView.ScaleType.CENTER_CROP);
            swatch.setPadding(dp(3),dp(3),dp(3),dp(3));
            swatch.setClipToOutline(true);
        }
        tile.addView(swatch,new LinearLayout.LayoutParams(-1,dp(33)));
        TextView caption=text(name,11,selected?GREEN:INK);
        caption.setGravity(Gravity.CENTER);
        caption.setMaxLines(1);
        caption.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(caption,new LinearLayout.LayoutParams(-1,dp(20)));
        tile.setContentDescription(name);
        tile.setSelected(selected);
        tile.setOnClickListener(v->{update("theme",id);renderBackgrounds();});
        row.addView(tile,new LinearLayout.LayoutParams(0,-2,1));
    }

    private List<ReadingMedia.Entry> fonts(){
        List<ReadingMedia.Entry> available=new ArrayList<>();
        JSONArray stock=entries("fonts");
        for(int i=0;i<stock.length();i++){
            JSONObject row=stock.optJSONObject(i);
            available.add(new ReadingMedia.Entry(row.optString("id"),row.optString("name")));
        }
        available.addAll(ReadingMedia.entries(this,ReadingMedia.FONT));
        return available;
    }
    private String fontLabel(){
        List<ReadingMedia.Entry> available=fonts();
        for(ReadingMedia.Entry font:available)if(font.id.equals(settings.optString("face")))return font.name;
        return available.get(0).name;
    }
    private Typeface fontFace(String id){
        Typeface face=fontFaces.get(id);
        if(face!=null)return face;
        switch(id){
            case "sans": face=Typeface.SANS_SERIF; break;
            case "serif": face=Typeface.SERIF; break;
            case "mono": face=Typeface.MONOSPACE; break;
            default:
                try{
                    face=id.startsWith("custom-")?Typeface.createFromFile(ReadingMedia.file(this,ReadingMedia.FONT,id)):
                        Typeface.createFromAsset(getAssets(),"fonts/"+id+".ttf");
                }catch(RuntimeException e){face=Typeface.DEFAULT;}
        }
        fontFaces.put(id,face);
        return face;
    }
    private void showFonts(){
        List<ReadingMedia.Entry> available=fonts();
        String[] labels=new String[available.size()];
        int selected=0;
        for(int i=0;i<labels.length;i++){
            ReadingMedia.Entry font=available.get(i);
            labels[i]=font.name;
            if(font.id.equals(settings.optString("face")))selected=i;
        }
        ArrayAdapter<String> rows=new ArrayAdapter<String>(this,android.R.layout.select_dialog_singlechoice,labels){
            @Override public View getView(int position,View previous,android.view.ViewGroup parent){
                TextView label=(TextView)super.getView(position,previous,parent);
                label.setTypeface(fontFace(available.get(position).id));
                return label;
            }
        };
        new AlertDialog.Builder(this).setTitle("Шрифт").setSingleChoiceItems(rows,selected,(dialog,i)->{
            update("face",available.get(i).id);
            fontName.setText(available.get(i).name);
            dialog.dismiss();
        }).setNegativeButton("Отмена",null).show();
    }

    private void pick(int request){
        if(importing)return;
        Intent chooser=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(request==PICK_FONT?"*/*":"image/*");
        try{startActivityForResult(chooser,request);}
        catch(ActivityNotFoundException e){Toast.makeText(this,"Выбор файлов недоступен",Toast.LENGTH_SHORT).show();}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK||data==null||(request!=PICK_FONT&&request!=PICK_BACKGROUND))return;
        Uri uri=data.getData();
        if(uri==null)return;
        boolean isFont=request==PICK_FONT;
        importing=true;
        new Thread(()->{
            ReadingMedia.Entry entry;
            try{entry=ReadingMedia.importFile(getApplicationContext(),isFont?ReadingMedia.FONT:ReadingMedia.BACKGROUND,uri);}
            catch(IOException|SecurityException error){
                runOnUiThread(()->{
                    importing=false;
                    if(!isDestroyed())Toast.makeText(this,error.getMessage(),Toast.LENGTH_LONG).show();
                });
                return;
            }
            runOnUiThread(()->{
                importing=false;
                if(isDestroyed()||isFinishing())return;
                update(isFont?"face":"theme",entry.id);
                storeOptions(this,settings);
                if(isFont)fontName.setText(entry.name);
                else renderBackgrounds();
            });
        },"readex-media-import").start();
    }
    private void restoreDefaults(){
        try{settings=new JSONObject(defaults.toString());}
        catch(JSONException e){throw new IllegalStateException(e);}
        storeOptions(this,settings);
        ReadingBrightness.useSystemBrightness(this);
        ReaderActivity.resetOrientation(this);
        recreate();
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
