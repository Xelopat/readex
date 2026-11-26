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
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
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
    private LinearLayout list;
    private TextView fontName,dayBackground,nightBackground;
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
        dayBackground=backgroundRow(false);
        nightBackground=backgroundRow(true);
        TextView nightHint=text("Тёмный фон применяется в ночном режиме. Переключатель есть здесь и в меню книги.",12,MUTED);
        list.addView(nightHint);
        Switch night=new Switch(this);
        night.setText("Ночной режим");
        night.setTextColor(INK);
        night.setMinHeight(dp(48));
        night.setChecked(darkTheme(settings.optString("theme")));
        night.setOnCheckedChangeListener((v,checked)->update("theme",settings.optString(themeKey(checked))));
        list.addView(night,new LinearLayout.LayoutParams(-1,-2));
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
        choice("Клавиши громкости","volumeKeys",
            new String[]{"Системная громкость","Громче — вперёд","Тише — вперёд"},
            new String[]{"system","up-next","down-next"});
        choice("Зоны касания в режиме страниц","tapZones",
            new String[]{"Обычные","Для левой руки","Для правой руки"},
            new String[]{"standard","left","right"});
        Switch stayAwake=new Switch(this);
        stayAwake.setText("Не гасить экран во время чтения");
        stayAwake.setTextColor(INK);
        stayAwake.setMinHeight(dp(48));
        stayAwake.setChecked(settings.optBoolean("keepScreenOn"));
        stayAwake.setOnCheckedChangeListener((v,checked)->update("keepScreenOn",checked));
        list.addView(stayAwake,new LinearLayout.LayoutParams(-1,-2));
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

    private static final class Background {
        final String id,name;
        final Integer color;
        Background(String id,String name,Integer color){this.id=id;this.name=name;this.color=color;}
    }
    private static String themeKey(boolean dark){return dark?"nightTheme":"dayTheme";}
    private boolean darkTheme(String id){
        if(id.startsWith("custom-dark-"))return true;
        JSONArray themes=entries("themes");
        for(int i=0;i<themes.length();i++){
            JSONObject theme=themes.optJSONObject(i);
            if(id.equals(theme.optString("id")))return theme.optBoolean("dark");
        }
        return false;
    }
    private List<Background> backgrounds(boolean dark){
        List<Background> result=new ArrayList<>();
        JSONArray stock=entries("themes");
        for(int i=0;i<stock.length();i++){
            JSONObject option=stock.optJSONObject(i);
            if(option.optBoolean("dark")==dark)result.add(new Background(option.optString("id"),option.optString("name"),
                Color.parseColor(option.optString("color"))));
        }
        for(ReadingMedia.Entry custom:ReadingMedia.entries(this,ReadingMedia.BACKGROUND))
            if(custom.id.startsWith("custom-dark-")==dark)result.add(new Background(custom.id,custom.name,null));
        return result;
    }
    private TextView backgroundRow(boolean dark){
        String title=dark?"Тёмный фон":"Светлый фон";
        LinearLayout row=choiceRow(title);
        TextView label=text("",13,MUTED);
        List<Background> available=backgrounds(dark);
        int index=backgroundIndex(available,dark);
        label.setText(available.get(index).name);
        row.addView(label);
        row.setOnClickListener(v->showBackgrounds(title,dark));
        return label;
    }
    private int backgroundIndex(List<Background> available,boolean dark){
        String target=settings.optString(themeKey(dark),defaults.optString(themeKey(dark)));
        for(int i=0;i<available.size();i++)if(available.get(i).id.equals(target))return i;
        return 0;
    }
    private void showBackgrounds(String title,boolean dark){
        List<Background> available=backgrounds(dark);
        String[] names=available.stream().map(item->item.name).toArray(String[]::new);
        ArrayAdapter<String> rows=new ArrayAdapter<String>(this,android.R.layout.select_dialog_singlechoice,names){
            @Override public View getView(int position,View previous,ViewGroup parent){
                TextView label=(TextView)super.getView(position,previous,parent);
                Background option=available.get(position);
                android.graphics.drawable.Drawable swatch;
                if(option.color!=null){
                    GradientDrawable color=new GradientDrawable();
                    color.setColor(option.color);
                    color.setCornerRadius(dp(5));
                    color.setStroke(dp(1),0xffa9a194);
                    swatch=color;
                }else{
                    BitmapFactory.Options thumbnail=new BitmapFactory.Options();
                    thumbnail.inSampleSize=16;
                    android.graphics.Bitmap bitmap=BitmapFactory.decodeFile(
                        ReadingMedia.file(ReadingSettingsActivity.this,ReadingMedia.BACKGROUND,option.id).getAbsolutePath(),thumbnail);
                    swatch=bitmap==null?new android.graphics.drawable.ColorDrawable(PAPER):
                        new android.graphics.drawable.BitmapDrawable(getResources(),bitmap);
                }
                swatch.setBounds(0,0,dp(24),dp(24));
                label.setCompoundDrawablePadding(dp(10));
                label.setCompoundDrawablesRelative(swatch,null,null,null);
                return label;
            }
        };
        new AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(rows,backgroundIndex(available,dark),(dialog,i)->{
            Background option=available.get(i);
            selectBackground(option.id,option.name,dark);
            dialog.dismiss();
        }).setNegativeButton("Отмена",null).show();
    }
    private void selectBackground(String id,String name,boolean dark){
        update(themeKey(dark),id);
        if(darkTheme(settings.optString("theme"))==dark)update("theme",id);
        (dark?nightBackground:dayBackground).setText(name);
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
        List<ReadingMedia.Entry> available=new ArrayList<>();
        JSONArray stock=entries("fonts");
        String[] groups={"serif","sans","mono"},titles={"С засечками","Без засечек","Моноширинные"};
        for(int group=0;group<groups.length;group++){
            available.add(new ReadingMedia.Entry("",titles[group]));
            for(int i=0;i<stock.length();i++){
                JSONObject row=stock.optJSONObject(i);
                if(groups[group].equals(row.optString("group")))available.add(new ReadingMedia.Entry(row.optString("id"),row.optString("name")));
            }
        }
        List<ReadingMedia.Entry> imported=ReadingMedia.entries(this,ReadingMedia.FONT);
        if(!imported.isEmpty()){
            available.add(new ReadingMedia.Entry("","Загруженные"));
            available.addAll(imported);
        }
        String[] labels=new String[available.size()];
        int selected=-1;
        for(int i=0;i<labels.length;i++){
            ReadingMedia.Entry font=available.get(i);
            labels[i]=font.name;
            if(font.id.equals(settings.optString("face")))selected=i;
        }
        ArrayAdapter<String> rows=new ArrayAdapter<String>(this,android.R.layout.select_dialog_singlechoice,labels){
            @Override public boolean areAllItemsEnabled(){return false;}
            @Override public boolean isEnabled(int position){return !available.get(position).id.isEmpty();}
            @Override public int getViewTypeCount(){return 2;}
            @Override public int getItemViewType(int position){return isEnabled(position)?0:1;}
            @Override public View getView(int position,View previous,android.view.ViewGroup parent){
                if(!isEnabled(position)){
                    TextView heading=text(labels[position],13,GREEN);
                    heading.setTypeface(null,Typeface.BOLD);
                    heading.setPadding(dp(24),dp(14),dp(16),dp(5));
                    return heading;
                }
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
            .setType(request==PICK_BACKGROUND?"image/*":"*/*");
        try{startActivityForResult(chooser,request);}
        catch(ActivityNotFoundException e){Toast.makeText(this,"Выбор файлов недоступен",Toast.LENGTH_SHORT).show();}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK||data==null)return;
        Uri uri=data.getData();
        if(uri==null)return;
        if(request!=PICK_FONT&&request!=PICK_BACKGROUND)return;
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
                if(isFont){update("face",entry.id);fontName.setText(entry.name);}
                else selectBackground(entry.id,entry.name,entry.id.startsWith("custom-dark-"));
                storeOptions(this,settings);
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
