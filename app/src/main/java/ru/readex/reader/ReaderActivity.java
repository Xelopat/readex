package ru.readex.reader;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.*;
import android.view.ActionMode;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.MotionEvent;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.*;
import android.widget.FrameLayout;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class ReaderActivity extends Surface {
    static final String NEXT_VOLUME_ID="next-volume-id",NEXT_VOLUME_TITLE="next-volume-title";
    static final int NEXT_VOLUME_RESULT=RESULT_FIRST_USER;
    private static final String HOST="appassets.androidplatform.net";
    static final String ROOT="https://"+HOST;
    private Book book;
    private WebView web;
    private PdfRenderer pdf;
    private File pdfCopy, chmCopy;
    private String pdfEntry;
    private long chm;
    private boolean closed;
    private boolean dialogOpen;
    private boolean openingSettings;
    private ReadingBrightness brightness;
    private ReadingStatus readingStatus;
    private ReadingPageTurn pageTurn;
    private static final int PANEL_COLOR=0xff20272e;
    private static final int BOOKMARK_SELECTION_ACTION=0x52444558;
    private int pageTone=PAPER,coverColor=PANEL_COLOR,statusInset;
    private boolean menuExpanded,readerLaunched,readerReady,leaving;
    private String volumeKeyMode="system";
    private final Set<Integer> handledVolumeKeys=new HashSet<>();
    private ActionMode readingSelection;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Intent intent=getIntent();
        book=new Book(intent.getStringExtra("name"),intent.getStringExtra("location"),"","",
            intent.getLongExtra("modified",-1),intent.getLongExtra("size",-1));
        readingStatus=new ReadingStatus(this);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        FrameLayout root=new FrameLayout(this); mount(root,false);
        web=new WebView(this){
            @Override public ActionMode startActionMode(ActionMode.Callback callback,int type){
                HitTestResult hit=getHitTestResult();
                boolean readerSelection=type==ActionMode.TYPE_FLOATING&&(hit==null||hit.getType()!=HitTestResult.EDIT_TEXT_TYPE);
                return super.startActionMode(readerSelection?withBookmarkAction(callback):callback,type);
            }
        };
        web.setBackgroundColor(PAPER);root.addView(web);
        brightness=new ReadingBrightness(this,root,web);
        pageTurn=new ReadingPageTurn(this,root,web);
        loadCoverColor();
        String orientation=savedOrientation();
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::backFromReader);
        WebSettings cfg=web.getSettings();cfg.setJavaScriptEnabled(true);cfg.setDomStorageEnabled(true);
        cfg.setTextZoom(100);
        cfg.setAllowContentAccess(false);cfg.setAllowFileAccess(false);cfg.setSupportMultipleWindows(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r) {
                Uri uri=r.getUrl();
                if(r.isForMainFrame() && "https".equals(uri.getScheme()) && HOST.equals(uri.getHost())){
                    if("/reader-ready".equals(uri.getPath()))readerReady=true;
                    if("/back".equals(uri.getPath()))exitToLibrary();
                    if("/reader-read".equals(uri.getPath())&&r.hasGesture()){
                        dialogOpen=false;
                        readingStatus.setRead(Collections.singleton(book.identity),"1".equals(uri.getQueryParameter("read")));
                    }
                    if("/reader-next-volume".equals(uri.getPath())&&r.hasGesture()){
                        String next=getIntent().getStringExtra(NEXT_VOLUME_ID);
                        if(next!=null){
                            if("1".equals(uri.getQueryParameter("finished")))readingStatus.setRead(Collections.singleton(book.identity),true);
                            leaveReader(next);
                        }
                    }
                    if("/reader-bars".equals(uri.getPath())){
                        String paper=uri.getQueryParameter("paper");
                        if(paper!=null&&paper.matches("#[0-9a-f]{6}"))pageTone=Color.parseColor(paper);
                        menuExpanded="1".equals(uri.getQueryParameter("menu"));
                        paintStatusIcons();
                        if("1".equals(uri.getQueryParameter("save"))&&r.hasGesture())saveReadingOptions();
                    }
                    if("/reader-overlay".equals(uri.getPath()))dialogOpen="1".equals(uri.getQueryParameter("open"));
                    if("/reader-settings".equals(uri.getPath())&&r.hasGesture()){
                        dialogOpen=false;
                        openReadingSettings();
                    }
                    if("/reader-share".equals(uri.getPath())&&r.hasGesture())BookShare.openChooser(ReaderActivity.this,book);
                    if("/reader-orientation".equals(uri.getPath())&&r.hasGesture())chooseOrientation(uri.getQueryParameter("mode"));
                    if("/reader-turn".equals(uri.getPath()))beginPageTurn(uri);
                    if("/reader-turn-ready".equals(uri.getPath()))finishPageTurn(uri);
                    if("/open-external".equals(uri.getPath())&&r.hasGesture())openExternal(uri.getQueryParameter("url"));
                }
                if(!r.isForMainFrame() && uri.toString().startsWith("blob:"+ROOT+"/")) return false;
                return true;
            }
            @Override public void onPageFinished(WebView view,String url){
                if(url.startsWith(ROOT+"/reader.html")){
                    syncStatusInset();
                    paintCoverTheme();
                    syncReadingOptions();
                }
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView w,WebResourceRequest r) {
                Uri u=r.getUrl();
                if(!"https".equals(u.getScheme()) || !HOST.equals(u.getHost()) || !"GET".equals(r.getMethod()))return fail(403);
                String path=u.getPath();
                try {
                    if("/favicon.ico".equals(path))return fail(404);
                    if("/book".equals(path))return response("application/octet-stream",stream());
                    if("/pdf/meta".equals(path))return pdfMeta(u.getQueryParameter("entry"));
                    if(path!=null && path.startsWith("/pdf/page/"))return pdfPage(Integer.parseInt(path.substring(10)),u.getQueryParameter("entry"));
                    if("/chm/index".equals(path))return chmIndex();
                    if("/chm/file".equals(path))return chmFile(u.getQueryParameter("entry"));
                    if(path==null||path.contains("..")||path.contains("\\"))return fail(404);
                    WebResourceResponse media=ReadingMedia.response(ReaderActivity.this,path);
                    if(media!=null)return media;
                    String mime=path.endsWith(".js")?"application/javascript":path.endsWith(".css")?"text/css":
                        path.endsWith(".html")?"text/html":path.endsWith(".png")?"image/png":"text/plain";
                    return response(mime,getAssets().open(path.substring(1)));
                } catch(Exception e){android.util.Log.w("Readex","Cannot read book resource",e);return fail(404);}
            }
        });
        configureReaderInsets(root,state!=null,orientation);
        applyOrientation(orientation);
    }
    private ActionMode.Callback2 withBookmarkAction(ActionMode.Callback original){
        return new ActionMode.Callback2(){
            @Override public boolean onCreateActionMode(ActionMode mode,Menu menu){
                if(!original.onCreateActionMode(mode,menu))return false;
                readingSelection=mode;
                addBookmarkItem(menu);
                return true;
            }
            @Override public boolean onPrepareActionMode(ActionMode mode,Menu menu){
                boolean changed=original.onPrepareActionMode(mode,menu);
                return addBookmarkItem(menu)||changed;
            }
            @Override public boolean onActionItemClicked(ActionMode mode,MenuItem item){
                if(item.getItemId()!=BOOKMARK_SELECTION_ACTION)return original.onActionItemClicked(mode,item);
                web.evaluateJavascript("globalThis.bookmarkSelectedText?.() ?? false",saved->{
                    if("true".equals(saved)){
                        mode.finish();
                        Toast.makeText(ReaderActivity.this,"Цитата добавлена в закладки",Toast.LENGTH_SHORT).show();
                    }
                });
                return true;
            }
            @Override public void onDestroyActionMode(ActionMode mode){
                if(readingSelection==mode)readingSelection=null;
                original.onDestroyActionMode(mode);
            }
            @Override public void onGetContentRect(ActionMode mode,View view,Rect outRect){
                if(original instanceof ActionMode.Callback2)
                    ((ActionMode.Callback2)original).onGetContentRect(mode,view,outRect);
                else super.onGetContentRect(mode,view,outRect);
            }
        };
    }
    private static boolean addBookmarkItem(Menu menu){
        if(menu.findItem(BOOKMARK_SELECTION_ACTION)!=null)return false;
        menu.add(Menu.NONE,BOOKMARK_SELECTION_ACTION,Menu.NONE,"В закладки")
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        return true;
    }
    private void configureReaderInsets(View root,boolean recreated,String orientation){
        root.setBackgroundColor(PANEL_COLOR);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(PANEL_COLOR);
        if(Build.VERSION.SDK_INT>=29)getWindow().setStatusBarContrastEnforced(false);
        paintStatusIcons();
        root.setOnApplyWindowInsetsListener((view,insets)->{
            int top;
            if(Build.VERSION.SDK_INT>=30){
                int cutout=WindowInsets.Type.displayCutout();
                Insets padding=insets.getInsets(WindowInsets.Type.navigationBars()|cutout);
                view.setPadding(padding.left,0,padding.right,padding.bottom);
                top=insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()|cutout).top;
            }else{
                view.setPadding(insets.getSystemWindowInsetLeft(),0,insets.getSystemWindowInsetRight(),0);
                top=insets.getStableInsetTop();
            }
            if(top!=statusInset){
                statusInset=top;
                pageTurn.setTopInset(top);
                if(readerLaunched)syncStatusInset();
            }
            if(!readerLaunched){
                readerLaunched=true;
                loadReader(recreated,orientation);
                paintStatusIcons();
            }
            return insets;
        });
        root.requestApplyInsets();
    }
    private void syncStatusInset(){
        web.evaluateJavascript("globalThis.setReadingInset?.("+statusInset+")",null);
    }
    private void loadReader(boolean recreated,String orientation){
        String id=UUID.nameUUIDFromBytes(book.location.getBytes(StandardCharsets.UTF_8)).toString();
        web.loadUrl(ROOT+"/reader.html#"+Uri.encode(book.name)+"&"+id+"&"+
            Uri.encode(getIntent().getStringExtra("title")==null?book.name:getIntent().getStringExtra("title"))+"&"+
            Uri.encode(getIntent().getStringExtra("author")==null?"":getIntent().getStringExtra("author"))+"&"+
            (recreated||getIntent().getBooleanExtra("resume",false)?"1":"0")+"&"+
            Uri.encode(ReadingSettingsActivity.savedOptions(this))+"&"+Uri.encode(orientation)+"&"+statusInset+"&"+
            (getIntent().getBooleanExtra("metadataEdited",false)?"1":"0")+"&"+
            Uri.encode(getIntent().getStringExtra(NEXT_VOLUME_TITLE)==null?"":getIntent().getStringExtra(NEXT_VOLUME_TITLE))+"&"+
            (readingStatus.isRead(book.identity)?"1":"0"));
    }
    private void chooseOrientation(String mode){
        dialogOpen=false;
        if(!"portrait".equals(mode)&&!"landscape".equals(mode)&&!"system".equals(mode))return;
        getPreferences(MODE_PRIVATE).edit().putString("orientation",mode).apply();
        applyOrientation(mode);
    }
    private String savedOrientation(){return getPreferences(MODE_PRIVATE).getString("orientation","system");}
    static void resetOrientation(Context context){
        context.getSharedPreferences("ReaderActivity",MODE_PRIVATE).edit().remove("orientation").apply();
    }
    private void applyOrientation(String mode){
        int requested="portrait".equals(mode)?ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT:
            "landscape".equals(mode)?ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE:ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        if(getRequestedOrientation()!=requested)setRequestedOrientation(requested);
    }
    private void saveReadingOptions(){
        web.evaluateJavascript("globalThis.readingOptions?.().options",result->{
            if(result==null)return;
            try{
                JSONObject options=new JSONObject(result);
                ReadingSettingsActivity.storeOptions(this,options);
                applyDeviceOptions(options);
            }
            catch(org.json.JSONException ignored){}
        });
    }
    private void openReadingSettings(){
        if(openingSettings)return;
        openingSettings=true;
        web.evaluateJavascript("globalThis.readingOptions?.()",result->{
            if(isFinishing()||isDestroyed())return;
            try{
                JSONObject request=new JSONObject(result==null?"null":result);
                startActivity(new Intent(this,ReadingSettingsActivity.class)
                    .putExtra("options",request.getJSONObject("options").toString())
                    .putExtra("defaults",request.getJSONObject("defaults").toString())
                    .putExtra("catalog",request.getJSONObject("catalog").toString())
                    .putExtra("flow",request.optBoolean("flow"))
                    .putExtra("typography",request.optBoolean("typography")));
            }catch(org.json.JSONException e){openingSettings=false;}
        });
    }
    private void syncReadingOptions(){
        String options=ReadingSettingsActivity.savedOptions(this);
        try{applyDeviceOptions(new JSONObject(options.isEmpty()?"{}":options));}
        catch(org.json.JSONException ignored){applyDeviceOptions(new JSONObject());}
        if(!options.isEmpty())web.evaluateJavascript(
            "globalThis.applyReadingOptions?.(JSON.parse("+JSONObject.quote(options)+"))",null);
    }
    private void applyDeviceOptions(JSONObject options){
        volumeKeyMode=options.optString("volumeKeys","system");
        web.setKeepScreenOn(options.optBoolean("keepScreenOn"));
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        int code=event.getKeyCode(),action=event.getAction();
        if(code==KeyEvent.KEYCODE_VOLUME_UP||code==KeyEvent.KEYCODE_VOLUME_DOWN){
            if(action==KeyEvent.ACTION_UP&&handledVolumeKeys.remove(code))return true;
            if(action==KeyEvent.ACTION_DOWN){
                if(handledVolumeKeys.contains(code))return true;
                if(readerReady&&!leaving&&!dialogOpen&&readingSelection==null&&event.getRepeatCount()==0
                        &&("up-next".equals(volumeKeyMode)||"down-next".equals(volumeKeyMode))){
                    handledVolumeKeys.add(code);
                    boolean forward=(code==KeyEvent.KEYCODE_VOLUME_UP)=="up-next".equals(volumeKeyMode);
                    web.evaluateJavascript("globalThis.turnWithVolumeKey?.("+(forward?1:-1)+")",null);
                    return true;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }
    private void beginPageTurn(Uri uri){
        try{
            int direction=Integer.parseInt(uri.getQueryParameter("step"));
            int edge=Integer.parseInt(uri.getQueryParameter("edge"));
            String value=uri.getQueryParameter("height");
            if(value==null)return;
            float portion=Float.parseFloat(value);
            if(Math.abs(direction)==1&&Math.abs(edge)==1&&Float.isFinite(portion))
                pageTurn.start(direction,edge,portion);
        }catch(NumberFormatException ignored){}
    }
    private void finishPageTurn(Uri uri){
        try{pageTurn.ready(Integer.parseInt(uri.getQueryParameter("token")),"1".equals(uri.getQueryParameter("changed")));}
        catch(NumberFormatException ignored){}
    }
    private void loadCoverColor(){
        if(!BookCovers.supports(book))return;
        SharedPreferences colors=getSharedPreferences("reader-cover-colors",MODE_PRIVATE);
        String identity=book.identity+"\n"+book.modified+":"+book.size;
        if(Book.extension(book.name).equals("zip"))identity+="\n"+CatalogRules.load(this).extensions;
        String key=UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString();
        int saved=colors.getInt(key,0);
        if(saved!=0){coverColor=saved;return;}
        new Thread(()->{
            Bitmap cover=BookCovers.load(getApplicationContext(),book,CatalogRules.load(this));
            if(cover==null)return;
            int edge=BookCovers.edgeColor(cover);
            cover.recycle();
            if(edge==0)return;
            colors.edit().putInt(key,edge).apply();
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing())return;
                coverColor=edge;
                paintCoverTheme();
                if(menuExpanded)paintStatusIcons();
            });
        },"readex-cover-color").start();
    }
    private static boolean darkIcons(int color){return Color.luminance(color)>.179f;}
    private void paintCoverTheme(){
        String rgb=String.format(Locale.ROOT,"#%06x",coverColor&0xffffff);
        String ink=darkIcons(coverColor)?"#000000":"#ffffff";
        web.evaluateJavascript("(()=>{const toolbar=document.querySelector('.top-menu');if(!toolbar)return;"+
            "toolbar.style.setProperty('--cover','"+rgb+"');toolbar.style.setProperty('--cover-ink','"+ink+"')})()",null);
    }
    private void paintStatusIcons(){
        boolean light=darkIcons(menuExpanded?coverColor:pageTone);
        if(Build.VERSION.SDK_INT>=30){
            WindowInsetsController insets=getWindow().getInsetsController();
            int mask=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if(insets!=null)insets.setSystemBarsAppearance(light?WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS:0,mask);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|
                (light?View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR:0));
        }
    }
    private void openExternal(String address){
        if(address==null)return;
        Uri uri=Uri.parse(address);
        if(uri.getHost()==null||!("https".equalsIgnoreCase(uri.getScheme())||"http".equalsIgnoreCase(uri.getScheme())))return;
        Intent intent=new Intent(Intent.ACTION_VIEW,uri).addCategory(Intent.CATEGORY_BROWSABLE);
        try{startActivity(intent);}catch(ActivityNotFoundException e){Toast.makeText(this,"Браузер не найден",Toast.LENGTH_SHORT).show();}
    }
    private void backFromReader(){
        if(leaving)return;
        web.evaluateJavascript("globalThis.closeReadingDialog?.()",result->{
            if(!"true".equals(result)&&!isFinishing())exitToLibrary();
        });
    }
    private void exitToLibrary(){
        leaveReader(null);
    }
    private void leaveReader(String next){
        if(leaving)return;
        leaving=true;
        captureProgress(false,()->{
            new ReadingSession(this).leave(book.location);
            if(next!=null)setResult(NEXT_VOLUME_RESULT,new Intent().putExtra(NEXT_VOLUME_ID,next));
            finish();
        });
    }
    private void captureProgress(boolean paused,Runnable done){
        String pause=paused?"globalThis.setReaderForeground?.(false);":"";
        web.evaluateJavascript("(()=>{"+pause+"globalThis.persistReadingPosition?.();return globalThis.readingProgress?.()??null})()",result->{
            if(result!=null&&result.matches("[0-9]{1,2}"))readingStatus.saveProgress(book.identity,Integer.parseInt(result));
            if(done!=null)done.run();
        });
    }
    @Override public void onBackPressed(){backFromReader();}
    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if(brightness!=null&&brightness.handle(event,dialogOpen,statusInset,cancel->super.dispatchTouchEvent(cancel)))return true;
        return super.dispatchTouchEvent(event);
    }
    private InputStream stream() throws IOException {
        if(!book.isDocument())return new FileInputStream(book.location);
        InputStream input=getContentResolver().openInputStream(Uri.parse(book.location));
        if(input==null)throw new IOException("Файл недоступен");return input;
    }
    private File cache(InputStream source,String suffix) throws IOException {
        File file=File.createTempFile("readex-",suffix,getCacheDir());
        try (InputStream in=source;OutputStream out=new FileOutputStream(file)) {
            byte[] buf=new byte[65536]; int n; long size=0;
            while((n=in.read(buf))!=-1){
                if((size+=n)>512L*1024*1024)throw new IOException("Файл слишком большой");
                out.write(buf,0,n);
            }
        } catch(IOException e){file.delete();throw e;}
        return file;
    }
    private void preparePdf(String entry) throws IOException {
        if(closed || !book.type().equals(entry==null?"PDF":"ZIP"))throw new IOException();
        if(pdf!=null && Objects.equals(pdfEntry,entry))return;
        if(pdf!=null){pdf.close();pdf=null;}
        if(pdfCopy!=null){pdfCopy.delete();pdfCopy=null;}
        File file=new File(book.location);
        if(entry!=null){
            try(java.util.zip.ZipInputStream zip=new java.util.zip.ZipInputStream(stream())){
                java.util.zip.ZipEntry member;
                while((member=zip.getNextEntry())!=null)
                    if(!member.isDirectory() && member.getName().equals(entry)){
                        pdfCopy=cache(zip,".pdf");break;
                    }
                if(pdfCopy==null)throw new IOException("PDF в архиве не найден");
            }
            file=pdfCopy;
        }else if(book.isDocument())file=pdfCopy=cache(stream(),".pdf");
        ParcelFileDescriptor fd=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY);
        try {pdf=new PdfRenderer(fd);}catch(IOException|RuntimeException e){fd.close();throw e;}
        pdfEntry=entry;
    }
    private synchronized WebResourceResponse pdfMeta(String entry) throws Exception {
        preparePdf(entry);
        JSONObject meta=new JSONObject().put("count",pdf.getPageCount());
        try(PdfRenderer.Page page=pdf.openPage(0)){meta.put("ratio",(double)page.getHeight()/page.getWidth());}
        return response("application/json",new ByteArrayInputStream(meta.toString().getBytes(StandardCharsets.UTF_8)));
    }
    private synchronized WebResourceResponse pdfPage(int index,String entry) throws IOException {
        preparePdf(entry);
        try(PdfRenderer.Page page=pdf.openPage(index)){
            double scale=Math.min(1500.0/page.getWidth(),2000.0/page.getHeight());
            Bitmap bmp=Bitmap.createBitmap(Math.max(1,(int)Math.round(page.getWidth()*scale)),Math.max(1,(int)Math.round(page.getHeight()*scale)),Bitmap.Config.ARGB_8888);
            try {
                bmp.eraseColor(Color.WHITE);
                page.render(bmp,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.PNG,100,bytes);
                return response("image/png",new ByteArrayInputStream(bytes.toByteArray()));
            } finally {bmp.recycle();}
        }
    }
    private void prepareChm() throws IOException {
        if(closed||!book.type().equals("CHM"))throw new IOException();
        if(chm!=0)return;
        if(chmCopy!=null)chmCopy.delete();
        File file=chmCopy=cache(stream(),".chm");
        chm=ChmArchive.open(file.getAbsolutePath());
        if(chm==0)throw new IOException("CHM повреждён");
    }
    private synchronized WebResourceResponse chmIndex() throws IOException {
        prepareChm();
        List<String> files=ChmArchive.entries(chm);
        if(files==null)throw new IOException("Список разделов CHM недоступен");
        return response("application/json",new ByteArrayInputStream(new org.json.JSONArray(files).toString().getBytes(StandardCharsets.UTF_8)));
    }
    private synchronized WebResourceResponse chmFile(String entry) throws IOException {
        prepareChm();
        byte[] bytes=entry==null?null:ChmArchive.read(chm,entry);
        return bytes==null?fail(404):response("application/octet-stream",new ByteArrayInputStream(bytes));
    }
    private WebResourceResponse response(String mime,InputStream data){
        WebResourceResponse r=new WebResourceResponse(mime,mime.startsWith("text/")||mime.contains("javascript")?"UTF-8":null,data);
        r.setResponseHeaders(Collections.singletonMap("Cache-Control","no-store"));return r;
    }
    private WebResourceResponse fail(int code){return new WebResourceResponse("text/plain","utf-8",code,"Unavailable",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));}
    @Override protected void onPause(){
        handledVolumeKeys.clear();
        if(!leaving)captureProgress(true,null);
        super.onPause();
    }
    @Override protected void onResume(){
        super.onResume();
        openingSettings=false;
        if(brightness!=null)brightness.restore();
        if(web!=null){
            String orientation=savedOrientation();
            applyOrientation(orientation);
            web.evaluateJavascript("globalThis.setReaderForeground?.(true);globalThis.setReadingOrientation?.("+JSONObject.quote(orientation)+")",null);
            syncReadingOptions();
        }
    }
    @Override protected void onDestroy(){
        pageTurn.clear();
        brightness.close();
        web.destroy();
        synchronized(this){
            closed=true;
            if(pdf!=null)pdf.close();
            if(pdfCopy!=null)pdfCopy.delete();
            if(chm!=0)ChmArchive.close(chm);
            if(chmCopy!=null)chmCopy.delete();
        }
        super.onDestroy();
    }
}
