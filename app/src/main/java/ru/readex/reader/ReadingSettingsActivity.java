package ru.readex.reader;

import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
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
import java.io.InputStream;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

public final class ReadingSettingsActivity extends Surface {
    private static final String OPTIONS="options";
    private static final String SETTINGS_TAB="settings-section";
    static final String SELECTION_ONLY="selection-only";
    private static final int BACKGROUND_TAB=0,TEXT_TAB=1,CONTROLS_TAB=2;
    private static final int PICK_FONT=1,PICK_DAY_BACKGROUND=2,PICK_NIGHT_BACKGROUND=3,EXPORT_PROFILE=4,IMPORT_PROFILE=5;
    private enum Page {
        SELECTION(R.string.text_selection_title), TAPS(R.string.page_tap_zones),
        RETURN(R.string.return_to_reading_settings), VOLUME(R.string.volume_keys), REMOTE(R.string.reading_remote),
        PEN(R.string.s_pen_controls), DISPLAY(R.string.reading_display_settings), PROGRESS(R.string.reading_progress_settings),
        PROFILE(R.string.reading_profile_settings), THEME_SCHEDULE(R.string.theme_schedule), HELP(R.string.help);
        final int title;
        Page(int title){this.title=title;}
    }
    private JSONObject settings,defaults,catalog;
    private ReadingStyles styles;
    private String styleKey;
    private ImageButton styleButton;

    private SpeechPreview speechPreview;
    private android.app.AlertDialog speechDialog;
    private LinearLayout list;
    private LinearLayout tabs,sections,previewPanel,detail;
    private FrameLayout screen;
    private ScrollView scroll;
    private final int[] tabScroll=new int[3];
    private int selectedSection;
    private boolean typography,scrollable;
    private Page page;
    private TextView title,back;
    private TextView fontName,dayBackground,nightBackground;
    private ImageView daySwatch,nightSwatch;
    private String downloadingFont,failedFont;
    private AlertDialog fontPicker;
    private ArrayAdapter<ReadingMedia.Entry> fontRows;
    private final java.util.Set<String> invalidFonts=new java.util.HashSet<>();
    private final Map<String,Bitmap> fontNameImages=new HashMap<>();
    private final Map<String,Typeface> fontNameFaces=new HashMap<>();
    private final Map<String,Bitmap> backgroundThumbnails=new HashMap<>();
    private boolean importing;
    private Switch nightMode;
    private boolean syncingNightMode;
    private TextView scheduleSummary;
    private LinearLayout scheduleTimes;
    private Switch volumeHold;
    private TextView tapSummary,returnSummary,volumeSummary,remoteSummary,penSummary,displaySummary,progressSummary;
    private LinearLayout penSpeedRow,penSensitivityRow;
    private WebView preview;
    private TapZoneEditor tapZoneEditor;
    private static final String[] REMOTE_KEYS={ReadingButtons.FORWARD_KEY,ReadingButtons.BACK_KEY};
    private static final int[] REMOTE_ACTIONS={R.string.reading_remote_forward,R.string.reading_remote_back};
    private static final String[] TAP_MODES={"standard","left","right"}, VOLUME_MODES={"system","up-next","down-next"},
        PEN_MODES={"off","hold","motion"},PROGRESS_MODES={"pages","percent","hidden"};
    private static final int[] TAP_LABELS={R.string.standard,R.string.left_hand,R.string.right_hand},
        VOLUME_LABELS={R.string.system_volume,R.string.volume_up_next,R.string.volume_down_next},
        PEN_LABELS={R.string.pen_scrolling_off,R.string.pen_hold_mode,R.string.pen_motion_mode},
        PROGRESS_LABELS={R.string.progress_pages,R.string.progress_percent,R.string.progress_hidden};
    private final TextView[] remoteValues=new TextView[2];
    private final Button[] remoteActions=new Button[2];
    private int waitingForKey=-1;
    private static final Set<String> PREVIEW_ASSETS=new HashSet<>(Arrays.asList("reading-preview.html","reading-preview.js",
        "reader-appearance.js","i18n.js","i18n/en.js","i18n/ru.js",ReadingAppearance.PALETTE,ReadingFonts.CATALOG,
        "textures/paper.png","textures/linen.png","textures/night.png"));

    static String savedOptions(Context context){
        return context.getSharedPreferences("reading-options",Context.MODE_PRIVATE).getString(OPTIONS,"");
    }
    static String activeOptions(Context context){
        String saved=savedOptions(context);
        if(saved.isEmpty())return saved;
        try{
            JSONObject options=new JSONObject(saved);
            return ReadingThemeSchedule.resolve(context,options)?options.toString():saved;
        }catch(JSONException invalid){return saved;}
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
        styles=new ReadingStyles(this);
        styleKey=getIntent().getStringExtra(ReadingStyles.EXTRA);
        ReadingThemeSchedule.resolve(this,settings);
        applyAppearance(settings);
        typography=getIntent().getBooleanExtra("typography",false);
        scrollable=getIntent().getBooleanExtra("scrollable",false);

        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout toolbar=new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setMinimumHeight(dp(56));
        root.addView(toolbar,new LinearLayout.LayoutParams(-1,-2));
        back=text("‹",32,INK);
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(v->navigateBack());
        toolbar.addView(back,new LinearLayout.LayoutParams(dp(52),dp(56)));
        title=text(getString(R.string.reading_settings),21,INK);
        themedText(title,INK,Typeface.BOLD);
        if(Build.VERSION.SDK_INT>=28)title.setAccessibilityHeading(true);
        title.setPaddingRelative(0,dp(6),dp(12),dp(6));
        toolbar.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        if(typography&&styleKey!=null){
            styleButton=new ImageButton(this);
            styleButton.setImageResource(R.drawable.reading_styles);
            styleButton.setOnClickListener(v->new StylePicker(this,styles,styleKey,settings,this::styleChanged).show());
            styleButton.setPadding(0,0,0,0);
            styleButton.setStateListAnimator(null);
            bindAppearance(styleButton,a->{
                boolean local=styles.local(styleKey);
                String label=getString(local?R.string.style_local_label:R.string.style_profiles);
                styleButton.setContentDescription(label);
                styleButton.setTooltipText(label);
                styleButton.setImageTintList(ColorStateList.valueOf(local?a.accent:a.ink));
                GradientDrawable shape=new GradientDrawable();
                shape.setCornerRadius(dp(12));
                shape.setColor(local?a.control:Color.TRANSPARENT);
                styleButton.setBackground(new RippleDrawable(ColorStateList.valueOf(a.pressed),shape,null));
            });
            LinearLayout.LayoutParams icon=new LinearLayout.LayoutParams(dp(46),dp(46));
            icon.setMarginEnd(dp(10));
            toolbar.addView(styleButton,icon);
        }

        tabs=new LinearLayout(this);
        tabs.setPadding(dp(10),dp(2),dp(10),dp(4));
        root.addView(tabs,new LinearLayout.LayoutParams(-1,-2));
        boolean compact=getResources().getConfiguration().screenHeightDp<420;
        if(typography){
            previewPanel=new LinearLayout(this);
            previewPanel.setOrientation(LinearLayout.VERTICAL);
            if(!compact)root.addView(previewPanel,new LinearLayout.LayoutParams(-1,-2));
            addPreview(previewPanel);
        }
        scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        sections=new LinearLayout(this);
        sections.setOrientation(LinearLayout.VERTICAL);
        LinearLayout content=new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        if(compact&&previewPanel!=null)content.addView(previewPanel);
        content.addView(sections);
        detail=newSettingsList();
        detail.setVisibility(View.GONE);
        content.addView(detail);
        scroll.addView(content);

        addBackgroundTab();
        addTextTab();
        addControlsTab();
        int visibleTabs=0;
        float widest=0;
        for(int i=0;i<tabs.getChildCount();i++){
            TextView tab=(TextView)tabs.getChildAt(i);
            if(tab.getVisibility()==View.GONE)continue;
            visibleTabs++;
            widest=Math.max(widest,tab.getPaint().measureText(tab.getText().toString()));
        }
        float room=dp(getResources().getConfiguration().screenWidthDp-20)/visibleTabs-dp(16);
        if(widest>room){
            for(int i=0;i<tabs.getChildCount();i++){
                TextView tab=(TextView)tabs.getChildAt(i);
                tab.setTextSize(TypedValue.COMPLEX_UNIT_PX,Math.max(dp(12),tab.getTextSize()*room/widest));
            }
        }
        screen=new FrameLayout(this);
        screen.addView(root,new FrameLayout.LayoutParams(-1,-1));
        mount(screen);
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::navigateBack);
        int initial=getPreferences(MODE_PRIVATE).getInt(SETTINGS_TAB,typography?TEXT_TAB:BACKGROUND_TAB);
        if(state!=null){
            initial=state.getInt(SETTINGS_TAB,initial);
            int[] offsets=state.getIntArray("settings-scroll");
            if(offsets!=null&&offsets.length==tabScroll.length)System.arraycopy(offsets,0,tabScroll,0,tabScroll.length);
        }
        if(getIntent().getBooleanExtra(SELECTION_ONLY,false)){
            showPage(Page.SELECTION);
            back.setContentDescription(getString(R.string.back_to_book));
            if(state!=null)restoreScroll(state.getInt("settings-page-scroll"));
            return;
        }
        showTab(initial);
        if(state!=null){
            String savedPage=state.getString("settings-page");
            if(savedPage!=null&&!"PARAGRAPHS".equals(savedPage)){
                showPage(Page.valueOf(savedPage));
                restoreScroll(state.getInt("settings-page-scroll"));
            }
        }
    }

    private void addBackgroundTab(){
        section(getString(R.string.background));
        backgroundFields();
    }
    private void backgroundFields(){
        nightMode=new Switch(this);
        nightMode.setText(getString(R.string.night_mode));
        themedSwitch(nightMode);
        nightMode.setMinHeight(dp(48));
        nightMode.setChecked(darkTheme(settings.optString("theme")));
        nightMode.setOnCheckedChangeListener((v,checked)->{
            if(syncingNightMode)return;
            ReadingThemeSchedule.override(this,settings,checked);
            String key=themeKey(checked);
            update("theme",settings.optString(key,defaults.optString(key)));
        });
        list.addView(nightMode,new LinearLayout.LayoutParams(-1,-2));
        scheduleSummary=navigationRow(R.string.theme_schedule,scheduleLabel(),()->openPage(Page.THEME_SCHEDULE));
        divider(list);
        backgroundRow(false);
        backgroundRow(true);
        if(typography){
            divider(list);
            textColorRow(false);
            textColorRow(true);
        }
    }

    private void addTextTab(){
        section(getString(R.string.text));
        if(!typography){tabs.getChildAt(TEXT_TAB).setVisibility(View.GONE);return;}
        textFields();
    }
    private void textFields(){
        fontName=navigationRow(R.string.font,fontLabel(),this::showFonts);
        slider(getString(R.string.font_size),"font",14,40,1," px");
        slider(getString(R.string.line_spacing),"leading",24,40,20,"");
        divider(list);
        addParagraphSettings();
    }

    private void persistOptions(){
        styles.store(styleKey,settings);
    }
    private void styleChanged(){
        ReadingThemeSchedule.resolve(this,settings);
        persistOptions();
        applyAppearance(settings);
        repaint(styleButton);
        // Keep the preview WebView, current tab and scroll position alive.
        int y=scroll.getScrollY();
        LinearLayout previous=list;
        list=(LinearLayout)sections.getChildAt(BACKGROUND_TAB);
        list.removeAllViews();
        backgroundFields();
        list=(LinearLayout)sections.getChildAt(TEXT_TAB);
        list.removeAllViews();
        textFields();
        list=previous;
        updatePreview();
        restoreScroll(y);
    }

    private void addParagraphSettings(){
        heading(R.string.paragraphs_and_margins);
        addParagraphAlignment();
        slider(getString(R.string.first_line_indent),"indent",0,40,20," em");
        toggle(R.string.automatic_hyphenation,"hyphenation",true);
        slider(getString(R.string.side_margins),"inline",0,36,1," px");
        slider(getString(R.string.vertical_margins),"block",0,32,1," px");
    }

    private void addParagraphAlignment(){
        list.addView(text(getString(R.string.alignment),16,INK));
        LinearLayout options=new LinearLayout(this);
        TextView justify=segment(getString(R.string.justify));
        TextView start=segment(getString(R.string.align_start));
        boolean justified="justify".equals(settings.optString("align","justify"));
        justify.setSelected(justified);
        start.setSelected(!justified);
        repaint(justify);
        repaint(start);
        justify.setOnClickListener(v->setParagraphAlignment("justify",justify,start));
        start.setOnClickListener(v->setParagraphAlignment("start",start,justify));
        boolean stacked=justify.getPaint().measureText(justify.getText().toString())+
            start.getPaint().measureText(start.getText().toString())>dp(getResources().getConfiguration().screenWidthDp-56);
        if(stacked)options.setOrientation(LinearLayout.VERTICAL);
        for(TextView item:new TextView[]{justify,start})
            options.addView(item,stacked?new LinearLayout.LayoutParams(-1,-2):new LinearLayout.LayoutParams(0,-2,1));
        list.addView(options,new LinearLayout.LayoutParams(-1,-2));
    }

    private void setParagraphAlignment(String value,TextView selected,TextView other){
        if(selected.isSelected())return;
        selected.setSelected(true);
        other.setSelected(false);
        repaint(selected);
        repaint(other);
        update("align",value);
    }

    private void addControlsTab(){
        section(getString(R.string.controls));
        heading(R.string.touch_and_gestures);
        tapSummary=pageRow(Page.TAPS);
        if(typography)navigationRow(Page.SELECTION.title,null,()->openPage(Page.SELECTION));
        returnSummary=pageRow(Page.RETURN);
        if(typography){
            divider(list);
            navigationRow(R.string.speech_settings,null,()->{
                speechPreview=new SpeechPreview(this);
                speechDialog=SpeechSettings.show(this,speechPreview);
            });
        }
        divider(list);
        heading(R.string.buttons_and_remotes);
        volumeSummary=pageRow(Page.VOLUME);
        remoteSummary=pageRow(Page.REMOTE);
        if(getIntent().getBooleanExtra("penScroll",false))penSummary=pageRow(Page.PEN);
        divider(list);
        heading(R.string.reading_screen);
        toggle(R.string.keep_screen_on,"keepScreenOn",false);
        progressSummary=pageRow(Page.PROGRESS);
        displaySummary=pageRow(Page.DISPLAY);
        divider(list);
        navigationRow(Page.PROFILE.title,null,()->openPage(Page.PROFILE));
        navigationRow(Page.HELP.title,null,()->openPage(Page.HELP));
        action(getString(R.string.reset_reading_settings),()->dialog()
            .setTitle(getString(R.string.reset_reading_settings_question))
            .setMessage(getString(R.string.reset_reading_settings_detail))
            .setNegativeButton(getString(R.string.cancel),null).setPositiveButton(getString(R.string.restore_defaults_action),(dialog,which)->restoreDefaults()).show());
        refreshSummaries();
    }
    private void addPreview(LinearLayout root){
        TextView label=text(getString(R.string.preview),13,GREEN);
        themedText(label,GREEN,Typeface.BOLD);
        label.setPadding(dp(18),dp(3),dp(18),dp(5));
        root.addView(label);
        preview=new WebView(this);
        preview.setContentDescription(getString(R.string.text_preview));
        preview.getSettings().setJavaScriptEnabled(true);
        preview.getSettings().setAllowFileAccess(false);
        preview.getSettings().setAllowContentAccess(false);
        preview.getSettings().setTextZoom(100);
        preview.setBackgroundColor(Color.TRANSPARENT);
        preview.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView web,WebResourceRequest request){
                if(request.isForMainFrame()&&request.getUrl().toString().equals(ReaderActivity.ROOT+"/reading-preview-ready"))updatePreview();
                return true;
            }
            @Override public void onPageFinished(WebView web,String url){updatePreview();}
            @Override public WebResourceResponse shouldInterceptRequest(WebView web,WebResourceRequest request){
                Uri uri=request.getUrl();
                String path=uri.getPath();
                if("GET".equals(request.getMethod())&&"https".equals(uri.getScheme())
                    &&ReaderActivity.HOST.equals(uri.getAuthority())&&path!=null&&path.startsWith("/")){
                    String asset=path.substring(1);
                    WebResourceResponse media=ReadingMedia.response(ReadingSettingsActivity.this,path);
                    if(media!=null)return media;
                    if(PREVIEW_ASSETS.contains(asset)){
                        String mime=asset.endsWith(".png")?"image/png":asset.endsWith(".js")?"application/javascript":
                            asset.endsWith(".json")?"application/json":"text/html";
                        try{return new WebResourceResponse(mime,mime.equals("image/png")?null:"UTF-8",getAssets().open(asset));}
                        catch(IOException ignored){}
                    }
                }
                return new WebResourceResponse("text/plain","UTF-8",new ByteArrayInputStream(new byte[0]));
            }
        });
        FrameLayout frame=new FrameLayout(this);
        bindAppearance(frame,a->{
            GradientDrawable border=new GradientDrawable();
            border.setColor(Color.TRANSPARENT);
            border.setStroke(dp(1),a.line);
            border.setCornerRadius(dp(12));
            frame.setForeground(border);
        });
        FrameLayout.LayoutParams sample=new FrameLayout.LayoutParams(-1,-1);
        sample.setMargins(dp(4),dp(4),dp(4),dp(4));
        frame.addView(preview,sample);
        LinearLayout.LayoutParams panel=new LinearLayout.LayoutParams(-1,dp(137));
        panel.setMargins(dp(18),0,dp(18),dp(6));
        root.addView(frame,panel);
        preview.loadUrl(ReaderActivity.ROOT+"/reading-preview.html?lang="+getString(R.string.ui_language_tag)+"#"+Uri.encode(settings.toString()));
    }
    private void updatePreview(){
        if(preview!=null)preview.evaluateJavascript(
            "globalThis.applyReadingPreview?.(JSON.parse("+JSONObject.quote(settings.toString())+"))",null);
    }

    private TextView text(String value,int size,int color){
        TextView label=new TextView(this);
        label.setText(value);
        label.setTextSize(size);
        themedText(label,color,Typeface.NORMAL);
        return label;
    }
    private void section(String name){
        int index=tabs.getChildCount();
        TextView tab=segment(name);
        tab.setOnClickListener(v->{
            if(selectedSection==index)return;
            tabScroll[selectedSection]=scroll.getScrollY();
            showTab(index);
            getPreferences(MODE_PRIVATE).edit().putInt(SETTINGS_TAB,index).apply();
        });
        tabs.addView(tab,new LinearLayout.LayoutParams(0,-1,1));
        list=newSettingsList();
        sections.addView(list,new LinearLayout.LayoutParams(-1,-2));
    }
    private TextView segment(String name){
        TextView option=text(name,14,INK);
        option.setGravity(Gravity.CENTER);
        option.setMinimumHeight(dp(48));
        option.setPadding(dp(3),dp(6),dp(3),dp(6));
        option.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
        option.setFocusable(true);
        bindAppearance(option,a->{
            GradientDrawable background=new GradientDrawable();
            background.setCornerRadius(dp(10));
            background.setColor(option.isSelected()?a.control:Color.TRANSPARENT);
            option.setBackground(background);
            option.setTextColor(option.isSelected()?a.accent:a.muted);
        });
        return option;
    }
    private LinearLayout newSettingsList(){
        LinearLayout rows=new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(dp(18),dp(4),dp(18),dp(20));
        return rows;
    }
    private void showTab(int index){
        selectedSection=Math.max(0,Math.min(index,tabs.getChildCount()-1));
        if(!typography&&selectedSection==TEXT_TAB)selectedSection=BACKGROUND_TAB;
        sections.setVisibility(View.VISIBLE);
        detail.setVisibility(View.GONE);
        tabs.setVisibility(View.VISIBLE);
        title.setText(R.string.reading_settings);
        if(styleButton!=null)styleButton.setVisibility(View.VISIBLE);
        back.setContentDescription(getString(R.string.back_to_book));
        for(int i=0;i<tabs.getChildCount();i++){
            View tab=tabs.getChildAt(i);
            boolean selected=i==selectedSection;
            tab.setSelected(selected);
            repaint(tab);
            sections.getChildAt(i).setVisibility(selected?View.VISIBLE:View.GONE);
        }
        if(previewPanel!=null)previewPanel.setVisibility(selectedSection==TEXT_TAB?View.VISIBLE:View.GONE);
        restoreScroll(tabScroll[selectedSection]);
    }
    private void restoreScroll(int y){scroll.post(()->scroll.scrollTo(0,y));}

    private void openPage(Page next){
        tabScroll[selectedSection]=scroll.getScrollY();
        showPage(next);
    }
    private void previewBars(){
        setBarVisibility(page==Page.DISPLAY&&settings.optBoolean("hideStatusBar"),
            page==Page.DISPLAY&&settings.optBoolean("hideNavigationBar"));
    }
    private void showPage(Page next){
        page=next;
        if(page==Page.DISPLAY)previewBars();
        tabs.setVisibility(View.GONE);
        sections.setVisibility(View.GONE);
        detail.setVisibility(View.VISIBLE);
        title.setText(next.title);
        if(styleButton!=null)styleButton.setVisibility(View.GONE);
        back.setContentDescription(getString(R.string.back_to_reading_settings));
        if(previewPanel!=null)previewPanel.setVisibility(View.GONE);
        list=detail;
        switch(next){
            case HELP:
                heading(R.string.touch_and_gestures);
                hint(R.string.help_menu);
                hint(R.string.help_page_turns);
                hint(R.string.help_one_hand);
                heading(R.string.return_to_reading_settings);
                hint(R.string.help_search);
                hint(R.string.help_return);
                if(typography){
                    heading(R.string.library_notes);
                    hint(R.string.help_quote);
                    heading(R.string.reading_aloud);
                    hint(R.string.help_voice);
                    hint(R.string.help_voice_settings);
                }
                break;
            case SELECTION:addSelectionSettings();break;
            case TAPS:addTapSettings();break;
            case RETURN:
                hint(R.string.return_to_reading_settings_hint);
                int step=15;
                int defaultDuration=defaults.optInt("returnSeconds");
                slider(list,getString(R.string.return_button_duration),0,300/step,
                    settings.optInt("returnSeconds",defaultDuration)/step,
                    progress->returnTimeLabel(progress*step),progress->update("returnSeconds",progress*step),defaultDuration/step);
                if(scrollable){
                    divider(list);
                    NumberFormat screens=NumberFormat.getNumberInstance(getResources().getConfiguration().getLocales().get(0));
                    double defaultDistance=defaults.optDouble("returnScrollScreens");
                    int distance=(int)Math.round(settings.optDouble("returnScrollScreens",defaultDistance)*2);
                    slider(list,getString(R.string.return_scroll_distance),2,6,distance,
                        progress->getString(R.string.return_scroll_distance_value,screens.format(progress/2d)),
                        progress->update("returnScrollScreens",progress/2d),(int)Math.round(defaultDistance*2));
                    hint(R.string.return_scroll_distance_hint);
                }
                break;
            case VOLUME:
                choice(R.string.volume_button_action,"volumeKeys",VOLUME_LABELS,VOLUME_MODES);
                if(scrollable)volumeHold=toggle(R.string.volume_hold_scroll,"volumeHoldScroll",true);
                updateControlVisibility();
                break;
            case REMOTE:addRemoteSettings();break;
            case PEN:addPenSettings();break;
            case PROGRESS:
                choice(R.string.reading_progress_display,"progressDisplay",PROGRESS_LABELS,PROGRESS_MODES);
                toggle(R.string.reading_chapter_marks,"chapterMarks",true);
                break;
            case DISPLAY:
                toggle(R.string.hide_status_bar,"hideStatusBar",false);
                toggle(R.string.hide_navigation_bar,"hideNavigationBar",false);
                hint(R.string.reading_navigation_hint);
                action(getString(R.string.restore_system_brightness),()->{
                    ReadingBrightness.useSystemBrightness(this);
                    Toast.makeText(this,getString(R.string.using_system_brightness),Toast.LENGTH_SHORT).show();
                });
                break;
            case PROFILE:
                navigationRow(R.string.transfer_title,null,()->startActivityForResult(new Intent(this,LibraryTransferActivity.class)
                    .putExtra(LibraryTransferActivity.BOOK,getIntent().getStringExtra(LibraryTransferActivity.BOOK))
                    .putExtra(LibraryTransferActivity.ENTRY,getIntent().getStringExtra(LibraryTransferActivity.ENTRY)),LibraryTransferActivity.RESULT_TRANSFER));
                hint(R.string.reading_profile_detail);
                navigationRow(R.string.reading_profile_export,null,()->pickProfile(EXPORT_PROFILE));
                navigationRow(R.string.reading_profile_import,null,()->pickProfile(IMPORT_PROFILE));
                break;
            case THEME_SCHEDULE:addThemeSchedule();break;
        }
        restoreScroll(0);
    }
    @Override public void onBackPressed(){navigateBack();}
    private void navigateBack(){
        if(page==Page.PROFILE&&importing)return;
        if(page==null||getIntent().getBooleanExtra(SELECTION_ONLY,false)){finish();return;}
        if(waitingForKey>=0){waitForRemoteKey(-1);return;}
        if(tapZoneEditor!=null){
            screen.removeView(tapZoneEditor.overlay());
            tapZoneEditor=null;
            zoneReset=null;
        }
        boolean restoreBars=page==Page.DISPLAY;
        page=null;
        if(restoreBars)previewBars();
        detail.removeAllViews();
        volumeHold=null;
        penSpeedRow=null;
        penSensitivityRow=null;
        scheduleTimes=null;
        Arrays.fill(remoteValues,null);
        Arrays.fill(remoteActions,null);
        refreshSummaries();
        showTab(selectedSection);
    }

    private void addSelectionSettings(){
        Switch system=toggle(R.string.text_selection_system,"systemSelection",false);
        LinearLayout slots=new LinearLayout(this);
        slots.setOrientation(LinearLayout.VERTICAL);
        list.addView(slots,new LinearLayout.LayoutParams(-1,-2));
        system.setOnCheckedChangeListener((button,checked)->{
            update("systemSelection",checked);
            slots.setVisibility(checked?View.GONE:View.VISIBLE);
        });
        slots.setVisibility(system.isChecked()?View.GONE:View.VISIBLE);
        fillSelectionSlots(slots);
    }
    private void fillSelectionSlots(LinearLayout slots){
        slots.removeAllViews();
        TextActions actions=new TextActions(this);
        for(String action:new String[]{TextActions.TRANSLATE,TextActions.WEB}){
            String label=actions.handlerLabel(action);
            if(label==null)continue;
            slots.addView(makeSettingsRow(TextActions.handlerTitle(action),
                text(label,13,MUTED),null,true,()->actions.chooseHandler(action,()->fillSelectionSlots(slots))));
        }
        TextView hint=text(getString(R.string.text_selection_help),14,MUTED);
        hint.setPadding(0,dp(8),0,dp(14));
        slots.addView(hint);
        LinearLayout groups=new LinearLayout(this);
        groups.setOrientation(LinearLayout.VERTICAL);
        slots.addView(groups);
        Runnable refresh=()->fillSelectionSlots(slots);
        TextActionDrag drag=new TextActionDrag(this,scroll,groups,actions,refresh);
        addActionGroup(groups,actions,TextActions.Place.PANEL,actions.pinned,drag,refresh);
        addActionGroup(groups,actions,TextActions.Place.MORE,actions.overflowItems(),drag,refresh);
        addActionGroup(groups,actions,TextActions.Place.HIDDEN,actions.hiddenItems(),drag,refresh);
        divider(slots);
        TextView reset=text(getString(R.string.text_selection_reset),15,GREEN);
        reset.setGravity(Gravity.CENTER);
        reset.setMinHeight(dp(52));
        reset.setOnClickListener(v->{TextActions.reset(this);fillSelectionSlots(slots);});
        ripple(reset);
        slots.addView(reset,new LinearLayout.LayoutParams(-1,-2));
    }
    private void addActionGroup(LinearLayout slots,TextActions actions,TextActions.Place place,java.util.List<TextActions.Item> items,
                                TextActionDrag drag,Runnable refresh){
        TextView label=text(getString(place.label),14,GREEN);
        label.setPadding(0,dp(12),0,dp(4));
        if(items.isEmpty()){
            label.setText(getString(R.string.text_selection_empty,getString(place.label)));
            label.setMinHeight(dp(56));
        }
        slots.addView(label);
        drag.group(label,place);
        for(TextActions.Item item:items){
            TextView name=text(item.label,16,INK);
            name.setGravity(Gravity.CENTER_VERTICAL);
            name.setMinHeight(dp(48));
            name.setPaddingRelative(dp(8),dp(6),dp(8),dp(6));
            name.setCompoundDrawablePadding(dp(16));
            Drawable icon=item.icon(this,appearance.accent);
            icon.setBounds(0,0,dp(24),dp(24));
            name.setCompoundDrawablesRelative(icon,null,null,null);
            LinearLayout row=new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(name,new LinearLayout.LayoutParams(0,-2,1));
            row.setOnClickListener(v->actions.configure(item,refresh));
            row.setFocusable(true);
            row.setContentDescription(item.label);
            ripple(name);
            ImageView grip=new ImageView(this);
            grip.setScaleType(ImageView.ScaleType.CENTER);
            grip.setImageResource(R.drawable.selection_grip);
            grip.setColorFilter(appearance.muted);
            grip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.addView(grip,new LinearLayout.LayoutParams(dp(48),dp(48)));
            drag.attach(row,grip,place,item);
            slots.addView(row,new LinearLayout.LayoutParams(-1,-2));
        }
    }
    private ImageButton zoneReset;
    private void addTapSettings(){
        choice(R.string.tap_zone_layout,"tapZones",TAP_LABELS,TAP_MODES);
        divider(list);
        String label=getString(R.string.tap_zone_width);
        ImageButton reset=resetButton(label);
        LinearLayout heading=new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(text(label,16,INK),new LinearLayout.LayoutParams(0,-2,1));
        heading.addView(reset,new LinearLayout.LayoutParams(dp(48),dp(48)));
        list.addView(heading);
        tapZoneEditor=new TapZoneEditor(this,settings,defaults,()->{
            setResetEnabled(reset,!tapZoneEditor.isDefault());
            updatePreview();
        });
        setResetEnabled(reset,!tapZoneEditor.isDefault());
        reset.setOnClickListener(v->tapZoneEditor.reset());
        zoneReset=reset;
        LinearLayout.LayoutParams fullWidth=new LinearLayout.LayoutParams(-1,-2);
        fullWidth.leftMargin=-list.getPaddingLeft();
        fullWidth.rightMargin=-list.getPaddingRight();
        list.setClipToPadding(false);
        list.addView(tapZoneEditor,fullWidth);
        screen.addView(tapZoneEditor.overlay(),new FrameLayout.LayoutParams(-1,-1));
        if(scrollable)toggle(R.string.fast_swipe_protection,"guard",false);
    }
    private void addThemeSchedule(){
        toggle(R.string.theme_schedule_enabled,ReadingThemeSchedule.ENABLED,false);
        scheduleTimes=new LinearLayout(this);
        scheduleTimes.setOrientation(LinearLayout.VERTICAL);
        list.addView(scheduleTimes,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout parent=list;
        list=scheduleTimes;
        addTimeRow(true);
        addTimeRow(false);
        hint(R.string.theme_schedule_hint);
        list=parent;
        updateScheduleRows();
    }
    private void addTimeRow(boolean dark){
        int label=dark?R.string.theme_dark_at:R.string.theme_light_at;
        TextView value=text(timeLabel(themeTime(dark)),13,MUTED);
        settingsRow(label,value,null,true,()->{
            int current=themeTime(dark);
            TimePickerDialog picker=new TimePickerDialog(menuContext(),(view,hour,minute)->{
                int time=hour*60+minute;
                if(time==themeTime(!dark)){
                    Toast.makeText(this,R.string.theme_schedule_different_times,Toast.LENGTH_SHORT).show();
                    return;
                }
                update(dark?ReadingThemeSchedule.DARK_AT:ReadingThemeSchedule.LIGHT_AT,time);
                value.setText(timeLabel(time));
            },current/60,current%60,DateFormat.is24HourFormat(this));
            picker.setTitle(label);
            picker.show();
        });
    }
    private int themeTime(boolean dark){
        return dark?ReadingThemeSchedule.darkAt(settings):ReadingThemeSchedule.lightAt(settings);
    }
    private String timeLabel(int minutes){
        java.text.DateFormat format=DateFormat.getTimeFormat(this);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new java.util.Date(minutes*60_000L));
    }
    private String scheduleLabel(){
        return ReadingThemeSchedule.enabled(settings)?getString(R.string.theme_schedule_range,timeLabel(themeTime(true)),
            timeLabel(themeTime(false))):getString(R.string.theme_schedule_off);
    }
    private void updateScheduleRows(){
        scheduleSummary.setText(scheduleLabel());
        if(scheduleTimes!=null)scheduleTimes.setVisibility(ReadingThemeSchedule.enabled(settings)?View.VISIBLE:View.GONE);
    }
    private boolean refreshScheduledTheme(){
        if(settings==null||!ReadingThemeSchedule.resolve(this,settings))return false;
        applyAppearance(settings);
        if(nightMode!=null){
            syncingNightMode=true;
            nightMode.setChecked(darkTheme(settings.optString("theme")));
            syncingNightMode=false;
        }
        return true;
    }
    @Override void onThemeClockChanged(){if(refreshScheduledTheme())updatePreview();}

    private void addPenSettings(){
        choice(R.string.pen_scrolling,"penScroll",PEN_LABELS,PEN_MODES);
        penSpeedRow=newSettingsList();
        penSpeedRow.setPadding(0,0,0,0);
        list.addView(penSpeedRow);
        int step=ReadingPen.HOLD_SPEED_STEP;
        slider(penSpeedRow,getString(R.string.pen_hold_speed),ReadingPen.MIN_HOLD_SPEED/step,ReadingPen.MAX_HOLD_SPEED/step,
            settings.optInt("penHoldSpeed",ReadingPen.DEFAULT_HOLD_SPEED)/step,
            progress->getString(R.string.pixels_per_second,progress*step),progress->update("penHoldSpeed",progress*step));
        penSpeedRow.addView(text(getString(R.string.pen_hold_reverse_hint),13,MUTED));
        penSensitivityRow=newSettingsList();
        penSensitivityRow.setPadding(0,0,0,0);
        list.addView(penSensitivityRow);
        int motionStep=ReadingPen.MOTION_SENSITIVITY_STEP;
        slider(penSensitivityRow,getString(R.string.pen_motion_sensitivity),ReadingPen.MIN_MOTION_SENSITIVITY/motionStep,
            ReadingPen.MAX_MOTION_SENSITIVITY/motionStep,settings.optInt("penMotionSensitivity",ReadingPen.DEFAULT_MOTION_SENSITIVITY)/motionStep,
            progress->progress*motionStep+"%",progress->update("penMotionSensitivity",progress*motionStep));
        updateControlVisibility();
    }

    private void heading(int label){
        TextView heading=text(getString(label),13,GREEN);
        themedText(heading,GREEN,Typeface.BOLD);
        heading.setPadding(0,dp(12),0,dp(2));
        if(Build.VERSION.SDK_INT>=28)heading.setAccessibilityHeading(true);
        list.addView(heading);
    }
    private void divider(LinearLayout parent){
        View line=new View(this);
        bindAppearance(line,a->line.setBackgroundColor(a.line));
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,dp(1));
        params.setMargins(0,dp(5),0,dp(5));
        parent.addView(line,params);
    }
    private void hint(int label){
        TextView hint=text(getString(label),14,MUTED);
        hint.setPadding(0,dp(10),0,dp(12));
        list.addView(hint);
    }
    private Switch toggle(int label,String key,boolean fallback){
        Switch control=new Switch(this);
        control.setText(label);
        themedSwitch(control);
        control.setMinHeight(dp(48));
        control.setChecked(settings.optBoolean(key,fallback));
        control.setOnCheckedChangeListener((v,checked)->update(key,checked));
        list.addView(control,new LinearLayout.LayoutParams(-1,-2));
        return control;
    }
    private void ripple(View target){
        bindAppearance(target,a->target.setBackground(new RippleDrawable(ColorStateList.valueOf(a.pressed),null,
            new android.graphics.drawable.ColorDrawable(Color.WHITE))));
    }
    private void settingsRow(int label,TextView value,View leading,boolean chevron,Runnable click){
        list.addView(makeSettingsRow(label,value,leading,chevron,click),new LinearLayout.LayoutParams(-1,-2));
    }
    private LinearLayout makeSettingsRow(int label,TextView value,View leading,boolean chevron,Runnable click){
        LinearLayout row=new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0,dp(7),0,dp(7));
        row.setMinimumHeight(dp(50));
        if(leading!=null){
            LinearLayout.LayoutParams swatch=new LinearLayout.LayoutParams(dp(32),dp(32));
            swatch.setMarginEnd(dp(12));
            row.addView(leading,swatch);
        }
        LinearLayout body=new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(text(getString(label),16,INK));
        if(value!=null)body.addView(value);
        row.addView(body,new LinearLayout.LayoutParams(0,-2,1));
        if(chevron){
            TextView arrow=text("›",23,MUTED);
            arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            arrow.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
            row.addView(arrow,new LinearLayout.LayoutParams(dp(22),-2));
        }
        row.setOnClickListener(v->click.run());
        row.setFocusable(true);
        if(Build.VERSION.SDK_INT>=28)row.setScreenReaderFocusable(true);
        ripple(row);
        return row;
    }
    private TextView navigationRow(int label,String current,Runnable click){
        TextView value=current==null?null:text(current,13,MUTED);
        settingsRow(label,value,null,true,click);
        return value;
    }
    private TextView pageRow(Page target){return navigationRow(target.title,"",()->openPage(target));}
    private String optionLabel(String key,int[] captions,String[] values){
        return getString(captions[indexOf(values,settings.optString(key))]);
    }
    private void choice(int label,String key,int[] captions,String[] values){
        String[] names=new String[captions.length];
        for(int i=0;i<names.length;i++)names[i]=getString(captions[i]);
        TextView value=text(optionLabel(key,captions,values),13,MUTED);
        settingsRow(label,value,null,true,()->{
            dialog().setTitle(label)
                .setSingleChoiceItems(names,indexOf(values,settings.optString(key)),(dialog,which)->{
                    update(key,values[which]);
                    value.setText(names[which]);
                    if("penScroll".equals(key)||"volumeKeys".equals(key))updateControlVisibility();
                    dialog.dismiss();
                }).show();
        });
    }
    private void refreshSummaries(){
        tapSummary.setText(optionLabel("tapZones",TAP_LABELS,TAP_MODES));
        returnSummary.setText(returnTimeLabel(settings.optInt("returnSeconds",defaults.optInt("returnSeconds"))));
        volumeSummary.setText(optionLabel("volumeKeys",VOLUME_LABELS,VOLUME_MODES));
        int assigned=0;
        for(String key:REMOTE_KEYS)if(ReadingButtons.Binding.read(settings,key)!=null)assigned++;
        remoteSummary.setText(assigned==0?getString(R.string.reading_remote_unassigned):
            getString(R.string.reading_remote_assigned,assigned));
        if(penSummary!=null)penSummary.setText(optionLabel("penScroll",PEN_LABELS,PEN_MODES));
        progressSummary.setText(optionLabel("progressDisplay",PROGRESS_LABELS,PROGRESS_MODES));
        boolean status=settings.optBoolean("hideStatusBar"),navigation=settings.optBoolean("hideNavigationBar");
        displaySummary.setText(status?(navigation?R.string.reading_bars_hidden:R.string.reading_status_hidden):
            (navigation?R.string.reading_navigation_hidden:R.string.reading_bars_visible));
    }
    private void addRemoteSettings(){
        hint(R.string.reading_remote_setup);
        for(int i=0;i<REMOTE_KEYS.length;i++){
            int index=i;
            TextView value=remoteValues[i]=text("",13,MUTED);
            value.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            bindAppearance(value,a->value.setTextColor(waitingForKey==index?a.accent:a.muted));
            LinearLayout row=new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(makeSettingsRow(REMOTE_ACTIONS[i],value,null,false,()->waitForRemoteKey(index)),
                new LinearLayout.LayoutParams(0,-2,1));
            Button action=remoteActions[i]=new Button(this,null,android.R.attr.borderlessButtonStyle);
            action.setAllCaps(false);
            action.setMinimumHeight(dp(48));
            themedText(action,GREEN,Typeface.NORMAL);
            action.setOnClickListener(v->{
                if(waitingForKey==index){waitForRemoteKey(-1);return;}
                update(REMOTE_KEYS[index],JSONObject.NULL);
                waitForRemoteKey(-1);
            });
            row.addView(action,new LinearLayout.LayoutParams(-2,-2));
            list.addView(row,new LinearLayout.LayoutParams(-1,-2));
            divider(list);
        }
        hint(scrollable?R.string.reading_remote_usage:R.string.reading_remote_page_usage);
        waitForRemoteKey(-1);
    }
    private void waitForRemoteKey(int index){
        waitingForKey=index;
        back.setContentDescription(getString(index>=0?R.string.cancel:R.string.back_to_reading_settings));
        for(int i=0;i<REMOTE_KEYS.length;i++){
            ReadingButtons.Binding binding=ReadingButtons.Binding.read(settings,REMOTE_KEYS[i]);
            TextView value=remoteValues[i];
            Button action=remoteActions[i];
            boolean waiting=i==waitingForKey;
            value.setText(waiting?getString(R.string.reading_remote_waiting):
                binding==null?getString(R.string.reading_remote_unassigned):binding.label());
            repaint(value);
            action.setVisibility(waiting||binding!=null?View.VISIBLE:View.GONE);
            action.setText(waiting?R.string.cancel:R.string.reading_remote_clear_short);
            action.setContentDescription(waiting?getString(R.string.cancel):
                getString(R.string.reading_remote_clear_direction,getString(REMOTE_ACTIONS[i])));
        }
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        if(waitingForKey<0)return super.dispatchKeyEvent(event);
        ReadingButtons.Binding binding=ReadingButtons.Binding.from(event);
        if(binding==null)return super.dispatchKeyEvent(event);
        // Android can consume the initial key down to move focus out of touch mode.
        if(event.getAction()==KeyEvent.ACTION_UP&&!event.isCanceled()){
            int other=1-waitingForKey;
            if(binding.same(ReadingButtons.Binding.read(settings,REMOTE_KEYS[other]))){
                remoteValues[waitingForKey].setText(getString(R.string.reading_remote_already_assigned,getString(REMOTE_ACTIONS[other])));
            }else{
                update(REMOTE_KEYS[waitingForKey],binding.options());
                waitForRemoteKey(-1);
            }
        }
        return true;
    }
    private void action(String title,Runnable run){
        Button button=new Button(this);
        button.setAllCaps(false);
        button.setText(title);
        themedText(button,INK,Typeface.NORMAL);
        bindAppearance(button,a->button.setBackgroundTintList(ColorStateList.valueOf(a.control)));
        button.setOnClickListener(v->run.run());
        list.addView(button,new LinearLayout.LayoutParams(-1,dp(48)));
    }

    private JSONArray entries(String key){return catalog.optJSONArray(key);}

    private static final class Background {
        final String id,name;
        final Integer color;
        final String texture;
        Background(String id,String name,Integer color,String texture){
            this.id=id;this.name=name;this.color=color;this.texture=texture;
        }
    }
    private static String themeKey(boolean dark){return dark?"nightTheme":"dayTheme";}
    private static String solidPrefix(boolean dark){return dark?"color-night-":"color-day-";}
    private boolean darkTheme(String id){
        if(id.startsWith("custom-dark-")||id.startsWith(solidPrefix(true)))return true;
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
                Color.parseColor(option.optString("color")),option.optString("texture")));
        }
        for(ReadingMedia.Entry custom:ReadingMedia.entries(this,ReadingMedia.BACKGROUND))
            if(custom.id.startsWith("custom-dark-")==dark)result.add(new Background(custom.id,custom.name,null,""));
        String current=settings.optString(themeKey(dark));
        if(current.matches(solidPrefix(dark)+"[a-f0-9]{6}")){
            String hex="#"+current.substring(solidPrefix(dark).length());
            result.add(new Background(current,solidLabel(hex),Color.parseColor(hex),""));
        }
        return result;
    }
    private String solidLabel(String hex){return getString(R.string.custom_color_value,hex.toUpperCase(Locale.ROOT));}
    private void backgroundRow(boolean dark){
        int title=dark?R.string.dark_background:R.string.light_background;
        TextView name=text("",13,MUTED);
        ImageView swatch=new ImageView(this);
        swatch.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        swatch.setScaleType(ImageView.ScaleType.FIT_XY);
        if(dark){nightBackground=name;nightSwatch=swatch;}
        else{dayBackground=name;daySwatch=swatch;}
        bindAppearance(swatch,a->updateBackgroundRow(dark));
        updateBackgroundRow(dark);
        settingsRow(title,name,swatch,true,()->showBackgrounds(getString(title),dark));
    }
    private void updateBackgroundRow(boolean dark){
        List<Background> available=backgrounds(dark);
        Background current=available.get(backgroundIndex(available,dark));
        (dark?nightBackground:dayBackground).setText(current.name);
        (dark?nightSwatch:daySwatch).setImageDrawable(backgroundSwatch(current));
    }
    private int backgroundIndex(List<Background> available,boolean dark){
        String target=settings.optString(themeKey(dark),defaults.optString(themeKey(dark)));
        for(int i=0;i<available.size();i++)if(available.get(i).id.equals(target))return i;
        return 0;
    }
    private void showBackgrounds(String title,boolean dark){
        List<Background> available=backgrounds(dark);
        ArrayAdapter<Background> rows=new ArrayAdapter<Background>(this,android.R.layout.select_dialog_item,available){
            @Override public View getView(int position,View previous,ViewGroup parent){
                TextView label=(TextView)super.getView(position,previous,parent);
                Background option=getItem(position);
                boolean selected=option.id.equals(settings.optString(themeKey(dark),defaults.optString(themeKey(dark))));
                Drawable swatch=backgroundSwatch(option);
                swatch.setBounds(0,0,dp(32),dp(32));
                label.setText(option.name+(selected?"  ✓":""));
                label.setContentDescription(selected?getString(R.string.selected_option,option.name):option.name);
                label.setCompoundDrawablePadding(dp(10));
                label.setCompoundDrawablesRelative(swatch,null,null,null);
                return label;
            }
        };
        AlertDialog picker=dialog().setTitle(title).setAdapter(rows,(dialog,i)->{
            Background option=rows.getItem(i);
            selectBackground(option.id,dark);
        }).setNeutralButton(getString(R.string.custom_color_action),(dialog,which)->
                pickSolidColor(dark,available.get(backgroundIndex(available,dark)).color))
            .setPositiveButton(getString(R.string.import_background),(dialog,which)->pick(dark?PICK_NIGHT_BACKGROUND:PICK_DAY_BACKGROUND))
            .setNegativeButton(getString(R.string.cancel),null).show();
        picker.getListView().setOnItemLongClickListener((parent,view,position,id)->{
            Background option=rows.getItem(position);
            boolean customColor=option.id.matches(solidPrefix(dark)+"[a-f0-9]{6}");
            if(importing||!customColor&&!ReadingMedia.isCustom(ReadingMedia.BACKGROUND,option.id))return false;
            confirmCustomRemoval(option.name,()->{
                if(!customColor&&!removeCustomCopy(ReadingMedia.BACKGROUND,option.id))return;
                backgroundThumbnails.remove(option.id);
                String key=themeKey(dark),fallback=defaults.optString(key);
                styles.forgetAsset(key,option.id,fallback);
                if(option.id.equals(settings.optString(key)))update(key,fallback);
                if(option.id.equals(settings.optString("theme")))update("theme",fallback);
                updateBackgroundRow(dark);
                persistOptions();
                rows.remove(option);
            });
            return true;
        });
    }
    private Drawable backgroundSwatch(Background option){
        int base=option.color==null?appearance.paper:option.color;
        if(!option.texture.isEmpty()){
            Bitmap bitmap=backgroundThumbnails.computeIfAbsent(option.id,id->ReadingAppearance.loadTexture(this,option.texture));
            if(bitmap!=null)return imageSwatch(bitmap,base);
        }
        if(option.color!=null)return colorSwatch(option.color);
        Bitmap bitmap=backgroundThumbnails.computeIfAbsent(option.id,id->{
            BitmapFactory.Options thumbnail=new BitmapFactory.Options();
            thumbnail.inSampleSize=8;
            return BitmapFactory.decodeFile(ReadingMedia.file(this,ReadingMedia.BACKGROUND,id).getAbsolutePath(),thumbnail);
        });
        return bitmap==null?colorSwatch(base):imageSwatch(bitmap,base);
    }

    private Drawable imageSwatch(Bitmap bitmap,int base){
        int radius=dp(5),stroke=dp(1),line=appearance.line;
        return new Drawable(){
            private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
            private final RectF area=new RectF();
            private final BitmapShader image=new BitmapShader(bitmap,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
            private int alpha=255;
            @Override protected void onBoundsChange(Rect bounds){
                area.set(bounds);
                area.inset(stroke/2f,stroke/2f);
                float scale=Math.max(area.width()/bitmap.getWidth(),area.height()/bitmap.getHeight());
                Matrix matrix=new Matrix();
                matrix.setScale(scale,scale);
                matrix.postTranslate(area.centerX()-bitmap.getWidth()*scale/2,area.centerY()-bitmap.getHeight()*scale/2);
                image.setLocalMatrix(matrix);
            }
            @Override public void draw(Canvas canvas){
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(null);
                paint.setColor(base);
                paint.setAlpha(alpha);
                canvas.drawRoundRect(area,radius,radius,paint);
                paint.setShader(image);
                canvas.drawRoundRect(area,radius,radius,paint);
                paint.setShader(null);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(stroke);
                paint.setColor(line);
                paint.setAlpha(alpha);
                canvas.drawRoundRect(area,radius,radius,paint);
            }
            @Override public void setAlpha(int alpha){this.alpha=alpha;invalidateSelf();}
            @Override public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);invalidateSelf();}
            @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
        };
    }
    private GradientDrawable colorSwatch(int color){
        GradientDrawable swatch=new GradientDrawable();
        swatch.setColor(color);
        swatch.setCornerRadius(dp(5));
        swatch.setStroke(dp(1),appearance.line);
        return swatch;
    }
    private void pickSolidColor(boolean dark,Integer selected){
        pickColor(R.string.custom_background_color,selected==null?appearance.paper:selected,
            value->selectBackground(solidPrefix(dark)+value,dark),null);
    }
    private void textColorRow(boolean dark){
        String key=dark?"textColorNight":"textColorDay";
        int title=dark?R.string.night_text_color:R.string.day_text_color;
        TextView value=text(textColorLabel(key),13,MUTED);
        Runnable automatic=()->{
            update(key,JSONObject.NULL);
            value.setText(textColorLabel(key));
            persistOptions();
        };
        LinearLayout row=makeSettingsRow(title,value,null,true,()->{
            String saved=settings.optString(key,"");
            int current=saved.matches("#[a-fA-F0-9]{6}")?Color.parseColor(saved):bookInk(dark);
            pickColor(title,current,hex->{
                update(key,"#"+hex);
                value.setText(textColorLabel(key));
            },settings.isNull(key)?null:automatic);
        });
        row.setOnLongClickListener(v->{
            String saved=settings.optString(key,"");
            if(!saved.matches("#[a-fA-F0-9]{6}"))return false;
            confirmCustomRemoval(solidLabel(saved),automatic);
            return true;
        });
        list.addView(row,new LinearLayout.LayoutParams(-1,-2));
    }
    private String textColorLabel(String key){
        String value=settings.optString(key,"");
        return value.matches("#[a-fA-F0-9]{6}")?value.toUpperCase(Locale.ROOT):getString(R.string.automatic_text_color);
    }
    private int bookInk(boolean dark){
        if(darkTheme(settings.optString("theme"))==dark)return appearance.ink;
        JSONObject options=new JSONObject();
        try{options.put("theme",settings.optString(themeKey(dark),defaults.optString(themeKey(dark))));}
        catch(JSONException e){throw new IllegalStateException(e);}
        return ReadingAppearance.read(this,options,null).ink;
    }
    private void pickColor(int title,int selected,Consumer<String> apply,Runnable automatic){
        LinearLayout controls=new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(24),dp(8),dp(24),0);
        View swatch=new View(this);
        controls.addView(swatch,new LinearLayout.LayoutParams(-1,dp(48)));
        EditText hex=new EditText(this);
        hex.setSingleLine(true);
        hex.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        hex.setFilters(new InputFilter[]{new InputFilter.LengthFilter(7)});
        hex.setHint("#RRGGBB");
        hex.setContentDescription(getString(R.string.color_hex));
        controls.addView(hex,new LinearLayout.LayoutParams(-1,-2));
        String[] labels={getString(R.string.red),getString(R.string.green),getString(R.string.blue)};
        SeekBar[] channels=new SeekBar[labels.length];
        for(int i=0;i<labels.length;i++){
            controls.addView(text(labels[i],13,MUTED));
            SeekBar channel=channels[i]=new SeekBar(this);
            channel.setContentDescription(labels[i]);
            channel.setMax(255);
            controls.addView(channel,new LinearLayout.LayoutParams(-1,dp(37)));
            channel.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                @Override public void onProgressChanged(SeekBar bar,int value,boolean fromUser){
                    if(fromUser)hex.setText(String.format(Locale.ROOT,"#%02X%02X%02X",
                        channels[0].getProgress(),channels[1].getProgress(),channels[2].getProgress()));
                }
                @Override public void onStartTrackingTouch(SeekBar bar){}
                @Override public void onStopTrackingTouch(SeekBar bar){}
            });
        }
        ScrollView scroll=new ScrollView(this);
        scroll.addView(controls);
        android.app.AlertDialog.Builder builder=dialog().setTitle(title).setView(scroll)
            .setNegativeButton(getString(R.string.cancel),null).setPositiveButton(getString(R.string.apply),(dialog,which)->
                apply.accept(normalizedHex(hex.getText()).toLowerCase(Locale.ROOT)));
        if(automatic!=null)builder.setNeutralButton(R.string.automatic_text_color,(dialog,which)->automatic.run());
        android.app.AlertDialog picker=builder.show();
        picker.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
            |android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        hex.addTextChangedListener(new TextWatcher(){
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count){
                String value=normalizedHex(s);
                boolean valid=value.matches("[a-fA-F0-9]{6}");
                picker.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setEnabled(valid);
                if(!valid)return;
                int color=Color.parseColor("#"+value);
                swatch.setBackground(colorSwatch(color));
                channels[0].setProgress(Color.red(color));
                channels[1].setProgress(Color.green(color));
                channels[2].setProgress(Color.blue(color));
            }
            @Override public void afterTextChanged(Editable editable){}
        });
        hex.setText(String.format(Locale.ROOT,"#%06X",selected&0xffffff));
    }
    private static String normalizedHex(CharSequence text){return text.toString().trim().replaceFirst("^#","");}
    private void selectBackground(String id,boolean dark){
        update(themeKey(dark),id);
        if(darkTheme(settings.optString("theme"))==dark)update("theme",id);
        updateBackgroundRow(dark);
    }

    private String fontLabel(){
        String face=settings.optString("face","sans");
        JSONArray stock=entries("fonts");
        for(int i=0;i<stock.length();i++){
            JSONObject row=stock.optJSONObject(i);
            if(face.equals(row.optString("legacy",null)))
                return getString(R.string.font_pending_selection,row.optString("name"));
            if(face.equals(row.optString("id")))return row.optString("name");
        }
        for(ReadingMedia.Entry font:ReadingMedia.entries(this,ReadingMedia.FONT))
            if(font.id.equals(face))return font.name;
        return stock.optJSONObject(0).optString("name");
    }
    private void showFonts(){
        if(fontPicker!=null&&fontPicker.isShowing())return;
        List<ReadingMedia.Entry> available=new ArrayList<>();
        JSONArray stock=entries("fonts");
        available.add(new ReadingMedia.Entry("",getString(R.string.system_fonts)));
        for(int i=0;i<stock.length();i++){
            JSONObject row=stock.optJSONObject(i);
            ReadingMedia.Entry font=new ReadingMedia.Entry(row.optString("id"),row.optString("name"));
            if(!ReadingFonts.isCatalogId(font.id))available.add(font);
        }
        addFontGroup(available,ReadingMedia.entries(this,ReadingMedia.FONT),R.string.imported_fonts);
        String[] groups={"serif","sans","mono"};
        int[] titles={R.string.serif_fonts,R.string.sans_fonts,R.string.monospace_fonts};
        for(int group=0;group<groups.length;group++){
            List<ReadingMedia.Entry> fonts=new ArrayList<>();
            for(int i=0;i<stock.length();i++){
                JSONObject row=stock.optJSONObject(i);
                String id=row.optString("id");
                if(ReadingFonts.isCatalogId(id)&&groups[group].equals(row.optString("group")))
                    fonts.add(new ReadingMedia.Entry(id,row.optString("name")));
            }
            addFontGroup(available,fonts,titles[group]);
        }
        ArrayAdapter<ReadingMedia.Entry> rows=new ArrayAdapter<ReadingMedia.Entry>(this,0){
            @Override public boolean areAllItemsEnabled(){return false;}
            @Override public boolean isEnabled(int position){return !getItem(position).id.isEmpty();}
            @Override public int getViewTypeCount(){return 2;}
            @Override public int getItemViewType(int position){return isEnabled(position)?0:1;}
            @Override public View getView(int position,View previous,ViewGroup parent){
                ReadingMedia.Entry font=getItem(position);
                if(!isEnabled(position)){
                    TextView heading=text(font.name,13,GREEN);
                    themedText(heading,GREEN,Typeface.BOLD);
                    heading.setPaddingRelative(dp(22),dp(11),dp(18),dp(3));
                    if(Build.VERSION.SDK_INT>=28)heading.setAccessibilityHeading(true);
                    return heading;
                }
                LinearLayout row=new LinearLayout(ReadingSettingsActivity.this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPaddingRelative(dp(22),0,dp(10),0);
                boolean selected=font.id.equals(settings.optString("face"));
                View name=fontRowName(font,selected);
                int labelHeight=Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,28,getResources().getDisplayMetrics()));
                row.addView(name,new LinearLayout.LayoutParams(0,name instanceof ImageView?labelHeight:-2,1));
                row.addView(fontAction(fontStatus(font.id,selected)),new LinearLayout.LayoutParams(dp(48),dp(48)));
                return row;
            }
        };
        fontRows=rows;
        LinearLayout panel=new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setFocusableInTouchMode(true);
        EditText search=new EditText(this);
        search.setSingleLine(true);
        search.setHint(R.string.font_search);
        themedText(search,INK,Typeface.NORMAL);
        LinearLayout.LayoutParams input=new LinearLayout.LayoutParams(-1,-2);
        input.setMargins(dp(22),dp(8),dp(20),dp(4));
        panel.addView(search,input);
        ListView results=new ListView(this);
        results.setDivider(null);
        TextView empty=text(getString(R.string.font_search_empty),15,MUTED);
        themedText(empty,MUTED,Typeface.NORMAL);
        empty.setGravity(Gravity.CENTER);
        panel.addView(results,new LinearLayout.LayoutParams(-1,0,1));
        panel.addView(empty,new LinearLayout.LayoutParams(-1,0,1));
        results.setEmptyView(empty);
        results.setAdapter(rows);
        filterFonts(rows,available,"");
        search.addTextChangedListener(new TextWatcher(){
            @Override public void beforeTextChanged(CharSequence value,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence value,int start,int before,int count){
                filterFonts(rows,available,value.toString().trim().toLowerCase(Locale.ROOT));
                results.setSelection(0);
            }
            @Override public void afterTextChanged(Editable value){}
        });
        int height=Math.min(540,Math.max(108,getResources().getConfiguration().screenHeightDp-180));
        FrameLayout content=new FrameLayout(this);
        content.addView(panel,new FrameLayout.LayoutParams(-1,dp(height)));
        AlertDialog picker=dialog().setTitle(R.string.font).setView(content)
            .setNeutralButton(R.string.import_font,(dialog,which)->pick(PICK_FONT))
            .setPositiveButton(R.string.done,null).create();
        fontPicker=picker;
        // Check existing copies off the UI thread, once per opening of the picker.
        invalidFonts.clear();
        List<ReadingMedia.Entry> snapshot=new ArrayList<>(available);
        new Thread(()->{
            java.util.Set<String> bad=new java.util.HashSet<>();
            for(ReadingMedia.Entry font:snapshot){
                if(ReadingFonts.isCatalogId(font.id)&&ReadingMedia.file(this,ReadingMedia.FONT,font.id).isFile()
                    &&!ReadingFonts.installed(this,font.id))bad.add(font.id);
            }
            if(!bad.isEmpty())runOnUiThread(()->{
                if(picker!=fontPicker)return;
                invalidFonts.addAll(bad);
                rows.notifyDataSetChanged();
            });
        },"tapex-font-check").start();
        picker.setOnDismissListener(ignored->{
            if(fontPicker!=picker)return;
            fontRows=null;
            fontPicker=null;
        });
        results.setOnItemClickListener((parent,view,position,id)->{
            ReadingMedia.Entry font=rows.getItem(position);
            if(!ReadingFonts.isCatalogId(font.id)||ReadingFonts.installed(this,font.id))selectFont(picker,font);
            else if(downloadingFont==null)downloadFont(picker,font);
        });
        results.setOnItemLongClickListener((parent,view,position,id)->{
            ReadingMedia.Entry font=rows.getItem(position);
            if(importing||!ReadingMedia.isCustom(ReadingMedia.FONT,font.id))return false;
            confirmCustomRemoval(font.name,()->{
                if(!removeCustomCopy(ReadingMedia.FONT,font.id))return;
                styles.forgetAsset("face",font.id,defaults.optString("face","sans"));
                fontNameFaces.remove(font.id);
                if(font.id.equals(settings.optString("face"))){
                    update("face",defaults.optString("face","sans"));
                    fontName.setText(fontLabel());
                    persistOptions();
                }
                available.remove(font);
                filterFonts(rows,available,search.getText().toString().trim().toLowerCase(Locale.ROOT));
            });
            return true;
        });
        panel.requestFocus();
        picker.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN|
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        picker.show();
    }

    private void confirmCustomRemoval(String name,Runnable remove){
        dialog().setTitle(getString(R.string.delete_custom_item,name))
            .setNegativeButton(R.string.cancel,null)
            .setPositiveButton(R.string.delete,(confirmation,which)->remove.run()).show();
    }

    private boolean removeCustomCopy(String kind,String id){
        if(ReadingMedia.deleteCustom(this,kind,id))return true;
        Toast.makeText(this,R.string.delete_custom_item_failed,Toast.LENGTH_SHORT).show();
        return false;
    }

    private void addFontGroup(List<ReadingMedia.Entry> available,List<ReadingMedia.Entry> fonts,int title){
        if(fonts.isEmpty())return;
        available.add(new ReadingMedia.Entry("",getString(title)));
        available.addAll(fonts);
    }

    private View fontRowName(ReadingMedia.Entry font,boolean selected){
        if(ReadingFonts.isCatalogId(font.id)){
            Bitmap bitmap=fontNameImages.computeIfAbsent(font.id,key->{
                try(InputStream asset=getAssets().open("font-previews/"+key+".webp")){
                    return BitmapFactory.decodeStream(asset);
                }catch(IOException missing){return null;}
            });
            if(bitmap!=null){
                ImageView name=new ImageView(this);
                name.setImageBitmap(bitmap);
                name.setScaleType(ImageView.ScaleType.FIT_START);
                name.setContentDescription(font.name);
                bindAppearance(name,a->name.setImageTintList(ColorStateList.valueOf(selected?a.accent:a.ink)));
                return name;
            }
        }
        TextView name=text(font.name,20,selected?GREEN:INK);
        name.setSingleLine(false);
        name.setPadding(0,dp(8),0,dp(8));
        Typeface face=fontNameFaces.computeIfAbsent(font.id,key->ReadingAppearance.font(this,key));
        bindAppearance(name,a->{name.setTypeface(face);name.setTextColor(selected?a.accent:a.ink);});
        return name;
    }

    private View fontAction(int status){
        FrameLayout action=new FrameLayout(this);
        if(status==0)return action;
        FrameLayout.LayoutParams center=new FrameLayout.LayoutParams(dp(22),dp(22),Gravity.CENTER);
        if(status==R.string.font_downloading){
            ProgressBar progress=new ProgressBar(this,null,android.R.attr.progressBarStyleSmall);
            progress.setContentDescription(getString(status));
            bindAppearance(progress,a->progress.setIndeterminateTintList(ColorStateList.valueOf(a.accent)));
            action.addView(progress,center);
        }else{
            ImageView icon=new ImageView(this);
            int drawable=status==R.string.font_selected?R.drawable.font_selected:
                status==R.string.font_retry?R.drawable.library_refresh:R.drawable.font_download;
            icon.setImageResource(drawable);
            icon.setContentDescription(getString(status));
            bindAppearance(icon,a->icon.setImageTintList(ColorStateList.valueOf(a.accent)));
            action.addView(icon,center);
        }
        return action;
    }

    private static void filterFonts(ArrayAdapter<ReadingMedia.Entry> rows,List<ReadingMedia.Entry> available,String query){
        rows.setNotifyOnChange(false);
        rows.clear();
        ReadingMedia.Entry heading=null;
        for(ReadingMedia.Entry item:available){
            if(item.id.isEmpty()){heading=item;continue;}
            if(!item.name.toLowerCase(Locale.ROOT).contains(query))continue;
            if(heading!=null){rows.add(heading);heading=null;}
            rows.add(item);
        }
        rows.notifyDataSetChanged();
    }

    private int fontStatus(String id,boolean selected){
        if(!ReadingFonts.isCatalogId(id))return selected?R.string.font_selected:0;
        if(id.equals(downloadingFont))return R.string.font_downloading;
        if(invalidFonts.contains(id))return R.string.font_retry;
        if(ReadingMedia.file(this,ReadingMedia.FONT,id).isFile())return selected?R.string.font_selected:0;
        return id.equals(failedFont)?R.string.font_retry:R.string.font_download;
    }

    private void selectFont(AlertDialog picker,ReadingMedia.Entry font){
        if(picker!=fontPicker||!picker.isShowing()||font.id.equals(settings.optString("face")))return;
        update("face",font.id);
        fontName.setText(font.name);
        persistOptions();
        fontRows.notifyDataSetChanged();
    }

    private void downloadFont(AlertDialog picker,ReadingMedia.Entry font){
        downloadingFont=font.id;
        failedFont=null;
        fontRows.notifyDataSetChanged();
        Context context=getApplicationContext();
        new Thread(()->{
            boolean downloaded;
            try{
                ReadingFonts.download(context,font.id);
                downloaded=true;
            }catch(IOException|SecurityException failure){downloaded=false;}
            boolean success=downloaded;
            runOnUiThread(()->{
                downloadingFont=null;
                if(isDestroyed()||isFinishing())return;
                if(!success)failedFont=font.id;
                else invalidFonts.remove(font.id);
                if(success&&picker==fontPicker&&picker.isShowing()){
                    if(font.id.equals(settings.optString("face"))){
                        fontRows.notifyDataSetChanged();
                        if(preview!=null)preview.reload();
                        applyAppearance(settings);
                    }else selectFont(picker,font);
                    return;
                }
                if(fontRows!=null)fontRows.notifyDataSetChanged();
                if(!success&&picker==fontPicker&&picker.isShowing())
                    Toast.makeText(this,R.string.font_download_failed,Toast.LENGTH_SHORT).show();
            });
        },"tapex-font-download").start();
    }

    private void pick(int request){
        if(importing)return;
        Intent chooser=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(request==PICK_FONT?"*/*":"image/*");
        try{startActivityForResult(chooser,request);}
        catch(ActivityNotFoundException e){Toast.makeText(this,getString(R.string.file_picker_unavailable),Toast.LENGTH_SHORT).show();}
    }
    private void pickProfile(int request){
        if(importing)return;
        boolean export=request==EXPORT_PROFILE;
        Intent selector=new Intent(export?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip");
        if(export)selector.putExtra(Intent.EXTRA_TITLE,"tapex-backup.zip");
        try{startActivityForResult(selector,request);}
        catch(ActivityNotFoundException e){Toast.makeText(this,R.string.file_picker_unavailable,Toast.LENGTH_SHORT).show();}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==LibraryTransferActivity.RESULT_TRANSFER && result==RESULT_OK){finish();return;}
        if(result!=RESULT_OK||data==null)return;
        Uri uri=data.getData();
        if(uri==null)return;
        if(request==EXPORT_PROFILE||request==IMPORT_PROFILE){
            transferProfile(uri,request==EXPORT_PROFILE);
            return;
        }
        if(request!=PICK_FONT&&request!=PICK_DAY_BACKGROUND&&request!=PICK_NIGHT_BACKGROUND)return;
        boolean isFont=request==PICK_FONT;
        boolean dark=request==PICK_NIGHT_BACKGROUND;
        importing=true;
        new Thread(()->{
            ReadingMedia.Entry entry;
            try{entry=ReadingMedia.importFile(getApplicationContext(),isFont?ReadingMedia.FONT:ReadingMedia.BACKGROUND,uri,dark);}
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
                else selectBackground(entry.id,dark);
                persistOptions();
            });
        },"readex-media-import").start();
    }
    private void transferProfile(Uri uri,boolean export){
        importing=true;
        Context context=getApplicationContext();
        Toast.makeText(this,export?R.string.reading_profile_exporting:R.string.reading_profile_importing,Toast.LENGTH_SHORT).show();
        if(export){
            String snapshot=styles.local(styleKey)?savedOptions(context):settings.toString();
            String orientation=ReaderActivity.savedOrientation(context);
            ReadingBackup.exportState(context,records->new Thread(()->{
                try{
                    ReadingProfile.exportFile(context,uri,new JSONObject(snapshot),defaults,catalog,orientation,
                        new JSONObject(records==null?"null":records));
                    runOnUiThread(()->finishProfile(null,true,null));
                }catch(IOException|JSONException|SecurityException failure){
                    runOnUiThread(()->finishProfile(null,true,failure));
                }
            },"readex-profile-export").start());
            return;
        }
        new Thread(()->{
            try{
                ReadingProfile profile=ReadingProfile.importFile(context,uri,defaults,catalog);
                runOnUiThread(()->{
                    if(profile.readerRecords==null){finishProfile(profile,false,null);return;}
                    ReadingBackup.importState(context,profile.readerRecords,result->{
                        if(!"true".equals(result)){finishProfile(null,false,new IOException());return;}
                        new ReadingStatus(context).restoreBackup(profile.bookStatuses);
                        finishProfile(profile,false,null);
                    });
                });
            }catch(IOException|JSONException|SecurityException failure){
                runOnUiThread(()->finishProfile(null,false,failure));
            }
        },"readex-profile-import").start();
    }

    private void finishProfile(ReadingProfile profile,boolean export,Exception failure){
        importing=false;
        if(profile!=null)applyProfile(profile);
        if(isDestroyed()||isFinishing())return;
        if(failure!=null){
            int message=export?R.string.reading_profile_export_failed:R.string.reading_profile_invalid;
            if(failure instanceof ReadingProfile.MissingMedia)message=R.string.reading_profile_missing_media;
            Toast.makeText(this,message,Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this,export?R.string.reading_profile_exported:R.string.reading_profile_imported,Toast.LENGTH_SHORT).show();
    }
    private void applyProfile(ReadingProfile profile){
        for(String key:REMOTE_KEYS){
            try{profile.options.put(key,settings.optJSONObject(key)==null?JSONObject.NULL:settings.optJSONObject(key));}
            catch(JSONException e){throw new IllegalStateException(e);}
        }
        styles.disable(styleKey,settings);
        settings=profile.options;
        ReadingThemeSchedule.clearOverride(this);
        ReadingThemeSchedule.resolve(this,settings);
        persistOptions();
        ReaderActivity.storeOrientation(this,profile.orientation);
        if(!isDestroyed()&&!isFinishing())recreate();
    }
    private void restoreDefaults(){
        styles.disable(styleKey,settings);
        try{settings=new JSONObject(defaults.toString());}
        catch(JSONException e){throw new IllegalStateException(e);}
        ReadingThemeSchedule.clearOverride(this);
        persistOptions();
        ReadingBrightness.useSystemBrightness(this);
        TextActions.reset(this);
        ReaderActivity.resetOrientation(this);
        recreate();
    }
    private static int indexOf(String[] values,String target){
        for(int i=0;i<values.length;i++)if(values[i].equals(target))return i;
        return 0;
    }
    private void slider(String label,String key,int min,int max,int scale,String suffix){
        double fallback=defaults.optDouble(key);
        int initial=(int)Math.round(settings.optDouble(key,fallback)*scale);
        slider(list,label,min,max,initial,progress->valueLabel(progress,scale,suffix),
            progress->update(key,(double)progress/scale),(int)Math.round(fallback*scale));
    }
    private void slider(LinearLayout parent,String label,int min,int max,int initial,IntFunction<String> format,IntConsumer change){
        slider(parent,label,min,max,initial,format,change,null);
    }
    private void slider(LinearLayout parent,String label,int min,int max,int initial,IntFunction<String> format,
            IntConsumer change,Integer defaultProgress){
        LinearLayout heading=new LinearLayout(this);
        heading.setPadding(0,dp(8),0,0);
        heading.addView(text(label,16,INK),new LinearLayout.LayoutParams(0,-2,1));
        SeekBar bar=new SeekBar(this);
        bar.setContentDescription(label);
        bindAppearance(bar,a->{
            bar.setProgressTintList(ColorStateList.valueOf(a.accent));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(a.line));
            bar.setThumbTintList(ColorStateList.valueOf(a.accent));
        });
        bar.setMin(min);
        bar.setMax(max);
        bar.setProgress(initial);
        TextView value=text(format.apply(bar.getProgress()),13,MUTED);
        heading.addView(value);
        parent.addView(heading);
        LinearLayout track=new LinearLayout(this);
        track.setGravity(Gravity.CENTER_VERTICAL);
        track.addView(bar,new LinearLayout.LayoutParams(0,dp(48),1));
        ImageButton reset=defaultProgress==null?null:resetButton(label);
        if(reset!=null){
            track.addView(reset,new LinearLayout.LayoutParams(dp(48),dp(48)));
            setResetEnabled(reset,bar.getProgress()!=defaultProgress);
            reset.setOnClickListener(v->{
                bar.setProgress(defaultProgress);
                change.accept(bar.getProgress());
            });
        }
        parent.addView(track,new LinearLayout.LayoutParams(-1,-2));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar view,int progress,boolean fromUser){
                value.setText(format.apply(progress));
                if(reset!=null)setResetEnabled(reset,progress!=defaultProgress);
                if(fromUser)change.accept(progress);
            }
            public void onStartTrackingTouch(SeekBar view){}
            public void onStopTrackingTouch(SeekBar view){}
        });
    }
    private ImageButton resetButton(String label){
        ImageButton button=new ImageButton(this);
        button.setImageResource(R.drawable.reading_reset);
        button.setScaleType(ImageView.ScaleType.CENTER);
        String description=getString(R.string.reset_setting,label);
        button.setContentDescription(description);
        button.setTooltipText(description);
        ripple(button);
        bindAppearance(button,a->button.setImageTintList(ColorStateList.valueOf(a.accent)));
        return button;
    }
    private static void setResetEnabled(ImageButton button,boolean enabled){
        button.setEnabled(enabled);
        button.setAlpha(enabled?1f:.38f);
    }
    private String valueLabel(int progress,int scale,String suffix){
        if(progress%scale==0)return progress/scale+suffix;
        return String.format(getResources().getConfiguration().getLocales().get(0),"%.2f%s",(double)progress/scale,suffix);
    }
    private String returnTimeLabel(int seconds){
        if(seconds==0)return getString(R.string.off);
        if(seconds<60)return getString(R.string.short_seconds,seconds);
        int remainder=seconds%60;
        return getString(R.string.short_minutes,seconds/60)+(remainder==0?"":" "+getString(R.string.short_seconds,remainder));
    }
    private void updateControlVisibility(){
        if(volumeHold!=null)volumeHold.setVisibility(!"system".equals(settings.optString("volumeKeys"))?
            View.VISIBLE:View.GONE);
        if(penSpeedRow!=null)penSpeedRow.setVisibility("hold".equals(settings.optString("penScroll"))?View.VISIBLE:View.GONE);
        if(penSensitivityRow!=null)penSensitivityRow.setVisibility("motion".equals(settings.optString("penScroll"))?View.VISIBLE:View.GONE);
    }
    private void update(String key,Object value){
        try{settings.put(key,value);}
        catch(JSONException e){throw new IllegalArgumentException(e);}
        if("theme".equals(key)||"face".equals(key))applyAppearance(settings);
        if("hideStatusBar".equals(key)||"hideNavigationBar".equals(key))previewBars();
        if("tapZones".equals(key)&&tapZoneEditor!=null){
            tapZoneEditor.setScheme(settings.optString(key));
            setResetEnabled(zoneReset,!tapZoneEditor.isDefault());
        }
        if(ReadingThemeSchedule.ENABLED.equals(key)||ReadingThemeSchedule.DARK_AT.equals(key)||ReadingThemeSchedule.LIGHT_AT.equals(key)){
            ReadingThemeSchedule.clearOverride(this);
            refreshScheduledTheme();
            updateScheduleRows();
        }
        updatePreview();
    }
    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);
        if(settings!=null)state.putString(OPTIONS,settings.toString());
        state.putInt(SETTINGS_TAB,selectedSection);
        if(page==null)tabScroll[selectedSection]=scroll.getScrollY();
        else{
            state.putString("settings-page",page.name());
            state.putInt("settings-page-scroll",scroll.getScrollY());
        }
        state.putIntArray("settings-scroll",tabScroll);
    }
    @Override protected void onPause(){
        if(speechPreview!=null)speechPreview.stop();
        if(tapZoneEditor!=null)tapZoneEditor.overlay().setVisibility(View.INVISIBLE);
        if(waitingForKey>=0)waitForRemoteKey(-1);
        if(settings!=null&&styles!=null)persistOptions();
        super.onPause();
    }
    @Override protected void onResume(){
        super.onResume();
        onThemeClockChanged();
        if(page==Page.DISPLAY)previewBars();
    }
    @Override protected void onDestroy(){
        if(speechDialog!=null)speechDialog.dismiss();
        if(fontPicker!=null)fontPicker.dismiss();
        if(preview!=null){preview.destroy();preview=null;}
        super.onDestroy();
    }
}
