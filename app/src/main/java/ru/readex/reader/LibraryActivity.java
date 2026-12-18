package ru.readex.reader;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.provider.DocumentsContract;
import android.text.*;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;
import org.json.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.text.Collator;

public class LibraryActivity extends Surface {
    static final String PREFERENCES="LibraryActivity";
    private static final int PICK=20, ACCESS=21, READ_BOOK=22, PICK_EXCLUDED_FOLDER=23, EXPORT_NOTES=24, PICK_BOOK_FOLDER=25, TRANSFER=26, PICK_REPLACEMENT=27;
    private static final String CHANGE_LAUNCHER_ICON="change-launcher-icon";
    private static final int CATALOG_REVISION=5;
    private static final int GUIDED_DELETES=3;
    private static final long PASSIVE_SCAN_INTERVAL=60_000;
    private static final int COLLECTION_ANIMATION_MS=115;
    private static final int[] SORT_OPTIONS={R.string.recent,R.string.by_title,R.string.by_author,R.string.by_file_date,R.string.by_added_date};
    private enum StartScreen {
        LAST(R.string.last_screen), LIBRARY(R.string.library), BOOK(R.string.last_book), PROGRESS(R.string.in_progress);
        final int label;
        StartScreen(int label){this.label=label;}
    }
    private StartScreen startScreen(){
        String saved=getPreferences(0).getString("start-screen",null);
        for(StartScreen option:StartScreen.values())if(option.name().equals(saved))return option;
        return StartScreen.LAST;
    }
    private enum LibraryMode {
        DETAILS(R.string.library_view_details), COVERS(R.string.library_view_covers), COMPACT(R.string.library_view_compact);
        final int label;
        LibraryMode(int label){this.label=label;}
        static LibraryMode read(String value){
            for(LibraryMode mode:values())if(mode.name().equals(value))return mode;
            return DETAILS;
        }
    }
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final ExecutorService shareWorker=Executors.newSingleThreadExecutor();
    private final ExecutorService sampleWorker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable passiveScan=this::runPassiveScan;
    private boolean typing,scrollingBooks;
    private final Runnable applySearch=()->{
        if(typing&&!scrollingBooks)filterFromInput();
    };
    private void filterFromInput(){
        filter();
        list.setSelection(0);
    }
    private long transferRevision;
    private List<Book> catalog=new ArrayList<>(), shown=new ArrayList<>();
    private final List<LibraryRow> topLevelRows=new ArrayList<>();
    private final List<LibraryRow> libraryRows=new ArrayList<>();
    private final Map<String,List<Book>> rowFiles=new HashMap<>();
    private final Map<String,Book> sourceBooks=new HashMap<>();
    private final LinkedHashMap<String,Book> opened=new LinkedHashMap<>();
    private Map<String,String> openedCopies=Collections.emptyMap();
    private int copyRequest;
    private static final int PICK_COVER=28;
    private CoverEdit coverEdit;
    private EditText query;
    private TextView headingTitle,status,empty,selectionTitle;
    private LaunchScreen openingBook;
    private Button firstScan;
    private AlertDialog firstFormats;
    private View emptyActions;
    private ImageButton librarySettings,sortButton,backButton,shareSelectionButton,selectionMenu;
    private View updateBadge;
    private PackageInfo installedApp;
    private boolean websiteUpdates;
    private final SharedPreferences.OnSharedPreferenceChangeListener updateChanged=(prefs,key)->{
        if(AppUpdates.LATEST_CODE.equals(key))syncUpdateBadge();
    };
    private ListView list;
    private LibraryRefreshLayout refreshLayout;
    private LinearLayout heading,selectionBar;
    private int sortOrder;
    enum StatusFilter {
        ALL(R.string.filter_all), NEW(R.string.filter_new), READING(R.string.in_progress), FINISHED(R.string.filter_finished);
        final int label;
        StatusFilter(int label){this.label=label;}
        boolean accepts(int progress){
            switch(this){
                case NEW:return progress<0;
                case READING:return progress>=0&&progress<100;
                case FINISHED:return progress>=100;
                default:return true;
            }
        }
    }
    private SmartShelves smart;
    private LibraryFolders smartFolders;
    private StatusFilter parentStatus=StatusFilter.ALL;
    private StatusFilter statusFilter=StatusFilter.ALL;
    private boolean filtered(){return statusFilter!=StatusFilter.ALL;}
    private boolean filterByProgress(){
        if(progressShelf()||filtered()||SmartShelves.isSmart(shelfKey))return true;
        if(inLibrary())for(SmartShelves.Rule rule:smart.rules.values())
            if(rule.pinned&&(rule.status!=StatusFilter.ALL||rule.days>0))return true;
        return false;
    }
    private void setStatusFilter(StatusFilter value){
        if(value==statusFilter)return;
        statusFilter=value;
        filter();
        list.setSelection(0);
    }
    private void chooseStatus(){
        hideKeyboard();query.clearFocus();
        PopupMenu menu=new PopupMenu(menuContext(),status,Gravity.END);
        SmartShelves.Rule active=smart.rules.get(shelfKey);
        if(active==null||active.status==StatusFilter.ALL)for(StatusFilter value:StatusFilter.values()){
            menu.getMenu().add(1,value.ordinal(),value.ordinal(),menuLabel(getString(value.label)))
                .setChecked(value==statusFilter).setOnMenuItemClickListener(item->{setStatusFilter(value);return true;});
        }
        menu.getMenu().setGroupCheckable(1,true,true);
        if(!selecting()){
            if(active!=null){
                menu.getMenu().add(2,0,10,menuLabel(getString(R.string.smart_edit)))
                    .setOnMenuItemClickListener(item->{editSmart(active);return true;});
            }else if(inLibrary()){
                android.view.Menu target=menu.getMenu();
                if(!smart.rules.isEmpty())target=target.addSubMenu(2,0,10,menuLabel(getString(R.string.smart_shelves)));
                target.add(2,0,10,menuLabel(getString(searching||filtered()?R.string.smart_save:R.string.smart_create)))
                    .setOnMenuItemClickListener(item->{editSmart(null);return true;});
                for(SmartShelves.Rule rule:smart.rules.values())
                    target.add(2,0,11,menuLabel(rule.name)).setOnMenuItemClickListener(item->{openSmart(rule);return true;});
            }
        }
        menu.show();
    }
    private LibraryMode libraryMode;
    private int coverColumns;
    private boolean sortDescending;
    private CatalogRules rules;
    private ExclusionEditor exclusions;
    private BookAdapter adapter;
    private CoverLoader covers;
    private LibraryShelves shelves;
    private BookEdits bookEdits;
    private ReadingSession readingSession;
    private Book missingReading;
    private static final int PICK_EDITION=82;
    private Book editionSource;
    private EditionSession editionSession;
    private boolean pickingReplacement;
    private ReadingStatus readingStatus;
    private WinterDecor winter;
    private BookTreeSources bookFolders;
    private final Runnable refreshStatus=()->{
        if(adapter==null||isDestroyed())return;
        if(filterByProgress())filter();else adapter.notifyDataSetChanged();
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener readingStatusChanged=(prefs,key)->{
        // A batch edit emits several preference notifications for every book.
        main.removeCallbacks(refreshStatus);
        main.post(refreshStatus);
    };
    private int openRequest;
    private String missingShortcut;
    private Intent pendingShortcut;
    private boolean readerInFlight;
    private final Map<String,Boolean> searchExpansion=new HashMap<>();
    private String expansionQuery="";
    private final Set<String> selection=new LinkedHashSet<>();
    private int collectionAnimation;
    private String libraryQuery="";
    private String shelfKey,shelfTitle;
    private LibraryFolders folderIndex;
    private String folderPath="";
    private List<LibraryFolders.Row> folders=Collections.emptyList();
    private final Map<String,LibraryAnchor> folderAnchors=new HashMap<>();
    private boolean browsingFolders(){return "folders".equals(shelfKey);}
    private LinearLayout libraryTools;
    private TextView shelfLabel;
    private Button randomBook;
    private final Map<String,Integer> queueNumbers=new HashMap<>();
    private LibraryAnchor libraryAnchor;
    private boolean archiveScope, deleting, showCopies, groupSeries, groupShelves, searching;
    private boolean scanning,indexed,scanProgress,catalogReady,resumed,rescanRequested,downloadsChanged,entryScanPending;
    private boolean openedOrderChanged,sharing;
    private String pendingNextVolume;
    private String pendingNotesFile;
    private FileObserver downloadsObserver;
    private String error="";
    private BookIndex.Report scanReport=new BookIndex.Report();
    private Button selectAll;
    private ImageButton selectionBack;

    @Override public SharedPreferences getPreferences(int mode){
        // Launcher aliases share the preferences stored under the original activity name.
        return getSharedPreferences(PREFERENCES,mode);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        // Also handle upgrades where Android did not deliver MY_PACKAGE_REPLACED.
        BookTreeSources.retireScheduledBackup(this);
        if(state!=null)pendingNotesFile=state.getString("notes-file");
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::leaveLibrary);
        covers=new CoverLoader(this);
        shelves=new LibraryShelves(this);
        smart=new SmartShelves(getPreferences(0));
        transferRevision=LibraryTransfer.revision(this);
        bookEdits=new BookEdits(this);
        readingSession=new ReadingSession(this);
        readingStatus=new ReadingStatus(this);
        bookFolders=new BookTreeSources(this);
        rules=CatalogRules.load(this);
        sortOrder=Math.max(0,Math.min(SORT_OPTIONS.length-1,getPreferences(0).getInt("sort",0)));
        sortDescending=getPreferences(0).getBoolean("sort-descending",defaultDescending(sortOrder));
        showCopies=getPreferences(0).getBoolean("show-copies",false);
        groupSeries=getPreferences(0).getBoolean("group-series",true);
        groupShelves=getPreferences(0).getBoolean("group-shelves",true);
        libraryMode=LibraryMode.read(getPreferences(0).getString("library-view",null));
        coverColumns=coverColumns(dp(getResources().getConfiguration().screenWidthDp));
        Set<Uri> readableUris=BookTreeSources.readGrants(getContentResolver());
        Book lastOpened=null;
        try {
            JSONArray a=new JSONArray(getPreferences(0).getString("opened","[]"));
            for(int i=0;i<a.length();i++) {
                Book b=Book.read(a.getJSONArray(i));
                if(i==0)lastOpened=b;
                if(b.isDocument()?BookTreeSources.canRead(readableUris,Uri.parse(b.location)):!hasAccess()||new File(b.location).isFile())
                    opened.putIfAbsent(b.identity,b);
            }
        } catch(JSONException ignored) {}
        indexed=getPreferences(0).getBoolean("indexed",false);
        FrameLayout root=new FrameLayout(this);
        LinearLayout shell=new LinearLayout(this);shell.setOrientation(1);
        winter=new WinterDecor(this,shell);
        root.addView(winter,new FrameLayout.LayoutParams(-1,-1));
        root.addView(shell,new FrameLayout.LayoutParams(-1,-1));
        openingBook=openingBookScreen();
        openingBook.setVisibility(View.GONE);
        root.addView(openingBook,new FrameLayout.LayoutParams(-1,-1));
        mount(root);
        LinearLayout page=new LinearLayout(this); page.setOrientation(1); page.setPadding(0,dp(3),0,0);
        shell.addView(page,-1,-1);
        FrameLayout topBar=new FrameLayout(this);
        heading=new LinearLayout(this);heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setPadding(0,0,0,dp(4));
        backButton=iconButton(R.drawable.library_back,getString(R.string.back_to_library),this::leaveScope);
        backButton.setVisibility(View.GONE);
        LinearLayout.LayoutParams backBox=new LinearLayout.LayoutParams(dp(44),dp(44));
        backBox.rightMargin=dp(8);heading.addView(backButton,backBox);
        headingTitle=label(getString(R.string.library),26,INK);themedText(headingTitle,INK,Typeface.BOLD);
        headingTitle.setSingleLine();headingTitle.setHorizontallyScrolling(false);headingTitle.setEllipsize(TextUtils.TruncateAt.END);
        heading.addView(headingTitle,new LinearLayout.LayoutParams(0,-2,1));
        headingTitle.setAutoSizeTextTypeUniformWithConfiguration(15,26,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        libraryTools=new LinearLayout(this);
        heading.addView(libraryTools,new LinearLayout.LayoutParams(-2,-2));
        ImageButton notes=iconButton(R.drawable.library_notes,getString(R.string.reader_collection),this::showLibraryNotes);
        LinearLayout.LayoutParams notesBox=new LinearLayout.LayoutParams(dp(44),dp(44));
        notesBox.setMarginEnd(dp(6));
        libraryTools.addView(notes,notesBox);
        ImageButton pick=iconButton(R.drawable.library_open_file,getString(R.string.book_sources),this::showSources);
        libraryTools.addView(pick,new LinearLayout.LayoutParams(dp(44),dp(44)));
        librarySettings=iconButton(R.drawable.library_settings,getString(R.string.library_settings),this::showLibrarySettings);
        bindAppearance(librarySettings,a->librarySettings.setBackground(buttonBackground(a.control,a.pressed,22)));
        FrameLayout settingsControl=new FrameLayout(this);
        settingsControl.addView(librarySettings,new FrameLayout.LayoutParams(-1,-1));
        updateBadge=new View(this);
        updateBadge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        bindAppearance(updateBadge,a->{
            GradientDrawable dot=new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(a.accent);
            updateBadge.setBackground(dot);
        });
        FrameLayout.LayoutParams badgeBox=new FrameLayout.LayoutParams(dp(7),dp(7),Gravity.TOP|Gravity.END);
        badgeBox.topMargin=dp(6);badgeBox.setMarginEnd(dp(6));
        settingsControl.addView(updateBadge,badgeBox);
        LinearLayout.LayoutParams settingsBox=new LinearLayout.LayoutParams(dp(44),dp(44));
        settingsBox.leftMargin=dp(6);libraryTools.addView(settingsControl,settingsBox);
        websiteUpdates=AppUpdates.supportsWebsiteUpdates(this);
        try { installedApp=getPackageManager().getPackageInfo(getPackageName(),0); }
        catch(PackageManager.NameNotFoundException ignored){}
        syncUpdateBadge();
        topBar.addView(heading,new FrameLayout.LayoutParams(-1,-1));
        selectionBar=new LinearLayout(this);selectionBar.setGravity(Gravity.CENTER_VERTICAL);
        selectionBar.setPadding(0,0,0,dp(4));
        selectionBack=iconButton(R.drawable.library_back,getString(R.string.back_to_library),this::leaveScope);
        LinearLayout.LayoutParams selectionBackBox=new LinearLayout.LayoutParams(dp(44),dp(44));
        selectionBackBox.setMarginEnd(dp(6));selectionBar.addView(selectionBack,selectionBackBox);
        selectionBar.addView(iconButton(R.drawable.library_close,getString(R.string.clear_selection),this::clearSelection),
            new LinearLayout.LayoutParams(dp(44),dp(44)));
        selectionTitle=label("",16,INK);themedText(selectionTitle,INK,Typeface.BOLD);
        selectionTitle.setMaxLines(2);selectionTitle.setEllipsize(TextUtils.TruncateAt.END);
        selectionTitle.setPadding(dp(8),0,dp(6),0);
        selectionTitle.setIncludeFontPadding(false);
        selectionTitle.setAutoSizeTextTypeUniformWithConfiguration(11,Math.max(16,Math.round(
            16*getResources().getConfiguration().fontScale)),1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        selectionBar.addView(selectionTitle,new LinearLayout.LayoutParams(0,dp(44),1));
        selectionTitle.setGravity(Gravity.CENTER_VERTICAL);
        shareSelectionButton=iconButton(R.drawable.library_share,getString(R.string.share_selection),this::shareSelection);
        selectionBar.addView(shareSelectionButton,new LinearLayout.LayoutParams(dp(44),dp(44)));
        selectionMenu=iconButton(R.drawable.library_more,getString(R.string.selection_actions),this::showSelectionActions);
        LinearLayout.LayoutParams menuBox=new LinearLayout.LayoutParams(dp(44),dp(44));
        menuBox.leftMargin=dp(6);selectionBar.addView(selectionMenu,menuBox);
        selectionBar.setVisibility(View.GONE);
        topBar.addView(selectionBar,new FrameLayout.LayoutParams(-1,-1));
        page.addView(topBar,insetLibraryRow(dp(48)));
        query=new EditText(this); query.setSingleLine(true); query.setTextSize(15); query.setHint(getString(R.string.library_search_hint));
        themedText(query,INK,Typeface.NORMAL);query.setBackgroundColor(Color.TRANSPARENT);
        query.setPadding(dp(14),0,dp(8),0);
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        query.setOnEditorActionListener((view,action,event)->{
            if(action!=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)return false;
            if(typing)filterFromInput();
            hideKeyboard();query.clearFocus();return true;
        });
        LinearLayout searchBox=new LinearLayout(this);searchBox.setGravity(Gravity.CENTER_VERTICAL);
        bindAppearance(searchBox,a->searchBox.setBackground(shape(a.control,12)));
        searchBox.addView(query,new LinearLayout.LayoutParams(0,-1,1));
        Button clearSearch=toolbarButton("×",getString(R.string.clear_search),()->query.setText(""));
        searchBox.addView(clearSearch,new LinearLayout.LayoutParams(dp(44),dp(44)));
        clearSearch.setVisibility(View.GONE);
        LinearLayout searchBar=new LinearLayout(this);
        searchBar.addView(searchBox,new LinearLayout.LayoutParams(0,dp(50),1));
        sortButton=iconButton(R.drawable.library_sort,getString(R.string.sort),this::chooseSort);
        LinearLayout.LayoutParams sortBox=new LinearLayout.LayoutParams(dp(50),dp(50));
        sortBox.leftMargin=dp(8);searchBar.addView(sortButton,sortBox);
        page.addView(searchBar,insetLibraryRow(-2));
        LinearLayout summary=new LinearLayout(this);summary.setGravity(Gravity.CENTER_VERTICAL);
        summary.setBaselineAligned(false);
        randomBook=new Button(this,null,android.R.attr.borderlessButtonStyle);
        randomBook.setAllCaps(false);randomBook.setText(R.string.random_book);
        randomBook.setContentDescription(getString(R.string.random_unread));
        randomBook.setTextSize(14);randomBook.setPadding(0,0,dp(12),0);
        randomBook.setMinHeight(0);randomBook.setMinimumHeight(0);
        themedText(randomBook,GREEN,Typeface.BOLD);
        randomBook.setOnClickListener(v->suggestBook());
        summary.addView(randomBook,new LinearLayout.LayoutParams(-2,-1));
        shelfLabel=label("",13,MUTED);
        shelfLabel.setVisibility(View.GONE);
        summary.addView(shelfLabel,new LinearLayout.LayoutParams(-2,-2));
        selectAll=new Button(this,null,android.R.attr.borderlessButtonStyle);
        selectAll.setAllCaps(false);
        selectAll.setTextSize(14);
        selectAll.setMinHeight(0);
        selectAll.setMinimumHeight(0);
        selectAll.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        themedText(selectAll,GREEN,Typeface.BOLD);
        selectAll.setPadding(0,0,dp(8),0);
        selectAll.setOnClickListener(v->toggleAllShown());
        summary.addView(selectAll,new LinearLayout.LayoutParams(-2,-1));
        status=label("",13,MUTED);status.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        status.setPadding(dp(8),0,0,0);
        status.setOnClickListener(v->chooseStatus());
        status.setTooltipText(getString(R.string.filter_status));
        summary.addView(status,new LinearLayout.LayoutParams(0,-1,1));
        for(TextView control:new TextView[]{randomBook,selectAll,shelfLabel}){
            control.setSingleLine();
            control.setMaxWidth(getResources().getDisplayMetrics().widthPixels/2);
            control.setEllipsize(TextUtils.TruncateAt.END);
            control.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,control==shelfLabel?13:14);
        }
        status.setAutoSizeTextTypeUniformWithConfiguration(11,14,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        status.setMaxLines(2);
        status.setEllipsize(TextUtils.TruncateAt.END);
        page.addView(summary,insetLibraryRow(dp(44)));
        list=new ListView(this);
        list.setOnScrollListener(new AbsListView.OnScrollListener(){
            @Override public void onScrollStateChanged(AbsListView view,int state){
                scrollingBooks=state!=SCROLL_STATE_IDLE;
                winter.scrolling(scrollingBooks);
                if(!scrollingBooks&&typing)main.post(applySearch);
            }
            @Override public void onScroll(AbsListView view,int first,int count,int total){
                if(adapter!=null)adapter.prefetch(first,count);
            }
        });
        list.setDivider(new ColorDrawable(Color.TRANSPARENT));
        updateListDivider();
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        FrameLayout emptyState=new FrameLayout(this);emptyState.setClickable(true);
        emptyState.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout emptyBody=new LinearLayout(this);emptyBody.setOrientation(LinearLayout.VERTICAL);
        emptyBody.setGravity(Gravity.CENTER);emptyBody.setPadding(dp(20),0,dp(20),0);
        empty=label("",16,MUTED);empty.setGravity(Gravity.CENTER);
        emptyBody.addView(empty);
        LinearLayout actions=new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setGravity(Gravity.CENTER);
        emptyActions=actions;
        firstScan=button(getString(R.string.find_books),false,v->requestAllFilesScan());
        for(Button action:new Button[]{button(getString(R.string.open_file),true,v->pickFile()),
            button(getString(R.string.connect_book_folder),false,v->pickBookFolder()),firstScan}){
            action.setMinHeight(dp(48));
            action.setPadding(dp(14),dp(10),dp(14),dp(10));
            LinearLayout.LayoutParams layout=new LinearLayout.LayoutParams(-1,-2);
            layout.topMargin=dp(6);
            actions.addView(action,layout);
        }
        LinearLayout.LayoutParams scanBox=new LinearLayout.LayoutParams(-2,-2);scanBox.topMargin=dp(14);
        emptyBody.addView(actions,scanBox);
        emptyState.addView(emptyBody,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER));
        refreshLayout=new LibraryRefreshLayout(this,list,emptyState,()->!scanProgress&&!deleting&&!selecting(),this::requestScan);
        page.addView(refreshLayout,new LinearLayout.LayoutParams(-1,0,1));
        list.setEmptyView(emptyState);adapter=new BookAdapter();list.setAdapter(adapter);
        list.setOnItemClickListener((parent,v,pos,id)->{
            if(pos<folders.size()){openFolder(folders.get(pos));return;}
            if(libraryMode!=LibraryMode.COVERS)activateLibraryRow(adapter.getItem(pos),false);
        });
        list.setOnItemLongClickListener((parent,v,pos,id)->{
            if(pos<folders.size())return false;
            if(libraryMode!=LibraryMode.COVERS)activateLibraryRow(adapter.getItem(pos),true);
            return true;
        });
        list.addOnLayoutChangeListener((view,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom)->{
            if(right-left!=oldRight-oldLeft)list.post(this::adaptCoverColumns);
        });
        LibraryAnchor savedAnchor=restoreLibraryView(state);
        clearSearch.setVisibility(query.length()==0?View.GONE:View.VISIBLE);
        query.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int c,int f){}
            public void afterTextChanged(Editable e){}
            public void onTextChanged(CharSequence s,int a,int before,int count){
                clearSearch.setVisibility(s.length()>0?View.VISIBLE:View.GONE);
                if(!query.hasFocus()||s.length()==0){filterFromInput();return;}
                typing=true;
                main.removeCallbacks(applySearch);
                main.postDelayed(applySearch,160);
            }
        });
        page.setFocusableInTouchMode(true); page.requestFocus(); filter();
        worker.execute(()->{
            List<Book> books=BookIndex.load(this);
            boolean granted=hasAccess();
            Set<Uri> grants=BookTreeSources.readGrants(getContentResolver());
            boolean missing=books.removeIf(book->book.isDocument()? !BookTreeSources.canRead(grants,Uri.parse(book.location)):
                granted&&!new File(book.location).isFile());
            addTransferredBooks(books);
            runOnUiThread(()->{
                if(isDestroyed())return;
                catalog=books;catalogReady=true;
                // Restore the widget actions if Android discarded its RemoteViews on force-stop.
                ContinueWidget.refresh(this);
                refreshOpenedCopies();
                ArrayList<String> savedSelection=state==null?null:state.getStringArrayList("library-selection");
                if(savedSelection!=null)selection.addAll(savedSelection);
                filter();
                restoreAnchor(savedAnchor,true);
                if(pendingShortcut!=null){
                    Intent shortcut=pendingShortcut;
                    pendingShortcut=null;
                    launchShortcut(shortcut);
                }else if(pendingNextVolume!=null){
                    String identity=pendingNextVolume;
                    pendingNextVolume=null;
                    openNextVolume(identity);
                }
                if(rescanRequested){rescanRequested=false;scan(false);}
                else if(indexed&&granted&&(missing||getPreferences(0).getInt("catalog-revision",0)<CATALOG_REVISION))scan(true);
                else refreshOnReturn();
            });
            BookDiscovery.seed(this,books);
        });
        if(state==null){
            Intent file=BookOpenActivity.bookIntent(getIntent());
            if(new ComponentName(this,LibraryIconSettingsActivity.class).equals(getIntent().getComponent())&&
                getIntent().getStringExtra(CHANGE_LAUNCHER_ICON)!=null)completeLauncherIconChange();
            else if(BookShortcuts.isShortcut(getIntent())||ContinueWidget.requested(getIntent()))launchShortcut(getIntent());
            else if(file!=null)accept(file);
            else if(Intent.ACTION_MAIN.equals(getIntent().getAction())&&isTaskRoot()){
                LaunchScreen.enterLibrary(this,root,openingBook);
                switch(startScreen()){
                    case LAST: restoreReadingSession(readableUris);break;
                    case BOOK:
                        if(lastOpened!=null)resumeBook(lastOpened,readableUris,false);
                        break;
                    case PROGRESS:
                        shelfKey="progress";
                        enterScope();
                        break;
                    case LIBRARY: break;
                }
            }
        }else{
            missingShortcut=state.getString("missing-shortcut");
            if(state.getBoolean("pending-shortcut"))launchShortcut(getIntent());
            pickingReplacement=state.getBoolean("picking-replacement");
            try{
                if(state.containsKey("missing-reading"))missingReading=Book.read(new JSONArray(state.getString("missing-reading")));
                if(state.containsKey("edition-source"))editionSource=Book.read(new JSONArray(state.getString("edition-source")));
            }catch(JSONException ignored){}
            if(missingReading!=null&&!pickingReplacement)offerReadingRecovery();
            if(state.containsKey("exclusion-extensions"))
                editRules(new CatalogRules(state.getString("exclusion-extensions",""),state.getString("exclusion-folders","")));
        }
    }
    @Override protected void onSaveInstanceState(Bundle state){
        state.putString("notes-file",pendingNotesFile);
        state.putString("missing-shortcut",missingShortcut);
        state.putBoolean("pending-shortcut",pendingShortcut!=null||shortcutOpening);
        state.putInt("reading-filter",statusFilter.ordinal());
        state.putInt("parent-filter",parentStatus.ordinal());
        state.putString("library-search",query.getText().toString());
        state.putString("library-parent-search",libraryQuery);
        state.putBoolean("library-archive",archiveScope);
        state.putString("library-shelf",shelfKey);
        if(browsingFolders()){
            state.putString("folder-path",folderPath);
            Bundle parents=new Bundle();
            folderAnchors.forEach((path,item)->parents.putBundle(path,item.save()));
            state.putBundle("folder-anchors",parents);
        }
        state.putString("library-shelf-title",shelfTitle);
        state.putStringArrayList("library-selection",new ArrayList<>(selection));
        if(missingReading!=null)state.putString("missing-reading",missingReading.json().toString());
        if(editionSource!=null)state.putString("edition-source",editionSource.json().toString());
        state.putBoolean("picking-replacement",pickingReplacement);
        LibraryAnchor anchor=captureAnchor();
        if(anchor!=null)state.putBundle("library-anchor",anchor.save());
        if(libraryAnchor!=null)state.putBundle("library-parent-anchor",libraryAnchor.save());
        if(exclusions!=null){
            state.putString("exclusion-extensions",String.join(" ",exclusions.formats));
            state.putString("exclusion-folders",String.join("\n",exclusions.folders));
        }
        super.onSaveInstanceState(state);
    }

    private LibraryAnchor restoreLibraryView(Bundle state){
        if(state==null)return null;
        int selected=state.getInt("reading-filter");
        if(selected>=0&&selected<StatusFilter.values().length)statusFilter=StatusFilter.values()[selected];
        archiveScope=state.getBoolean("library-archive");
        libraryQuery=state.getString("library-parent-search","");
        libraryAnchor=LibraryAnchor.read(state.getBundle("library-parent-anchor"));
        if(!archiveScope){
            shelfKey=state.getString("library-shelf");
            shelfTitle=state.getString("library-shelf-title");
            if(SmartShelves.isSmart(shelfKey)){
                int parent=state.getInt("parent-filter");
                if(parent>=0&&parent<StatusFilter.values().length)parentStatus=StatusFilter.values()[parent];
                SmartShelves.Rule rule=smart.rules.get(shelfKey);
                if(rule!=null)shelfTitle=rule.name;
                else {shelfKey=null;shelfTitle=null;statusFilter=parentStatus;}
            }
            if(browsingFolders()){
                folderPath=state.getString("folder-path","");
                folderIndex=new LibraryFolders(this,bookFolders,scanDevice());
                Bundle parents=state.getBundle("folder-anchors");
                if(parents!=null)for(String path:parents.keySet())folderAnchors.put(path,LibraryAnchor.read(parents.getBundle(path)));
            }
        }
        updateScopeHeader();
        query.setText(state.getString("library-search",""));
        return LibraryAnchor.read(state.getBundle("library-anchor"));
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);
        setIntent(intent);
        if(BookShortcuts.isShortcut(intent)||ContinueWidget.requested(intent)){launchShortcut(intent);return;}
        Intent file=BookOpenActivity.bookIntent(intent);
        if(file!=null)accept(file);
    }
    private boolean canReadDocument(Book book){
        return BookTreeSources.canRead(BookTreeSources.readGrants(getContentResolver()),Uri.parse(book.location));
    }
    private TextView label(String text,int size,int color){
        TextView t=new TextView(this);t.setText(text);t.setTextSize(size);themedText(t,color,Typeface.NORMAL);return t;
    }
    private LinearLayout.LayoutParams insetLibraryRow(int height){
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,height);
        params.setMarginStart(dp(16));params.setMarginEnd(dp(16));
        return params;
    }
    GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    StateListDrawable buttonBackground(int normal,int pressed,int radius){
        StateListDrawable background=new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_pressed},shape(pressed,radius));
        background.addState(new int[]{android.R.attr.state_focused},shape(pressed,radius));
        background.addState(new int[]{},shape(normal,radius));
        return background;
    }
    Button button(String text,boolean primary,View.OnClickListener listener){
        Button b=new Button(this);b.setText(text);b.setAllCaps(false);
        b.setStateListAnimator(null);b.setBackgroundTintList(null);
        bindAppearance(b,a->{
            b.setTypeface(a.typeface,Typeface.BOLD);
            int foreground=primary?(a.dark?a.paper:Color.WHITE):a.accent;
            b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},
                new int[]{a.muted,foreground}));
            int fill=primary?a.accent:a.control;
            b.setBackground(buttonBackground(fill,primary?ReadingAppearance.mix(fill,foreground,.14f):a.pressed,8));
        });
        b.setPadding(dp(12),0,dp(12),0);b.setOnClickListener(listener);return b;
    }
    private Button toolbarButton(String glyph,String description,Runnable action){
        Button control=button(glyph,false,v->action.run());
        control.setContentDescription(description);control.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,23);control.setMinWidth(0);
        control.setTooltipText(description);
        bindAppearance(control,a->{control.setBackground(buttonBackground(a.control,a.pressed,12));control.setPadding(0,0,0,0);});
        return control;
    }
    ImageButton iconButton(int icon,String description,Runnable action){
        ImageButton control=new ImageButton(this);
        control.setImageResource(icon);control.setScaleType(ImageView.ScaleType.CENTER);
        control.setPadding(0,0,0,0);control.setBackgroundTintList(null);control.setStateListAnimator(null);
        bindAppearance(control,a->{
            control.setBackground(buttonBackground(a.control,a.pressed,12));
            control.setImageTintList(ColorStateList.valueOf(a.accent));
        });
        control.setContentDescription(description);control.setTooltipText(description);
        control.setOnClickListener(view->action.run());return control;
    }
    private long installedVersionCode(){
        return Build.VERSION.SDK_INT>=28?installedApp.getLongVersionCode():installedApp.versionCode;
    }
    private boolean hasAppUpdate(){
        return websiteUpdates&&installedApp!=null&&
            AppUpdates.preferences(this).getLong(AppUpdates.LATEST_CODE,0)>installedVersionCode();
    }
    private void syncUpdateBadge(){
        boolean available=hasAppUpdate();
        updateBadge.setVisibility(available?View.VISIBLE:View.GONE);
        String label=getString(available?R.string.library_settings_update_available:R.string.library_settings);
        librarySettings.setContentDescription(label);
        librarySettings.setTooltipText(label);
    }
    private void hideKeyboard(){
        getSystemService(android.view.inputmethod.InputMethodManager.class)
            .hideSoftInputFromWindow(query.getWindowToken(),0);
    }
    private boolean selecting(){return !selection.isEmpty();}

    private boolean allShownSelected(){
        return !shown.isEmpty()&&shown.stream().allMatch(this::isRowSelected);
    }
    private void toggleAllShown(){
        if(deleting||shown.isEmpty())return;
        boolean add=!allShownSelected();
        for(Book book:shown)setBookSelected(book,add);
        updateSelectionBar();
        adapter.notifyDataSetChanged();
    }
    private void updateSelectionBar(){
        boolean active=selecting(),ready=!selection.isEmpty()&&!deleting;
        heading.setVisibility(active?View.GONE:View.VISIBLE);
        selectionBar.setVisibility(active?View.VISIBLE:View.GONE);
        selectionBack.setVisibility(shelfKey==null?View.GONE:View.VISIBLE);
        selectAll.setVisibility(active&&!shown.isEmpty()?View.VISIBLE:View.GONE);
        selectAll.setEnabled(!deleting);
        if(active)selectAll.setText(allShownSelected()?R.string.unselect_all:R.string.select_all);
        randomBook.setVisibility(!active&&!archiveScope&&statusFilter!=StatusFilter.FINISHED&&!shown.isEmpty()?View.VISIBLE:View.GONE);
        shelfLabel.setVisibility(!active&&shelfKey!=null&&!browsingFolders()&&!progressShelf()&&!LibraryShelves.special(shelfKey)?View.VISIBLE:View.GONE);
        int rows=selection.size();
        if(active&&!showCopies){
            Set<String> keys=new HashSet<>();
            for(String id:selection){
                Book file=sourceBooks.get(id);
                if(file!=null)keys.add(volumeKey(file));
            }
            rows=keys.size();
        }
        selectionTitle.setText(
            rows>0&&rows<selection.size()?getString(R.string.selection_copies,rows,selection.size()):
            getString(R.string.files_selected_count,selection.size()));
        shareSelectionButton.setEnabled(ready&&!sharing);
        selectionMenu.setEnabled(ready);
        shareSelectionButton.setAlpha(ready&&!sharing?1f:.38f);
        selectionMenu.setAlpha(ready?1f:.38f);
    }

    private void activateLibraryRow(LibraryRow row,boolean longPress){
        if(deleting||longPress&&scanProgress)return;
        if(row.isCollection()){
            if(longPress||selecting()){
                boolean add=selectedMembers(row)<row.members.size();
                for(Book member:row.members)setBookSelected(member,add);
                updateSelectionBar();
                adapter.notifyDataSetChanged();
            }else if(libraryMode==LibraryMode.COVERS)openShelf(row);
            else setCollectionExpanded(row,!row.expanded);
        }
        else if(longPress||selecting())toggleSelection(row.book);
        else open(row.book);
    }
    private void refreshOpenedCopies(){
        if(!catalogReady)return;
        int request=++copyRequest;
        List<Book> files=new ArrayList<>(catalog),recent=new ArrayList<>(opened.values());
        worker.execute(()->{
            try{
                Map<String,String> matches=BookIndex.openedCopies(this,files,recent);
                runOnUiThread(()->{
                    if(isDestroyed()||request!=copyRequest||matches.equals(openedCopies))return;
                    LibraryAnchor anchor=captureAnchor();
                    openedCopies=matches;
                    filter();
                    restoreAnchor(anchor,true);
                });
            }catch(java.io.InterruptedIOException cancelled){Thread.currentThread().interrupt();}
        });
    }

    private boolean visibleSource(Book book){
        // Scan exclusions must not hide an explicit catalog download, e.g. a Calibre PDF.
        return rules.allows(book)||BookImport.isCatalogCopy(this,book);
    }

    private void filter() {
        main.removeCallbacks(applySearch);
        typing=false;
        // Keep the visible order during the transition, even if an index scan finishes.
        if(openedOrderChanged)return;
        main.removeCallbacks(refreshStatus);
        collectionAnimation++;
        String q=CatalogRules.normalize(query.getText().toString());
        searching=!q.isEmpty();
        if(!expansionQuery.equals(q)){searchExpansion.clear();expansionQuery=q;}
        String[] words=q.isEmpty()?new String[0]:q.split("\\s+");
        Map<String,Book> updated=new HashMap<>();
        for(Book b:catalog) updated.putIfAbsent(b.identity,b);
        LinkedHashMap<String,Book> all=new LinkedHashMap<>();
        for(Book b:opened.values()) all.put(b.identity,b.withIndexMetadata(updated.get(b.identity)));
        for(Book b:catalog) all.putIfAbsent(b.identity,b);
        openedCopies.forEach((id,hash)->all.computeIfPresent(id,(key,book)->book.withFingerprint(hash)));
        sourceBooks.clear();sourceBooks.putAll(all);
        indexQueue();
        Map<String,List<String>> memberships=new HashMap<>();
        shelves.groups.forEach((name,members)->members.forEach(id->memberships.computeIfAbsent(id,k->new ArrayList<>()).add(name)));
        Map<String,List<Book>> rows=new LinkedHashMap<>();
        LibraryFolders.Level level=browsingFolders()?folderIndex.new Level(folderPath,!filtered()&&!searching):null;
        for(Book source:all.values()) {
            Book b=bookEdits.apply(source);
            if(!visibleSource(b)||archiveScope!=shelves.archive.contains(b.identity))continue;
            if(level!=null){
                if(filtered()&&!statusFilter.accepts(readingStatus.isRead(b.identity)?100:readingStatus.progress(b.identity)))continue;
                if(!level.include(b,searching))continue;
            }else if(shelfKey!=null&&!progressShelf()&&!SmartShelves.isSmart(shelfKey)){
                if(LibraryShelves.special(shelfKey)){
                    if(!shelves.order(shelfKey).containsKey(b.identity))continue;
                }else if(seriesShelf()){
                    if(b.series.isEmpty()||!shelfKey.equals("series:"+b.seriesKey()))continue;
                }else if(!shelves.groups.getOrDefault(shelfTitle,Collections.emptySet()).contains(b.identity))continue;
            }
            boolean matches=true;
            if(words.length>0){
                String haystack=b.searchText(this);
                if(level!=null)haystack+=" "+CatalogRules.normalize(folderIndex.title(folderIndex.route(b)));
                if(inLibrary()&&memberships.containsKey(b.identity))
                    haystack+=" "+CatalogRules.normalize(String.join(" ",memberships.get(b.identity)));
                for(String word:words)if(!haystack.contains(word)){matches=false;break;}
            }
            if(matches){
                String key=showCopies||b.fingerprint.isEmpty()?"file:"+b.identity:"hash:"+b.fingerprint;
                rows.computeIfAbsent(key,k->new ArrayList<>()).add(b);
            }
        }
        folders=level==null?Collections.emptyList():level.children();
        shown=new ArrayList<>();
        rowFiles.clear();

        SmartShelves.Rule activeSmart=smart.rules.get(shelfKey);
        smartFolders=null;
        long now=System.currentTimeMillis();
        for(List<Book> files:rows.values()){
            Book first=files.get(0);
            // The filter must agree with the progress displayed for the entire row of copies.
            StatusFilter active=progressShelf()?StatusFilter.READING:statusFilter;
            if(active!=StatusFilter.ALL&&!active.accepts(readingProgress(files)))continue;
            if(activeSmart!=null&&!smartMatch(activeSmart,files,memberships,now))continue;
            shown.add(first);
            rowFiles.put(first.identity,files);
        }
        sortButton.setImageResource(sortDescending?R.drawable.library_sort:R.drawable.library_sort_ascending);
        sortButton.setContentDescription(getString(sortDescending?R.string.sort_descending:R.string.sort_ascending,sortName(sortOrder)));
        boolean canSort=!LibraryShelves.special(shelfKey)||!filtered()&&!searching&&shown.size()>1;
        sortButton.setEnabled(canSort);
        sortButton.setAlpha(canSort?1f:.38f);
        sortShown();
        if(LibraryShelves.special(shelfKey)||shelfKey!=null&&!shelves.order(shelfKey).isEmpty()){
            sortShelf(shelfKey,shown);
            sortButton.setContentDescription(getString(R.string.arrange_shelf));
        }
        if(!q.isEmpty()&&(shelfKey==null||shelves.order(shelfKey).isEmpty())){
            // Stable partition without normalizing both titles on every comparison.
            List<Book> exact=new ArrayList<>(),other=new ArrayList<>(shown.size());
            for(Book book:shown)(hasExactTitle(book,q)?exact:other).add(book);
            if(!exact.isEmpty()){exact.addAll(other);shown=exact;}
        }
        buildLibraryRows(memberships,q);
        // Changing a query or opening a shelf should not discard earlier choices.
        if(catalogReady)selection.removeIf(id->{
            Book source=all.get(id);
            return source==null||archiveScope!=shelves.archive.contains(id)||!visibleSource(source);
        });
        updateSelectionBar();
        refreshLayout.setRefreshing(scanProgress);
        emptyActions.setVisibility(q.isEmpty()&&!filtered()&&!scanning&&(inLibrary()&&all.isEmpty()||
            browsingFolders()&&folderPath.isEmpty()&&folders.isEmpty()&&shown.isEmpty())?View.VISIBLE:View.GONE);
        firstScan.setVisibility(scanDevice()||bookFolders.folders().isEmpty()?View.VISIBLE:View.GONE);
        librarySettings.setEnabled(!deleting&&!scanProgress);
        adapter.notifyDataSetChanged();
        String summaryText=deleting?getString(R.string.deleting_books):scanProgress?"":!error.isEmpty()?error:
            all.isEmpty()&&!indexed&&!archiveScope&&smart.rules.isEmpty()?"":q.isEmpty()?
            getString(seriesShelf()?R.string.volumes_count:R.string.books_count,shown.size()):getString(R.string.matches_count,shown.size());
        boolean allowFilter=!progressShelf()&&!scanProgress&&!deleting&&error.isEmpty()&&(!all.isEmpty()||filtered()||!smart.rules.isEmpty());
        if(!folders.isEmpty()&&!deleting&&!scanProgress&&error.isEmpty())
            summaryText=filtered()?getString(statusFilter.label):shown.isEmpty()?getString(R.string.folder_count,folders.size()):
                getString(R.string.folder_summary,folders.size(),shown.size());
        status.setEnabled(allowFilter);
        if(allowFilter&&filtered()&&folders.isEmpty())summaryText=getString(R.string.filter_summary,getString(statusFilter.label),shown.size());
        status.setText(allowFilter?summaryText+"  ▾":summaryText);
        status.setContentDescription(allowFilter?getString(R.string.filter_status)+", "+summaryText:null);
        empty.setText(scanProgress?"":!q.isEmpty()||filtered()?getString(R.string.no_matches):browsingFolders()?getString(R.string.folder_empty):archiveScope?getString(R.string.empty_archive):progressShelf()?getString(R.string.empty_progress):SmartShelves.isSmart(shelfKey)?getString(R.string.smart_empty):shelfKey!=null?getString(R.string.empty_shelf):
            !getPreferences(0).getBoolean("scan-device",true)&&bookFolders.folders().isEmpty()?getString(R.string.scan_disabled):
            indexed?getString(R.string.no_books_found):getString(R.string.library_empty_hint));
    }
    private boolean hasExactTitle(Book book,String query){
        return CatalogRules.normalize(book.displayTitle()).equals(query);
    }
    private void buildLibraryRows(Map<String,List<String>> memberships,String query){
        topLevelRows.clear();
        if(!inLibrary()){
            for(Book book:shown)topLevelRows.add(new LibraryRow(book));
            rebuildVisibleRows();
            return;
        }
        // A book has one selection identity, but may be rendered in multiple shelves.
        // Keep the order of the already sorted books in every collection.
        Map<String,LibraryRow> collections=new LinkedHashMap<>();
        List<LibraryRow> ordered=new ArrayList<>();
        Set<String> grouped=new HashSet<>();
        for(Book book:shown){
            Set<String> groups=new LinkedHashSet<>();
            if(groupShelves)
                for(Book file:rowFiles.get(book.identity))groups.addAll(memberships.getOrDefault(file.identity,Collections.emptyList()));
            // Searching for a title returns the book once. A named shelf remains navigable.
            if(searching)groups.removeIf(name->!CatalogRules.normalize(name).contains(query));
            boolean series=groupSeries&&!book.series.isEmpty()&&
                (!searching||CatalogRules.normalize(book.series).contains(query));
            if(series)addCollection(collections,ordered,"series:"+book.seriesKey(),book,book.series,null,book.seriesKey());
            for(String name:groups){
                addCollection(collections,ordered,"group:"+name,book,name,name,null);
                grouped.add(book.identity);
            }
            if(groups.isEmpty()&&!series)ordered.add(new LibraryRow(book));
        }
        if(!searching){
            addSpecialShelf(LibraryShelves.FAVORITES,R.string.favorites);
            addSpecialShelf(LibraryShelves.QUEUE,R.string.reading_queue);
            long now=System.currentTimeMillis();
            for(SmartShelves.Rule rule:smart.rules.values()){
                if(!rule.pinned)continue;
                LibraryRow smartRow=null;
                for(Book book:shown){
                    if(!smartMatch(rule,rowFiles.get(book.identity),memberships,now))continue;
                    if(smartRow==null){
                        smartRow=new LibraryRow(book,rule.name,rule.name,null);
                        smartRow.special=rule.key;
                        topLevelRows.add(smartRow);
                    }
                    smartRow.members.add(book);
                }
            }
        }
        for(LibraryRow row:ordered){
            if(row.isCollection())sortShelf(row.key(),row.members);
            if(row.series!=null&&row.members.size()==1&&!searching){
                if(!grouped.contains(row.book.identity))topLevelRows.add(new LibraryRow(row.book));
            }else topLevelRows.add(row);
        }
        rebuildVisibleRows();
    }
    private int shelfRank(Book book,Map<String,Integer> ranks){
        int rank=Integer.MAX_VALUE;
        for(Book file:rowFiles.get(book.identity))rank=Math.min(rank,ranks.getOrDefault(file.identity,Integer.MAX_VALUE));
        return rank;
    }
    private void sortShelf(String key,List<Book> books){
        Map<String,Integer> ranks=shelves.order(key);
        if(!ranks.isEmpty())books.sort(Comparator.comparingInt(book->shelfRank(book,ranks)));
    }
    private void addSpecialShelf(String key,int label){
        Map<String,Integer> ranks=shelves.order(key);
        if(ranks.isEmpty())return;
        List<Book> members=new ArrayList<>();
        for(Book book:shown)if(shelfRank(book,ranks)!=Integer.MAX_VALUE)members.add(book);
        if(members.isEmpty())return;
        sortShelf(key,members);
        String title=getString(label);
        LibraryRow row=new LibraryRow(members.get(0),title,title,null);
        row.special=key;
        row.members.addAll(members);
        topLevelRows.add(row);
    }
    private void rebuildVisibleRows(){
        libraryRows.clear();
        SharedPreferences preferences=getPreferences(MODE_PRIVATE);
        for(LibraryRow row:topLevelRows){
            libraryRows.add(row);
            if(libraryMode==LibraryMode.COVERS||!row.isCollection())continue;
            row.expanded=searching?searchExpansion.getOrDefault(row.expansionKey(),true):
                preferences.getBoolean(row.expansionKey(),false);
            if(row.expanded)for(Book book:row.members)libraryRows.add(new LibraryRow(book,row.expansionKey()));
        }
    }
    private void setCollectionExpanded(LibraryRow row,boolean expanded){
        boolean animate=row.expanded!=expanded&&ValueAnimator.areAnimatorsEnabled();
        Map<String,Integer> previousTops=animate?new HashMap<>():Collections.emptyMap();
        float previousAngle=row.expanded?90f:0f;
        if(animate)for(int i=0;i<list.getChildCount();i++){
            View line=list.getChildAt(i);
            BookRow child=bookRowIn(line);
            if(child==null||child.boundRow==null)continue;
            previousTops.put(child.boundRow.rowKey(),line.getTop()+Math.round(child.getTranslationY()));
            if(child.boundRow==row)previousAngle=child.chevron.getRotation();
        }
        LibraryAnchor anchor=captureAnchor();
        if(!expanded&&anchor!=null&&anchor.key.startsWith(row.expansionKey()+"\n"))
            anchor=new LibraryAnchor(row.rowKey(),anchor.index,0);
        if(searching)searchExpansion.put(row.expansionKey(),expanded);
        else getPreferences(MODE_PRIVATE).edit().putBoolean(row.expansionKey(),expanded).apply();
        rebuildVisibleRows();
        adapter.notifyDataSetChanged();
        restoreAnchor(anchor,true);
        if(animate)animateCollectionRows(row.expansionKey(),expanded,previousAngle,previousTops);
    }
    private BookRow bookRowIn(View line){
        return line instanceof BookRow?(BookRow)line:null;
    }
    private void animateCollectionRows(String key,boolean expanded,float previousAngle,Map<String,Integer> previousTops){
        int animation=++collectionAnimation;
        list.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener(){
            @Override public boolean onPreDraw(){
                list.getViewTreeObserver().removeOnPreDrawListener(this);
                if(animation!=collectionAnimation)return true;
                for(int i=0;i<list.getChildCount();i++){
                    View line=list.getChildAt(i);
                    BookRow child=bookRowIn(line);
                    if(child==null||child.boundRow==null)continue;
                    LibraryRow row=child.boundRow;
                    Integer oldTop=previousTops.get(row.rowKey());
                    if(oldTop!=null&&oldTop!=line.getTop())child.animateEntry(oldTop-line.getTop(),1f);
                    else if(oldTop==null&&expanded&&key.equals(row.parentKey))child.animateEntry(-dp(12),0f);
                    if(row.isCollection()&&key.equals(row.expansionKey()))child.animateChevron(previousAngle,expanded);
                }
                return true;
            }
        });
    }
    private void addCollection(Map<String,LibraryRow> collections,List<LibraryRow> ordered,
                               String key,Book book,String title,String group,String series){
        LibraryRow row=collections.get(key);
        if(row==null){
            row=new LibraryRow(book,title,group,series);
            collections.put(key,row);ordered.add(row);
        }
        row.members.add(book);
    }
    private void sortShown() {
        Collator alphabet=Collator.getInstance();
        alphabet.setStrength(Collator.SECONDARY);
        Comparator<Book> title=Comparator.comparing(Book::displayTitle,alphabet).thenComparing(b->b.location);
        int order=sortOrder;
        Map<String,Integer> recentRanks=new HashMap<>();
        if(order==0){
            int rank=opened.size();
            for(String identity:opened.keySet())recentRanks.put(identity,rank--);
        }
        Comparator<Book> key;
        switch(order){
            case 0:key=Comparator.comparingLong(this::recentActivity).thenComparingInt(b->recentRank(b,recentRanks));break;
            case 2:key=Comparator.comparing(b->b.author,alphabet);break;
            case 3:key=Comparator.comparingLong(b->b.modified);break;
            case 4:key=Comparator.comparingLong(this::firstAdded);break;
            default:key=Comparator.comparing(Book::displayTitle,alphabet);
        }
        shown.sort(Comparator.comparing((Book b)->order==0?recentActivity(b)<=0:missingSortValue(b,order))
            .thenComparing(sortDescending?key.reversed():key).thenComparing(title));
    }
    private boolean missingSortValue(Book book,int order){
        switch(order){
            case 2:return book.author.isEmpty();
            case 3:return book.modified<=0;
            case 4:return firstAdded(book)<=0;
            default:return false;
        }
    }
    private int recentRank(Book book,Map<String,Integer> ranks){
        int rank=0;
        for(Book copy:rowFiles.get(book.identity))rank=Math.max(rank,ranks.getOrDefault(copy.identity,0));
        return rank;
    }
    private long firstAdded(Book book){return firstAdded(rowFiles.get(book.identity));}
    private static long firstAdded(List<Book> files){
        long first=-1;
        for(Book copy:files){
            if(copy.addedAt>0&&(first<0||copy.addedAt<first))first=copy.addedAt;
        }
        return first;
    }

    private long recentActivity(Book book){
        long recent=-1;
        for(Book copy:rowFiles.get(book.identity)){
            Book source=sourceBooks.get(copy.identity);
            recent=Math.max(recent,Math.max(copy.recentDate(),source==null?-1:source.openedAt));
        }
        return recent;
    }
    private void toggleSelection(Book book){
        setBookSelected(book,!isRowSelected(book));
        updateSelectionBar();
        adapter.notifyDataSetChanged();
    }
    private void setBookSelected(Book book,boolean selected){
        for(Book file:rowFiles.get(book.identity)){
            if(selected)selection.add(file.identity);else selection.remove(file.identity);
        }
    }
    private void clearSelection(){
        if(deleting)return;
        selection.clear();
        updateSelectionBar();
        adapter.notifyDataSetChanged();
    }
    private boolean isRowSelected(Book book){
        return rowFiles.get(book.identity).stream().allMatch(file->selection.contains(file.identity));
    }
    private boolean hasUnfinishedRow(Book book){
        return rowFiles.get(book.identity).stream().noneMatch(copy->readingStatus.isRead(copy.identity));
    }
    private void showSelectionActions(){
        if(selection.isEmpty()||deleting)return;
        PopupMenu menu=new PopupMenu(menuContext(),selectionMenu);
        if(selection.stream().anyMatch(id->!readingStatus.isRead(id)))
            menuAction(menu,getString(R.string.mark_books_finished),()->markFinished(new LinkedHashSet<>(selection),true));
        shelfActions(menu,new LinkedHashSet<>(selection));
        menuAction(menu,getString(R.string.edit),this::chooseBookToEdit);
        menuAction(menu,getString(R.string.add_to_group),this::chooseGroup);
        menuAction(menu,getString(R.string.transfer_create),()->openTransfer(new ArrayList<>(selection)));
        menuAction(menu,getString(archiveScope?R.string.restore_from_archive:R.string.archive_action),this::archiveSelection);
        menuAction(menu,getString(R.string.delete),this::confirmDelete).setEnabled(!scanning);
        menu.show();
    }
    private void showBookActions(View anchor,Book book){
        PopupMenu menu=new PopupMenu(menuContext(),anchor);
        List<Book> copies=new ArrayList<>(rowFiles.get(book.identity));
        Set<String> identities=new LinkedHashSet<>();
        for(Book copy:copies)identities.add(copy.identity);
        if(hasUnfinishedRow(book))menuAction(menu,getString(R.string.mark_finished),()->markFinished(identities,false));
        shelfActions(menu,identities);
        if(copies.size()>1)menuAction(menu,getString(R.string.copy_badge,copies.size()),()->showBookCopies(book));
        menuAction(menu,getString(R.string.share_file),()->BookShare.openChooser(this,sourceBooks.getOrDefault(book.identity,book)));
        menuAction(menu,getString(R.string.more_book_actions),()->showMoreBookActions(anchor,book,copies,identities));
        menu.show();
    }
    private void showMoreBookActions(View anchor,Book book,List<Book> copies,Set<String> identities){
        PopupMenu menu=new PopupMenu(menuContext(),anchor);
        menuAction(menu,getString(R.string.reading_dates),()->ReadingDatesDialog.show(this,readingStatus.dates(book.identity)));
        menuAction(menu,getString(R.string.edit),()->editBook(book,identities));
        if(!archiveScope&&EditionSession.text(book))
            menuAction(menu,getString(R.string.edition_change),()->{
                if(copies.size()==1){chooseEdition(book);return;}
                String[] paths=new String[copies.size()];
                for(int i=0;i<copies.size();i++)paths[i]=displayPath(copies.get(i))+"\n"+editionPlace(copies.get(i));
                dialog().setTitle(R.string.edition_source).setItems(paths,(d,i)->chooseEdition(copies.get(i)))
                    .setNegativeButton(R.string.cancel,null).show();
            });
        if(!archiveScope&&showCopies&&!book.fingerprint.isEmpty()&&EditionSession.mergeable(book)){
            List<Book> duplicates=new ArrayList<>();
            for(Book candidate:sourceBooks.values())if(book.fingerprint.equals(candidate.fingerprint)&&
                !shelves.archive.contains(candidate.identity)&&visibleSource(candidate))duplicates.add(bookEdits.apply(candidate));
            if(duplicates.size()>1)menuAction(menu,getString(R.string.edition_merge),()->choosePrimary(duplicates));
        }
        menuAction(menu,getString(R.string.add_to_group),()->chooseGroup(identities));
        menuAction(menu,getString(R.string.pin_book),()->pinBook(book));
        menuAction(menu,archiveScope?getString(R.string.restore_from_archive):getString(R.string.archive_action),()->archiveBooks(identities));
        menuAction(menu,getString(copies.size()>1?R.string.delete_all_copies:R.string.delete),
            ()->confirmDelete(copies,copies.size()>1)).setEnabled(!scanning);
        menu.show();
    }
    private void shelfActions(PopupMenu menu,Set<String> ids){
        if(archiveScope)return;
        shelfAction(menu,ids,LibraryShelves.FAVORITES,R.string.favorite_add,R.string.favorite_remove);
        shelfAction(menu,ids,LibraryShelves.QUEUE,R.string.queue_add,R.string.queue_remove);
    }
    private void shelfAction(PopupMenu menu,Set<String> ids,String key,int addLabel,int removeLabel){
        Set<String> members=shelves.order(key).keySet();
        boolean allIncluded=members.containsAll(ids);
        if(!showCopies&&!allIncluded){
            // A newly discovered duplicate should not turn a remove action into add.
            Set<String> volumes=new HashSet<>(),included=new HashSet<>();
            for(String id:ids){
                Book file=sourceBooks.get(id);
                String volume=file==null?"file:"+id:volumeKey(file);
                volumes.add(volume);
                if(members.contains(id))included.add(volume);
            }
            allIncluded=included.containsAll(volumes);
        }
        boolean removing=allIncluded;
        menuAction(menu,getString(removing?removeLabel:addLabel),()->{
            LibraryAnchor anchor=captureAnchor();
            shelves.toggle(key,ids,removing);
            selection.clear();filter();
            restoreAnchor(anchor,true);
        });
    }
    private String queueKey(Book book){return showCopies?"file:"+book.identity:volumeKey(book);}
    private List<Book> orderedQueue(){
        Map<String,Integer> order=shelves.order(LibraryShelves.QUEUE);
        List<Book> books=new ArrayList<>();
        for(String id:order.keySet()){
            Book source=sourceBooks.get(id);
            if(source==null||shelves.archive.contains(id))continue;
            Book book=bookEdits.apply(source);
            if(visibleSource(book))books.add(book);
        }
        books.sort(Comparator.comparingInt((Book b)->order.get(b.identity)).thenComparing(b->b.identity));
        return books;
    }
    private void indexQueue(){
        queueNumbers.clear();
        for(Book book:orderedQueue())queueNumbers.putIfAbsent(queueKey(book),queueNumbers.size()+1);
    }
    private Integer queueRank(Book book){
        return archiveScope?null:queueNumbers.get(queueKey(book));
    }
    private Book nextQueued(Book current,List<Book> volumes){
        if(shelves.order(LibraryShelves.QUEUE).isEmpty())return null;
        Set<String> skip=new HashSet<>();
        Book source=sourceBooks.getOrDefault(current.identity,current);
        skip.add(volumeKey(source));
        for(Book book:sourceBooks.values())if(readingStatus.isRead(book.identity))skip.add(volumeKey(book));
        for(Book book:orderedQueue()){
            if(skip.contains(volumeKey(book))||book.identity.equals(current.identity))continue;
            if(!book.isDocument()&&!new File(book.location).isFile())continue;
            // Do not offer the same book twice or jump past the head of the queue.
            for(Book volume:volumes)if(volumeKey(volume).equals(volumeKey(book)))return null;
            return book;
        }
        return null;
    }
    private void suggestBook(){
        hideKeyboard();
        Set<String> finished=new HashSet<>();
        for(Book source:sourceBooks.values())if(readingStatus.isRead(source.identity))finished.add(volumeKey(source));
        Map<String,Book> pool=new LinkedHashMap<>();
        for(Book book:shown){
            String key=volumeKey(book);
            if(!shelves.archive.contains(book.identity)&&!finished.contains(key))pool.putIfAbsent(key,book);
        }
        if(pool.isEmpty()){
            Toast.makeText(this,R.string.no_unread,Toast.LENGTH_SHORT).show();
            return;
        }
        List<Book> choices=new ArrayList<>(pool.values());
        Collections.shuffle(choices);
        showSuggestion(choices,0);
    }
    private void showSuggestion(List<Book> choices,int index){
        Book book=choices.get(index);
        AlertDialog.Builder suggestion=dialog().setTitle(R.string.random_unread)
            .setView(suggestionView(book))
            .setPositiveButton(R.string.read_suggestion,(d,w)->open(book))
            .setNegativeButton(R.string.cancel,null);
        if(choices.size()>1)suggestion.setNeutralButton(R.string.another_book,
            (d,w)->showSuggestion(choices,(index+1)%choices.size()));
        suggestion.show();
    }
    private View suggestionView(Book book){
        boolean grid=libraryMode==LibraryMode.COVERS,compact=libraryMode==LibraryMode.COMPACT;
        LinearLayout row=new LinearLayout(this);
        row.setOrientation(grid?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(22),dp(16),dp(22),dp(8));
        FrameLayout jacket=new FrameLayout(this);
        jacket.setBackground(shape(appearance.control,6));
        jacket.setClipToOutline(true);
        TextView fallback=label(book.type(),compact?10:13,MUTED);
        fallback.setGravity(Gravity.CENTER);
        jacket.addView(fallback,-1,-1);
        ImageView image=new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setBackgroundColor(appearance.control);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        jacket.addView(image,-1,-1);
        covers.bind(image,book,rules);
        int height=grid?Math.min(dp(232),getResources().getDisplayMetrics().heightPixels/3):dp(compact?58:104);
        row.addView(jacket,new LinearLayout.LayoutParams(Math.round(height*.7f),height));
        LinearLayout info=new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(grid?0:dp(14),grid?dp(12):0,0,0);
        row.addView(info,grid?new LinearLayout.LayoutParams(-1,-2):new LinearLayout.LayoutParams(0,-2,1));
        TextView title=label(book.displayTitle(),compact?15:18,INK);
        themedText(title,INK,Typeface.BOLD);
        title.setGravity(grid?Gravity.CENTER:Gravity.START);
        info.addView(title,-1,-2);
        if(!book.author.isEmpty()){
            TextView author=label(book.author,14,MUTED);
            author.setGravity(grid?Gravity.CENTER:Gravity.START);
            info.addView(author,-1,-2);
        }
        if(!compact&&!grid)info.addView(label(book.type(),12,MUTED),-1,-2);
        ScrollView scroll=new ScrollView(this);
        scroll.addView(row);
        return scroll;
    }
    private void pinBook(Book book){
        Book source=sourceBooks.getOrDefault(book.identity,book);
        CatalogRules activeRules=rules;
        worker.execute(()->{
            BookShortcuts.Pin pin=BookShortcuts.prepare(this,source,book,activeRules);
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing())return;
                if(pin==null)Toast.makeText(this,R.string.book_file_unavailable,Toast.LENGTH_LONG).show();
                else pin.request(this);
            });
        });
    }
    private void continueReading(){
        Book previous=ContinueWidget.last(this);
        if(previous==null){if(!inLibrary())leaveScope();return;}
        Book current=sourceBooks.get(previous.identity);
        if(current!=null&&current.modified==previous.modified&&current.size==previous.size){
            resumeBook(current,BookTreeSources.readGrants(getContentResolver()));
            return;
        }
        // A scan can remove the original path before the widget is tapped.
        // Match the exact content using the same recovery route as pinned books.
        int request=++openRequest;
        shortcutOpening=true;
        openingBook.setVisibility(View.VISIBLE);
        ReadingBackup.readBinding(getApplicationContext(),previous.readerId(),raw->{
            if(isDestroyed()||isFinishing()||request!=openRequest)return;
            String digest=null;
            try{
                JSONObject binding=new JSONObject(raw==null?"{}":raw);
                if(binding.optString("entry").isEmpty())digest=binding.optString("digest");
            }catch(JSONException ignored){}
            if(digest!=null&&digest.matches("[0-9a-f]{64}")){
                checkShortcut(digest,previous,new ArrayList<>(sourceBooks.values()),false);
            }else{
                shortcutOpening=false;
                resumeBook(previous,BookTreeSources.readGrants(getContentResolver()));
            }
        });
    }
    private boolean shortcutOpening;
    private void launchShortcut(Intent intent){
        if(!catalogReady){pendingShortcut=intent;return;}
        if(ContinueWidget.requested(intent)){
            continueReading();
            return;
        }
        String id=intent.getStringExtra(BookShortcuts.EXTRA);
        Book previous=BookShortcuts.lookup(this,id);
        if(previous==null){
            Toast.makeText(this,R.string.book_file_unavailable,Toast.LENGTH_SHORT).show();
            return;
        }
        checkShortcut(id,previous,new ArrayList<>(sourceBooks.values()),false);
    }
    private void checkShortcut(String id,Book previous,List<Book> candidates,boolean picked){
        int request=++openRequest;
        shortcutOpening=true;
        openingBook.setVisibility(View.VISIBLE);
        worker.execute(()->{
            Book found=BookShortcuts.resolve(this,id,previous,candidates,picked);
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing()||request!=openRequest)return;
                shortcutOpening=false;
                if(found==null){
                    hideOpeningBook();
                    missingReading=previous;missingShortcut=id;
                    if(picked)Toast.makeText(this,R.string.shortcut_wrong_file,Toast.LENGTH_LONG).show();
                    offerReadingRecovery();
                    return;
                }
                missingShortcut=null;missingReading=null;
                if(previous.location.equals(found.location)){open(found,true);return;}
                // A book may have been pinned before it was ever opened.
                ReadingBackup.readBinding(getApplicationContext(),previous.readerId(),result->{
                    if(isDestroyed()||isFinishing()||request!=openRequest)return;
                    JSONObject binding=null;
                    try{if(result!=null)binding=new JSONObject(result);}catch(JSONException ignored){}
                    if(binding==null||binding.optString("digest").isEmpty()){
                        shelves.relink(previous.identity,found.identity);
                        BookShortcuts.remember(this,id,found);
                        open(found,true);
                        return;
                    }
                    missingReading=previous;missingShortcut=id;
                    checkReplacement(previous,found,true,request);
                });
            });
        });
    }
    private void pickCover(){
        try{
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),PICK_COVER);
        }catch(ActivityNotFoundException unavailable){
            Toast.makeText(this,R.string.file_picker_unavailable,Toast.LENGTH_SHORT).show();
        }
    }
    private void saveCover(List<String> ids,Bitmap image){
        worker.execute(()->{
            try{
                BookCovers.setCustom(this,ids,image);
            }catch(java.io.IOException|RuntimeException failure){
                runOnUiThread(()->Toast.makeText(this,R.string.cover_failed,Toast.LENGTH_SHORT).show());
                return;
            }
            runOnUiThread(()->{
                if(isDestroyed())return;
                covers.close();
                covers=new CoverLoader(this);
                adapter.notifyDataSetChanged();
            });
        });
    }
    private MenuItem menuAction(PopupMenu menu,String title,Runnable action){
        return menu.getMenu().add(menuLabel(title)).setOnMenuItemClickListener(item->{action.run();return true;});
    }
    private List<Book> selectedFiles(){
        List<Book> files=new ArrayList<>();
        for(String id:selection){
            Book book=sourceBooks.get(id);
            if(book!=null)files.add(bookEdits.apply(book));
        }
        return files;
    }
    private Map<String,List<Book>> selectedRows(){
        Map<String,List<Book>> rows=new LinkedHashMap<>();
        for(Book file:selectedFiles()){
            String key=showCopies?"file:"+file.identity:volumeKey(file);
            rows.computeIfAbsent(key,unused->new ArrayList<>()).add(file);
        }
        return rows;
    }
    private void shareSelection(){
        if(selection.isEmpty()||sharing||deleting)return;
        List<Book> files=selectedFiles();
        if(files.isEmpty())return;
        if(files.size()==1){prepareShare(files,false);return;}
        int books=distinctBooks(files);
        LinearLayout content=new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(22),dp(8),dp(22),0);
        content.addView(label(getString(R.string.book_file_counts,books,files.size()),14,GREEN));
        ListView preview=new ListView(this){
            @Override protected void onMeasure(int widthSpec,int heightSpec){
                int limit=getResources().getDisplayMetrics().heightPixels/3;
                super.onMeasure(widthSpec,MeasureSpec.makeMeasureSpec(limit,MeasureSpec.AT_MOST));
            }
        };
        preview.setDivider(null);
        preview.setAdapter(new BaseAdapter(){
            public int getCount(){return files.size();}
            public Book getItem(int i){return files.get(i);}
            public long getItemId(int i){return i;}
            public boolean areAllItemsEnabled(){return false;}
            public boolean isEnabled(int i){return false;}
            public View getView(int i,View recycled,ViewGroup parent){
                LinearLayout row=(LinearLayout)recycled;
                if(row==null){
                    row=new LinearLayout(LibraryActivity.this);
                    row.setOrientation(LinearLayout.VERTICAL);
                    row.setPadding(0,dp(6),0,dp(6));
                    row.addView(label("",15,INK));
                    TextView path=label("",12,MUTED);
                    path.setMaxLines(2);
                    path.setEllipsize(TextUtils.TruncateAt.END);
                    row.addView(path);
                }
                ((TextView)row.getChildAt(0)).setText(getItem(i).displayTitle());
                ((TextView)row.getChildAt(1)).setText(displayPath(getItem(i)));
                return row;
            }
        });
        content.addView(preview,new LinearLayout.LayoutParams(-1,-2));
        AlertDialog choices=dialog().setTitle(R.string.text_selection_share).setView(content)
            .setNegativeButton(R.string.cancel,null).create();
        for(boolean zip:new boolean[]{false,true}){
            LinearLayout.LayoutParams row=new LinearLayout.LayoutParams(-1,-2);
            row.topMargin=dp(8);
            Button action=button(getString(zip?R.string.share_as_zip:R.string.share_separate_files),false,v->{
                choices.dismiss();
                prepareShare(files,zip);
            });
            content.addView(action,row);
        }
        choices.show();
    }
    private void prepareShare(List<Book> files,boolean archive){
        sharing=true;
        updateSelectionBar();
        if(archive)Toast.makeText(this,R.string.preparing_share_archive,Toast.LENGTH_SHORT).show();
        shareWorker.execute(()->{
            try{
                BookShare.Transfer transfer=BookShare.prepare(getApplicationContext(),files,archive);
                runOnUiThread(()->{
                    sharing=false;
                    if(isDestroyed()||isFinishing()||!resumed){transfer.discard(this);return;}
                    updateSelectionBar();
                    transfer.choose(this);
                });
            }catch(java.io.IOException|SecurityException failure){
                runOnUiThread(()->{
                    sharing=false;
                    if(isDestroyed()||isFinishing())return;
                    updateSelectionBar();
                    Toast.makeText(this,BookShare.failureMessage(failure),Toast.LENGTH_SHORT).show();
                });
            }
        });
    }
    private void markFinished(Set<String> books,boolean fromSelection){
        if(books.isEmpty())return;
        readingStatus.markFinished(books);
        ContinueWidget.refresh(this);
        if(fromSelection){selection.clear();}
        filter();
    }
    private void bindBadges(BookBadges badges,Book book){
        badges.bind(this,book,rowFiles.get(book.identity).size(),
            selecting()||deleting?null:()->showBookCopies(book),sampleWorker,rules,readingStatus);
    }
    private void chooseEdition(Book source){
        List<Book> options=new ArrayList<>();
        for(Book file:sourceBooks.values()){
            if(!file.identity.equals(source.identity)&&!shelves.archive.contains(file.identity)&&
                visibleSource(file)&&EditionSession.text(file))options.add(bookEdits.apply(file));
        }
        String title=CatalogRules.normalize(CoverSearch.clean(source.displayTitle()));
        options.sort(Comparator.comparingInt((Book b)->title.equals(CatalogRules.normalize(CoverSearch.clean(b.displayTitle())))?0:
            !source.author.isEmpty()&&source.author.equalsIgnoreCase(b.author)?1:2).thenComparing(Book::displayTitle));
        LinearLayout form=new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        EditText search=dialogInput(getString(R.string.edition_find));
        form.addView(search);
        ListView list=new ListView(this);
        list.setDivider(null);
        TextView empty=label(getString(R.string.edition_empty),15,MUTED);
        empty.setPadding(dp(20),dp(14),dp(20),dp(14));
        form.addView(empty);
        form.addView(list,new LinearLayout.LayoutParams(-1,Math.min(dp(360),getResources().getDisplayMetrics().heightPixels/3)));
        list.setEmptyView(empty);
        List<Book> shown=new ArrayList<>(options);
        BaseAdapter rows=new BaseAdapter(){
            public int getCount(){return shown.size();}
            public Object getItem(int i){return shown.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View recycled,ViewGroup parent){
                Book b=shown.get(i);
                LinearLayout row;
                if(recycled==null){
                    row=new LinearLayout(LibraryActivity.this);
                    row.setOrientation(LinearLayout.VERTICAL);
                    row.setPadding(dp(22),dp(10),dp(22),dp(10));
                    row.addView(label("",16,INK));
                    row.addView(label("",13,MUTED));
                }else row=(LinearLayout)recycled;
                ((TextView)row.getChildAt(0)).setText(b.displayTitle());
                ((TextView)row.getChildAt(1)).setText((b.author.isEmpty()?"":b.author+"\n")+displayPath(b));
                return row;
            }
        };
        list.setAdapter(rows);
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int count,int after){}
            public void onTextChanged(CharSequence s,int a,int before,int count){}
            public void afterTextChanged(Editable s){
                String query=CatalogRules.normalize(s.toString());
                shown.clear();
                for(Book b:options)if(b.searchText(LibraryActivity.this).contains(query))shown.add(b);
                rows.notifyDataSetChanged();
                list.setSelection(0);
            }
        });
        AlertDialog picker=dialog().setTitle(R.string.edition_choose).setView(form)
            .setNeutralButton(R.string.open_file,(d,w)->{if(pickFile(PICK_EDITION))editionSource=source;})
            .setNegativeButton(R.string.cancel,null).create();
        list.setOnItemClickListener((parent,v,i,id)->{
            Book target=shown.get(i);
            picker.dismiss();
            reviewEdition(source,target);
        });
        picker.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        picker.show();
    }

    private void reviewEdition(Book source,Book target){
        if(!EditionSession.text(target)||source.identity.equals(target.identity)){
            Toast.makeText(this,R.string.edition_unsupported,Toast.LENGTH_LONG).show();
            return;
        }
        compareEditions(Arrays.asList(target,source),false);
    }
    private String editionPlace(Book file){
        int progress=readingStatus.progress(file.identity);
        return readingStatus.isRead(file.identity)?getString(R.string.finished):
            progress>=0?progress+"%":getString(readingStatus.dates(file.identity).isEmpty()?R.string.edition_start:R.string.edition_saved);
    }
    private void choosePrimary(List<Book> files){
        String[] paths=new String[files.size()];
        for(int i=0;i<files.size();i++){
            Book file=files.get(i);
            paths[i]=displayPath(file)+(readingStatus.progress(file.identity)<0?"":"\n"+editionPlace(file));
        }
        dialog().setTitle(R.string.edition_primary).setItems(paths,(d,i)->{
            List<Book> sorted=new ArrayList<>(files);
            sorted.add(0,sorted.remove(i));
            compareEditions(sorted,true);
        }).setNegativeButton(R.string.cancel,null).show();
    }
    private void editionError(){
        Toast.makeText(this,R.string.edition_error,Toast.LENGTH_LONG).show();
    }
    private void compareEditions(List<Book> files,boolean copies){
        if(editionSession!=null)editionSession.close();
        AlertDialog busy=dialog().setMessage(R.string.edition_compare)
            .setNegativeButton(R.string.cancel,(d,w)->editionSession.close())
            .setOnCancelListener(d->editionSession.close()).show();
        editionSession=new EditionSession(this,worker,files,copies,info->{
            if(isDestroyed()||isFinishing())return;
            busy.dismiss();
            if(info==null){editionError();return;}
            showEditionReview(files,info,editionSession);
        });
    }
    private void showEditionReview(List<Book> files,JSONObject info,EditionSession session){
        boolean exact=info.optBoolean("exact");
        JSONArray books=info.optJSONArray("books");
        LinearLayout panel=new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22),dp(4),dp(22),dp(6));
        RadioGroup positions=new RadioGroup(this);
        int selected=0;
        for(int i=0;i<files.size();i++){
            Book file=files.get(i);
            JSONObject state=books.optJSONObject(i);
            TextView heading=label(getString(i==0?R.string.edition_target:R.string.edition_other),13,GREEN);
            heading.setPadding(0,dp(12),0,dp(2));
            panel.addView(heading);
            if(!exact||i==0){
                TextView name=label(file.displayTitle(),16,INK);
                themedText(name,INK,Typeface.BOLD);
                panel.addView(name);
            }
            panel.addView(label(displayPath(file),14,MUTED));
            panel.addView(label(getString(R.string.edition_notes,state.optInt("count")),14,INK));
            JSONArray examples=state.optJSONArray("examples");
            for(int n=0;n<examples.length();n++){
                String excerpt=examples.optString(n).trim();
                if(excerpt.isEmpty())continue;
                TextView line=label(excerpt,13,MUTED);
                line.setSingleLine(true);line.setEllipsize(TextUtils.TruncateAt.END);
                panel.addView(line);
            }
            if(i==0||state.optBoolean("position")){
                RadioButton option=new RadioButton(this);
                option.setId(View.generateViewId());
                option.setTag(i);
                option.setText((!exact?getString(i==0?R.string.edition_target:R.string.edition_other)+"  ":displayPath(file)+"\n")+
                    (state.optBoolean("position")?editionPlace(file):getString(R.string.edition_start)));
                option.setTextSize(15);
                option.setMinHeight(dp(48));
                option.setPadding(dp(6),dp(4),0,dp(4));
                themedText(option,INK,Typeface.NORMAL);
                positions.addView(option);
                if(state.optBoolean("position")&&(!books.optJSONObject(selected).optBoolean("position")||
                        readingStatus.progress(file.identity)>readingStatus.progress(files.get(selected).identity)))selected=i;
            }
        }
        TextView total=label(getString(R.string.edition_total,info.optInt("total")),15,INK);
        total.setPadding(0,dp(14),0,dp(6));
        panel.addView(total);
        if(info.optInt("missed")>0)panel.addView(label(getString(R.string.edition_missing,info.optInt("missed")),14,MUTED));
        if(!exact&&books.optJSONObject(1).optBoolean("hadPosition"))
            panel.addView(label(getString(books.optJSONObject(1).optBoolean("position")?
                R.string.edition_found:R.string.edition_not_found),14,INK));
        if(positions.getChildCount()>1){
            addFieldLabel(panel,getString(R.string.edition_position));
            panel.addView(positions);
        }
        positions.check(positions.findViewWithTag(selected).getId());
        TextView archive=label(getString(R.string.edition_archive),14,MUTED);
        archive.setPadding(0,dp(12),0,0);
        panel.addView(archive);
        ScrollView scroll=new ScrollView(this);
        scroll.addView(panel);
        AlertDialog review=dialog().setTitle(exact?R.string.edition_merge:R.string.edition_change).setView(scroll)
            .setNegativeButton(R.string.cancel,null)
            .setPositiveButton(exact?R.string.edition_confirm:R.string.edition_switch,null).show();
        review.setOnDismissListener(d->session.close());
        review.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            int choice=(Integer)positions.findViewById(positions.getCheckedRadioButtonId()).getTag();
            review.setOnDismissListener(null);
            review.dismiss();
            AlertDialog busy=dialog().setMessage(R.string.edition_apply).setCancelable(false).show();
            session.commit(choice,ok->{
                if(isDestroyed()||isFinishing())return;
                busy.dismiss();
                if(!ok){editionError();return;}
                Book target=files.get(0);
                List<String> old=new ArrayList<>();
                for(int i=1;i<files.size();i++)old.add(files.get(i).identity);
                shelves.consolidate(old,target.identity);
                if(choice!=0)readingStatus.copyStatus(files.get(choice).identity,target.identity);
                selection.clear();
                filter();
                open(target);
            });
        });
    }
    private void showBookCopies(Book book){
        List<Book> group=rowFiles.get(book.identity);
        if(group==null||group.size()<2)return;
        List<Book> files=new ArrayList<>(group);
        String[] paths=new String[files.size()];
        for(int i=0;i<files.size();i++){
            Book file=files.get(i);
            int progress=readingStatus.progress(file.identity);
            String status=readingStatus.isRead(file.identity)?getString(R.string.finished):
                progress>=0?progress+"%":readingStatus.dates(file.identity).isEmpty()?"":getString(R.string.copy_opened);
            paths[i]=displayPath(file)+(status.isEmpty()?"":"\n"+status);
        }
        ArrayAdapter<String> choices=new ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,paths){
            @Override public View getView(int i,View recycled,ViewGroup parent){
                TextView path=recycled==null?label("",15,INK):(TextView)recycled;
                path.setPadding(dp(24),dp(13),dp(24),dp(13));
                path.setMinHeight(dp(48));
                path.setGravity(Gravity.CENTER_VERTICAL);
                path.setText(getItem(i));
                return path;
            }
        };
        AlertDialog.Builder chooser=dialog().setTitle(R.string.copy_choose)
            .setAdapter(choices,(dialog,i)->copyActions(files.get(i)))
            .setNeutralButton(getString(R.string.show_separately),(dialog,w)->setShowCopies(true));
        if(!archiveScope&&EditionSession.mergeable(book))
            chooser.setPositiveButton(R.string.edition_confirm,(d,w)->choosePrimary(files));
        else chooser.setNegativeButton(R.string.close,null);
        chooser.show();
    }
    private void copyActions(Book file){
        String[] actions={getString(R.string.open_copy),getString(archiveScope?R.string.restore_from_archive:R.string.archive_copy),
            getString(R.string.delete_copy)};
        dialog().setTitle(displayPath(file)).setItems(actions,(d,i)->{
            if(i==0)open(file);
            else if(i==1)archiveBooks(Collections.singleton(file.identity));
            else confirmDelete(Collections.singletonList(file),false,getString(R.string.delete_copy_warning,displayPath(file)));
        }).setNegativeButton(R.string.cancel,null).show();
    }
    private String displayPath(Book book){
        if(BookImport.isLocalCopy(this,book))return getString(R.string.private_import,book.name);
        if(book.location.startsWith(getFilesDir().getAbsolutePath()+"/transferred-books/")){
            String folder=new File(book.location).getParentFile().getName();
            return book.name+"  #"+folder.substring(0,Math.min(6,folder.length()));
        }
        if(book.location.startsWith(getFilesDir().getAbsolutePath()+"/"))return book.name+" — "+book.subtitle(this);
        String root=Environment.getExternalStorageDirectory().getAbsolutePath()+"/";
        if(book.identity.startsWith(root))return book.identity.substring(root.length());
        return book.identity.startsWith("/")?book.identity:book.name+" — "+book.subtitle(this);
    }
    private void setShowCopies(boolean value){
        LibraryAnchor anchor=captureAnchor();
        showCopies=value;
        getPreferences(0).edit().putBoolean("show-copies",value).apply();
        filter();restoreAnchor(anchor,true);
    }
    private static boolean defaultDescending(int order){return order==0||order==3||order==4;}
    private String sortName(int order){return getString(SORT_OPTIONS[order]);}
    private CharSequence sortLabel(int order){
        CharSequence label=menuLabel(sortName(order));
        if(order!=sortOrder)return label;
        android.graphics.drawable.Drawable icon=getDrawable(sortDescending?
            R.drawable.library_sort:R.drawable.library_sort_ascending).mutate();
        icon.setTint(appearance.accent);
        icon.setBounds(0,0,dp(20),dp(20));
        SpannableStringBuilder title=new SpannableStringBuilder(label).append("  ");
        title.append("\uFFFC",new android.text.style.ImageSpan(icon,Build.VERSION.SDK_INT>=29?
            android.text.style.DynamicDrawableSpan.ALIGN_CENTER:android.text.style.DynamicDrawableSpan.ALIGN_BOTTOM),
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return title;
    }
    private void chooseSort(){
        hideKeyboard();query.clearFocus();
        PopupMenu menu=new PopupMenu(menuContext(),sortButton);
        if(inLibrary()&&!filtered()&&!searching){
            menuAction(menu,getString(R.string.custom_order),this::chooseShelfToArrange);
        }else if(shelfKey!=null&&!browsingFolders()&&!progressShelf()&&!SmartShelves.isSmart(shelfKey)&&!filtered()&&!searching){
            menuAction(menu,getString(R.string.arrange_shelf),this::arrangeShelf).setEnabled(shown.size()>1);
        }
        if(LibraryShelves.special(shelfKey)){
            if(!filtered()&&!searching&&shown.size()>1)menu.show();
            return;
        }
        if(shelfKey!=null&&!progressShelf()&&!shelves.order(shelfKey).isEmpty()){
            menuAction(menu,getString(R.string.automatic_order),()->{shelves.automatic(shelfKey);filter();});
            menu.show();return;
        }
        for(int order=0;order<SORT_OPTIONS.length;order++){
            MenuItem item=menu.getMenu().add(1,order,order+1,sortLabel(order));
            if(sortOrder==order)item.setChecked(true).setContentDescription(sortButton.getContentDescription());
        }
        menu.getMenu().setGroupCheckable(1,true,true);
        menu.setOnMenuItemClickListener(item->{
            if(item.getGroupId()!=1)return false;
            int next=item.getItemId();
            sortDescending=next==sortOrder?!sortDescending:defaultDescending(next);
            sortOrder=next;
            getPreferences(0).edit().putInt("sort",sortOrder).putBoolean("sort-descending",sortDescending).apply();
            filter();list.setSelection(0);return true;
        });
        menu.show();
    }
    private void chooseShelfToArrange(){
        List<LibraryRow> candidates=new ArrayList<>();
        for(LibraryRow row:topLevelRows)
            if(row.isCollection()&&!SmartShelves.isSmart(row.special)&&row.members.size()>1)candidates.add(row);
        if(candidates.isEmpty()){
            dialog().setTitle(R.string.custom_order).setMessage(R.string.no_shelves_to_order)
                .setPositiveButton(android.R.string.ok,null).show();
            return;
        }
        ExpandableListView picker=new ExpandableListView(this);
        picker.setGroupIndicator(null);
        picker.setDividerHeight(0);
        picker.setAdapter(new ShelfChoices(candidates));
        AlertDialog chooser=dialog().setTitle(R.string.choose_order_shelf).setView(picker)
            .setNegativeButton(R.string.cancel,null).create();
        picker.setOnGroupClickListener((parent,view,index,id)->{
            chooser.dismiss();
            openShelf(candidates.get(index));
            arrangeShelf();
            return true;
        });
        picker.setOnChildClickListener((parent,view,index,child,id)->{
            chooser.dismiss();
            LibraryRow row=candidates.get(index);
            openShelf(row);
            arrangeShelf(row.members.get(child).identity);
            return true;
        });
        chooser.show();
    }

    private final class ShelfChoices extends BaseExpandableListAdapter {
        private final List<LibraryRow> choices;
        ShelfChoices(List<LibraryRow> choices){this.choices=choices;}
        public int getGroupCount(){return choices.size();}
        public LibraryRow getGroup(int group){return choices.get(group);}
        public int getChildrenCount(int group){return getGroup(group).members.size();}
        public Book getChild(int group,int child){return getGroup(group).members.get(child);}
        public long getGroupId(int group){return group;}
        public long getChildId(int group,int child){return child;}
        public boolean hasStableIds(){return false;}
        public boolean isChildSelectable(int group,int child){return true;}
        public View getGroupView(int group,boolean expanded,View recycled,ViewGroup parent){
            ShelfChoice line=recycled==null?new ShelfChoice(true):(ShelfChoice)recycled;
            LibraryRow row=getGroup(group);
            boolean favorite=LibraryShelves.FAVORITES.equals(row.special);
            line.stack.setVisibility(favorite?View.GONE:View.VISIBLE);
            line.jacket.setVisibility(favorite?View.VISIBLE:View.GONE);
            if(!favorite)line.stack.bind(row.members,covers,rules);
            line.name.setText(row.title);
            String kind=row.special!=null?"":getString(row.series!=null?R.string.series:R.string.group)+" — ";
            line.caption.setText(kind+getString(row.series!=null?R.string.volumes_count:R.string.books_count,row.members.size()));
            line.arrow.setRotation(expanded?90:0);
            line.arrow.setContentDescription(getString(expanded?R.string.collapse_shelf:R.string.expand_shelf,row.title));
            line.arrow.setOnClickListener(v->{
                ExpandableListView picker=(ExpandableListView)parent;
                if(picker.isGroupExpanded(group))picker.collapseGroup(group);
                else picker.expandGroup(group,true);
            });
            return line;
        }
        public View getChildView(int group,int child,boolean last,View recycled,ViewGroup parent){
            ShelfChoice line=recycled==null?new ShelfChoice(false):(ShelfChoice)recycled;
            Book book=getChild(group,child);
            line.name.setText(book.displayTitle());
            line.caption.setText(ShelfOrderDialog.byline(LibraryActivity.this,book));
            line.number.setText(String.valueOf(child+1));
            covers.bind(line.image,book,rules);
            return line;
        }
    }

    private final class ShelfChoice extends LinearLayout {
        final TextView name,caption,number;
        final FrameLayout jacket;
        final ImageView image;
        LibraryCoverTile.CoverStack stack;
        ImageButton arrow;
        ShelfChoice(boolean header){
            super(LibraryActivity.this);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(header?20:44),dp(6),dp(10),dp(6));
            if(!header)setBackgroundColor(ReadingAppearance.mix(appearance.paper,appearance.accent,.045f));
            int width=dp(header?38:29),height=dp(header?52:41);
            jacket=new FrameLayout(getContext());
            jacket.setBackground(shape(appearance.control,4));
            jacket.setClipToOutline(true);
            number=label("",12,GREEN);number.setGravity(Gravity.CENTER);
            jacket.addView(number,-1,-1);
            image=new ImageView(getContext());
            image.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            image.setScaleType(header?ImageView.ScaleType.CENTER_INSIDE:ImageView.ScaleType.CENTER_CROP);
            jacket.addView(image,-1,-1);
            addView(jacket,width,height);
            if(header){
                image.setImageResource(R.drawable.library_star);
                image.setColorFilter(appearance.accent);
                stack=new LibraryCoverTile.CoverStack(LibraryActivity.this,true);
                addView(stack,width,height);
            }
            LinearLayout labels=new LinearLayout(getContext());
            labels.setOrientation(VERTICAL);
            labels.setPadding(dp(12),0,dp(6),0);
            name=label("",header?16:14,INK);
            if(header)themedText(name,INK,Typeface.BOLD);
            name.setMaxLines(2);name.setEllipsize(TextUtils.TruncateAt.END);
            caption=label("",13,MUTED);caption.setSingleLine();caption.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(name);labels.addView(caption);
            addView(labels,new LayoutParams(0,-2,1));
            if(header){
                arrow=new ImageButton(getContext(),null,android.R.attr.borderlessButtonStyle);
                arrow.setImageResource(R.drawable.library_disclosure);
                arrow.setColorFilter(appearance.accent);
                arrow.setFocusable(false);
                addView(arrow,dp(48),dp(48));
            }
        }
    }

    private void arrangeShelf(){arrangeShelf(null);}
    private void arrangeShelf(String focusId){
        String key=shelfKey;
        if(key==null||progressShelf()||filtered()||searching||shown.size()<2)return;
        Map<String,List<Book>> files=new HashMap<>(rowFiles);
        ShelfOrderDialog.show(this,shown,covers,rules,focusId,ordered->{
            List<String> ids=new ArrayList<>();
            for(Book book:ordered)for(Book file:files.get(book.identity))ids.add(file.identity);
            shelves.reorder(key,ids);
            LibraryAnchor anchor=captureAnchor();
            filter();restoreAnchor(anchor,true);
        });
    }
    private void showShelfActions(View anchor,LibraryRow row){
        PopupMenu menu=new PopupMenu(menuContext(),anchor);
        menuAction(menu,getString(R.string.open_shelf),()->openShelf(row));
        if(SmartShelves.isSmart(row.special))menuAction(menu,getString(R.string.smart_edit),()->editSmart(smart.rules.get(row.special)));
        else if(!filtered()&&row.members.size()>1)menuAction(menu,getString(R.string.arrange_shelf),()->{openShelf(row);arrangeShelf();});
        if(row.special==null){
            Set<String> ids=new LinkedHashSet<>();
            for(Book book:row.members)for(Book file:rowFiles.get(book.identity))ids.add(file.identity);
            shelfActions(menu,ids);
        }
        menu.show();
    }
    private boolean inLibrary(){return !archiveScope&&shelfKey==null;}
    private boolean progressShelf(){return "progress".equals(shelfKey);}
    private boolean seriesShelf(){return shelfKey!=null&&shelfKey.startsWith("series:");}

    private void updateScopeHeader(){
        boolean shelf=shelfKey!=null;
        headingTitle.setMaxLines(shelf&&!browsingFolders()?2:1);
        headingTitle.setEllipsize(browsingFolders()?TextUtils.TruncateAt.START:TextUtils.TruncateAt.END);
        if(browsingFolders())shelfTitle=folderPath.isEmpty()?getString(R.string.folder_view):folderIndex.title(folderPath);
        backButton.setContentDescription(getString(browsingFolders()&&!folderPath.isEmpty()?R.string.folder_up:R.string.back_to_library));
        backButton.setTooltipText(backButton.getContentDescription());
        if(LibraryShelves.special(shelfKey))shelfTitle=getString(LibraryShelves.QUEUE.equals(shelfKey)?R.string.reading_queue:R.string.favorites);
        headingTitle.setText(progressShelf()?getString(R.string.in_progress):shelf?shelfTitle:getString(archiveScope?R.string.archive:R.string.library));
        backButton.setVisibility(inLibrary()?View.GONE:View.VISIBLE);
        libraryTools.setVisibility(shelf?View.GONE:View.VISIBLE);
        shelfLabel.setVisibility(shelf&&!progressShelf()?View.VISIBLE:View.GONE);
        shelfLabel.setText(SmartShelves.isSmart(shelfKey)?R.string.smart_shelf:seriesShelf()?R.string.series:R.string.group);
        query.setHint(browsingFolders()?R.string.folder_search:shelf?R.string.shelf_search:R.string.library_search_hint);
    }

    private void enterScope(){
        libraryQuery=query.getText().toString();
        libraryAnchor=captureAnchor();
        hideKeyboard();query.clearFocus();
        updateScopeHeader();
        query.setText("");
        list.setSelectionFromTop(0,0);
    }

    private void browseFolders(){
        if(!inLibrary())return;
        folderIndex=new LibraryFolders(this,bookFolders,scanDevice());
        shelfKey="folders";
        enterScope();
        animateShelf(1);
    }

    private void openFolder(LibraryFolders.Row child){
        if(deleting)return;
        if(child.denied){pickBookFolder();return;}
        LibraryAnchor anchor=captureAnchor();
        if(anchor!=null)folderAnchors.put(folderPath,anchor);
        folderPath=child.path;
        updateScopeHeader();
        hideKeyboard();query.clearFocus();
        filter();list.setSelectionFromTop(0,0);
        animateShelf(1);
    }

    private void openArchive(){
        if(!inLibrary())return;
        archiveScope=true;selection.clear();
        enterScope();
    }

    private LibraryFolders smartFolders(){
        if(smartFolders==null)smartFolders=new LibraryFolders(this,bookFolders,scanDevice());
        return smartFolders;
    }

    private boolean smartMatch(SmartShelves.Rule rule,List<Book> files,Map<String,List<String>> groups,long now){
        return rule.accepts(rule.status==StatusFilter.ALL?-1:readingProgress(files),rule.days==0?-1:firstAdded(files),now)
            &&rule.includes(this,files,rule.folder.isEmpty()?null:smartFolders(),groups);
    }

    private void editSmart(SmartShelves.Rule original){
        new SmartShelfDialog(this,smart,smartFolders(),sourceBooks.values(),original,query.getText().toString(),statusFilter)
            .show(rule->{
                if(rule==null){
                    if(SmartShelves.isSmart(shelfKey))leaveScope();else filter();
                }else if(rule.key.equals(shelfKey)){
                    shelfTitle=rule.name;
                    statusFilter=StatusFilter.ALL;
                    updateScopeHeader();
                    query.setText("");
                    list.setSelection(0);
                }else if(original==null)openSmart(rule);
                else filter();
            });
    }

    private void openSmart(SmartShelves.Rule rule){
        parentStatus=statusFilter;
        statusFilter=StatusFilter.ALL;
        shelfKey=rule.key;
        shelfTitle=rule.name;
        enterScope();
        animateShelf(1);
    }

    private void openShelf(LibraryRow row){
        if(SmartShelves.isSmart(row.special)){openSmart(smart.rules.get(row.special));return;}
        shelfKey=row.key();
        shelfTitle=row.title;
        enterScope();
        animateShelf(1);
    }

    private void animateShelf(int direction){
        list.animate().cancel();
        if(!ValueAnimator.areAnimatorsEnabled()){list.setAlpha(1f);list.setTranslationX(0);return;}
        list.setTranslationX(direction*dp(18));
        list.setAlpha(.65f);
        list.animate().translationX(0).alpha(1f).setDuration(150).setInterpolator(new DecelerateInterpolator()).start();
    }

    private void leaveScope(){
        if(deleting||inLibrary())return;
        if(browsingFolders()){
            if(query.length()>0){hideKeyboard();query.clearFocus();query.setText("");return;}
            if(!folderPath.isEmpty()){
                folderPath=LibraryFolders.up(folderPath);
                updateScopeHeader();
                filter();
                list.setSelectionFromTop(0,0);
                restoreAnchor(folderAnchors.remove(folderPath),true);
                animateShelf(-1);
                return;
            }
            folderIndex=null;folderAnchors.clear();
        }
        boolean shelf=shelfKey!=null;
        if(!shelf)selection.clear();
        if(SmartShelves.isSmart(shelfKey))statusFilter=parentStatus;
        archiveScope=false;shelfKey=null;shelfTitle=null;
        updateScopeHeader();
        hideKeyboard();query.clearFocus();query.setText(libraryQuery);restoreAnchor(libraryAnchor,true);
        if(shelf)animateShelf(-1);
    }

    private void setLibraryMode(LibraryMode mode){
        if(libraryMode==mode)return;
        LibraryAnchor anchor=captureAnchor();
        libraryMode=mode;
        getPreferences(0).edit().putString("library-view",mode.name()).apply();
        updateListDivider();
        rebuildVisibleRows();
        adapter.notifyDataSetChanged();
        restoreAnchor(anchor,false);
    }

    private void updateListDivider(){list.setDividerHeight(libraryMode==LibraryMode.COVERS?0:dp(4));}

    private int coverColumns(int width){
        float scale=Math.max(1f,getResources().getConfiguration().fontScale);
        int target=dp(Math.round(110*Math.min(scale,1.5f)));
        return Math.max(1,Math.min(6,(width-dp(20))/target));
    }

    private void adaptCoverColumns(){
        int next=coverColumns(list.getWidth());
        if(isDestroyed()||list.getWidth()==0||next==coverColumns)return;
        LibraryAnchor anchor=captureAnchor();
        coverColumns=next;
        if(libraryMode==LibraryMode.COVERS){
            adapter.notifyDataSetChanged();
            restoreAnchor(anchor,false);
        }
    }

    private LibraryAnchor captureAnchor(){
        int visible=list.getFirstVisiblePosition();
        if(visible>=adapter.getCount())return null;
        int index=adapter.libraryIndex(visible);
        View first=list.getChildAt(0);
        int top=first==null?0:first.getTop()-list.getPaddingTop();
        if(visible<folders.size())return new LibraryAnchor("folder:"+folders.get(visible).path,visible,top);
        return new LibraryAnchor(libraryRows.get(index).rowKey(),index,top);
    }

    private void restoreAnchor(LibraryAnchor anchor,boolean keepOffset){
        if(anchor==null)return;
        if(anchor.key.startsWith("folder:")){
            int row=Math.min(anchor.index,Math.max(0,folders.size()-1));
            for(int i=0;i<folders.size();i++)if(anchor.key.equals("folder:"+folders.get(i).path)){row=i;break;}
            list.setSelectionFromTop(row,keepOffset?anchor.top:0);
            return;
        }
        if(libraryRows.isEmpty())return;
        int index=Math.min(anchor.index,libraryRows.size()-1);
        for(int i=0;i<libraryRows.size();i++)if(libraryRows.get(i).rowKey().equals(anchor.key)){
            index=i;break;
        }
        list.setSelectionFromTop(adapter.displayIndex(index),keepOffset?anchor.top:0);
    }
    private void showSources(){
        hideKeyboard();query.clearFocus();
        new LibrarySettings(true).show();
    }

    private void showLibrarySettings(){
        hideKeyboard();query.clearFocus();
        new LibrarySettings().show();
    }

    private boolean usesLauncherAliasAsTaskRoot(){
        ActivityManager manager=getSystemService(ActivityManager.class);
        for(ActivityManager.AppTask task:manager.getAppTasks()){
            ActivityManager.RecentTaskInfo info=task.getTaskInfo();
            if(info==null||info.id!=getTaskId()||info.baseIntent==null)continue;
            return LauncherIcon.current(this).component(this).equals(info.baseIntent.getComponent());
        }
        return false;
    }

    private void completeLauncherIconChange(){
        String selection=getIntent().getStringExtra(CHANGE_LAUNCHER_ICON);
        getIntent().removeExtra(CHANGE_LAUNCHER_ICON);
        try{LauncherIcon.valueOf(selection).select(this);}
        catch(RuntimeException failure){
            Toast.makeText(this,R.string.launcher_icon_failed,Toast.LENGTH_SHORT).show();
        }
        query.setText(getIntent().getStringExtra("launcher-settings-search"));
        librarySettings.post(()->{
            if(isFinishing()||isDestroyed())return;
            LibrarySettings settings=new LibrarySettings();
            settings.iconsOpen=true;
            settings.notesOpen=getIntent().getBooleanExtra("launcher-settings-notes",false);
            settings.show();
            settings.showApp();
        });
    }

    private final class LibrarySettings {
        private final LinearLayout form=new LinearLayout(LibraryActivity.this);
        private final ScrollView scroll=new ScrollView(LibraryActivity.this);
        private final android.app.Dialog panel;
        private final TextView sheetTitle;
        private final ImageButton up;
        private final boolean sources;
        private NetworkLibrary network;
        private int page;
        private boolean checking,notesOpen,iconsOpen;
        private int updateStatus;
        private AppUpdates.Release release=AppUpdates.cached(LibraryActivity.this);
        private TextView status,notes;
        private Button check,download,whatsNew;
        private LinearLayout iconChoices;
        private Button iconToggle;

        LibrarySettings(){this(false);}

        LibrarySettings(boolean sources){
            this.sources=sources;
            panel=new android.app.Dialog(LibraryActivity.this);
            panel.requestWindowFeature(Window.FEATURE_NO_TITLE);
            panel.setCanceledOnTouchOutside(true);
            LinearLayout body=new LinearLayout(LibraryActivity.this);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(18),dp(12),dp(18),dp(18));
            LinearLayout bar=new LinearLayout(LibraryActivity.this);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            up=iconButton(R.drawable.library_back,getString(R.string.back_to_library_settings),this::goBack);
            bar.addView(up,new LinearLayout.LayoutParams(dp(42),dp(44)));
            sheetTitle=label("",21,INK);
            themedText(sheetTitle,INK,Typeface.BOLD);
            sheetTitle.setPadding(dp(8),dp(8),dp(6),dp(8));
            if(Build.VERSION.SDK_INT>=28)sheetTitle.setAccessibilityHeading(true);
            bar.addView(sheetTitle,new LinearLayout.LayoutParams(0,-2,1));
            ImageButton close=iconButton(R.drawable.library_close,getString(R.string.done),panel::dismiss);
            for(ImageButton icon:new ImageButton[]{up,close})icon.setBackground(buttonBackground(Color.TRANSPARENT,appearance.pressed,22));
            bar.addView(close,new LinearLayout.LayoutParams(dp(44),dp(44)));
            body.addView(bar,new LinearLayout.LayoutParams(-1,-2));
            form.setOrientation(LinearLayout.VERTICAL);
            form.setPadding(0,dp(8),0,dp(4));
            scroll.addView(form);
            body.addView(scroll,new LinearLayout.LayoutParams(-1,-2));
            panel.setContentView(body);
            Window window=panel.getWindow();
            window.setGravity(Gravity.BOTTOM);
            window.setBackgroundDrawable(shape(appearance.paper,22));
            window.setDimAmount(.28f);
            WindowManager.LayoutParams layout=window.getAttributes();
            layout.y=dp(10);
            window.setAttributes(layout);
        }

        void show(){
            if(sources)showSourcesHome();else showHome();
            panel.show();
            int width=dp(Math.min(480,getResources().getConfiguration().screenWidthDp-20));
            panel.getWindow().setLayout(width,ViewGroup.LayoutParams.WRAP_CONTENT);
            if(Build.VERSION.SDK_INT>=33){
                android.window.OnBackInvokedDispatcher back=panel.getOnBackInvokedDispatcher();
                android.window.OnBackInvokedCallback callback=this::goBack;
                back.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,callback);
                panel.setOnDismissListener(d->back.unregisterOnBackInvokedCallback(callback));
            }else{
                panel.setOnKeyListener((d,key,event)->{
                    if(key!=KeyEvent.KEYCODE_BACK)return false;
                    if(event.getAction()==KeyEvent.ACTION_UP)goBack();
                    return true;
                });
            }
        }

        private void goBack(){
            if(network!=null){
                if(network.back())return;
                network.close();network=null;
                up.setContentDescription(getString(R.string.back_to_library_settings));
                showSourcesHome();
                return;
            }
            if(page==R.string.library_settings||page==R.string.book_sources)panel.dismiss();
            else if(page==R.string.open_source_licenses)showApp();
            else if(sources)showSourcesHome();
            else showHome();
        }

        private void openPage(int title){
            page=title;
            sheetTitle.setText(title);
            up.setVisibility(title==R.string.library_settings||title==R.string.book_sources?View.GONE:View.VISIBLE);
            form.removeAllViews();
            scroll.scrollTo(0,0);
        }

        private Button link(int title,int icon,Runnable action){
            Button row=settingsLink(form,title,action);
            row.setMinHeight(dp(54));
            row.setCompoundDrawablePadding(dp(16));
            android.graphics.drawable.Drawable glyph=getDrawable(icon).mutate();
            glyph.setTint(appearance.accent);
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(glyph,null,null,null);
            return row;
        }

        private void showHome(){
            openPage(R.string.library_settings);
            link(R.string.library_layout,R.drawable.library_layout,this::showLayout);
            link(R.string.start_screen,R.drawable.library_home,this::showStartScreen);
            link(R.string.year_review,R.drawable.library_gift,()->{
                panel.dismiss();
                YearReview.show(LibraryActivity.this,readingStatus,sourceBooks,shareWorker);
            });
            link(R.string.archive,R.drawable.library_archive,()->{panel.dismiss();openArchive();});
            link(R.string.transfer_sync_title,R.drawable.library_transfer,()->{panel.dismiss();openTransfer(null);});
            settingsDivider(form);
            Button app=link(R.string.library_app_settings,R.drawable.library_info,this::showApp);
            if(hasAppUpdate()){
                app.setContentDescription(getString(R.string.library_app_settings_update_available));
                bindAppearance(app,a->app.setTextColor(a.accent));
            }
        }

        private void showStartScreen(){
            openPage(R.string.start_screen);
            RadioGroup choices=new RadioGroup(LibraryActivity.this);
            StartScreen selected=startScreen();
            for(StartScreen option:StartScreen.values()){
                RadioButton item=new RadioButton(LibraryActivity.this);
                item.setId(View.generateViewId());
                item.setText(option.label);
                item.setTextSize(16);
                item.setMinHeight(dp(52));
                item.setPaddingRelative(dp(12),dp(6),dp(6),dp(6));
                bindAppearance(item,a->{
                    item.setTypeface(a.typeface);
                    item.setTextColor(a.ink);
                    item.setButtonTintList(ColorStateList.valueOf(a.accent));
                });
                choices.addView(item,new RadioGroup.LayoutParams(-1,-2));
                item.setChecked(option==selected);
                item.setOnClickListener(v->getPreferences(0).edit().putString("start-screen",option.name()).apply());
            }
            form.addView(choices);
            TextView hint=label(getString(R.string.start_screen_hint),14,MUTED);
            hint.setPadding(dp(6),dp(12),dp(6),dp(8));
            form.addView(hint);
        }

        private void showSourcesHome(){
            openPage(R.string.book_sources);
            link(R.string.open_file,R.drawable.library_file,()->{panel.dismiss();pickFile();});
            if(inLibrary())link(R.string.folder_view,R.drawable.library_folder_tree,()->{panel.dismiss();browseFolders();});
            if(bookFolders.folders().isEmpty())
                link(R.string.connect_book_folder,R.drawable.library_open_file,()->{panel.dismiss();pickBookFolder();});
            else link(R.string.connected_book_folders,R.drawable.library_open_file,this::showBookFolders);
            link(R.string.net_find,R.drawable.library_network,this::openNetwork);
            settingsDivider(form);
            libraryToggle(form,getString(R.string.scan_all_folders),scanDevice(),enabled->{
                panel.dismiss();
                if(enabled)requestAllFilesScan();
                else setDeviceScan(false);
            });
            link(R.string.exclusions,R.drawable.library_exclude,()->{panel.dismiss();editRules();});
            List<String> skipped=new ArrayList<>();
            for(String type:new String[]{"PDF","TXT"})if(!rules.allowsExtension("book."+type))skipped.add(type);
            if(!skipped.isEmpty()){
                TextView hint=label(getString(R.string.scan_skips_formats,String.join(", ",skipped)),13,MUTED);
                hint.setPadding(dp(48),0,dp(12),dp(10));
                hint.setOnClickListener(v->{panel.dismiss();editRules();});
                form.addView(hint);
            }
            link(R.string.refresh_library,R.drawable.library_refresh,()->{panel.dismiss();requestScan();});
            if(!scanReport.lines.isEmpty())link(R.string.scan_report,R.drawable.library_report,LibraryActivity.this::showScanReport);
        }

        private void openNetwork(){
            openPage(R.string.net_find);
            up.setContentDescription(getString(R.string.net_back));
            winter.catalog(true);
            network=new NetworkLibrary(LibraryActivity.this,form,scroll,sheetTitle,
                    ()->new ArrayList<>(sourceBooks.values()),book->{
                        panel.dismiss();
                        accept(book,true,null);
                    },()->winter.catalog(false));
            network.home();
        }

        private void showBookFolders(){
            openPage(R.string.connected_book_folders);
            Set<Uri> grants=BookTreeSources.readGrants(getContentResolver());
            bookFolders.folders().forEach((tree,name)->{
                String label=grants.contains(tree)?name:getString(R.string.book_folder_disconnected,name);
                settingsAction(form,label,v->confirmDisconnect(tree,name));
            });
            settingsAction(form,getString(R.string.connect_book_folder),v->{panel.dismiss();pickBookFolder();});
        }

        private void confirmDisconnect(Uri tree,String name){
            dialog().setTitle(name).setMessage(R.string.disconnect_book_folder_detail)
                .setPositiveButton(R.string.disconnect_book_folder,(d,w)->{
                    bookFolders.disconnect(tree);
                    scan(false);
                    showBookFolders();
                }).setNegativeButton(R.string.cancel,null).show();
        }

        private void showLayout(){
            openPage(R.string.library_layout);
            LinearLayout choices=new LinearLayout(LibraryActivity.this);
            int[] labels={R.string.layout_list,R.string.library_view_covers,R.string.layout_compact};
            int[] icons={R.drawable.library_layout,R.drawable.library_grid,R.drawable.library_compact};
            android.content.res.Configuration config=getResources().getConfiguration();
            boolean vertical=(config.screenWidthDp-56)/config.fontScale<270;
            if(vertical)choices.setOrientation(LinearLayout.VERTICAL);
            for(LibraryMode mode:LibraryMode.values()){
                Button item=new Button(LibraryActivity.this);
                item.setAllCaps(false);item.setTextSize(vertical?15:13);
                if(vertical)item.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
                item.setStateListAnimator(null);item.setBackgroundTintList(null);
                item.setText(vertical?mode.label:labels[mode.ordinal()]);
                item.setContentDescription(getString(mode.label));
                item.setSelected(mode==libraryMode);
                item.setCompoundDrawablePadding(dp(7));
                bindAppearance(item,a->{
                    boolean active=item.isSelected();
                    int tint=active?a.accent:a.muted;
                    android.graphics.drawable.Drawable icon=getDrawable(icons[mode.ordinal()]).mutate();
                    icon.setTint(tint);
                    if(vertical)item.setCompoundDrawablesRelativeWithIntrinsicBounds(icon,null,null,null);
                    else item.setCompoundDrawablesRelativeWithIntrinsicBounds(null,icon,null,null);
                    item.setTextColor(tint);item.setTypeface(a.typeface,active?Typeface.BOLD:Typeface.NORMAL);
                    item.setBackground(buttonBackground(active?a.control:Color.TRANSPARENT,a.pressed,12));
                    item.setPadding(dp(vertical?12:2),dp(12),dp(vertical?8:2),dp(12));
                });
                item.setOnClickListener(v->{
                    setLibraryMode(mode);
                    for(int i=0;i<choices.getChildCount();i++){
                        View option=choices.getChildAt(i);
                        option.setSelected(option==item);repaint(option);
                    }
                });
                choices.addView(item,vertical?new LinearLayout.LayoutParams(-1,-2):new LinearLayout.LayoutParams(0,-1,1));
            }
            choices.setBaselineAligned(false);
            form.addView(choices,new LinearLayout.LayoutParams(-1,-2));
            settingsDivider(form);
            libraryToggle(form,getString(R.string.group_by_series),groupSeries,checked->{
                groupSeries=checked;getPreferences(0).edit().putBoolean("group-series",checked).apply();filter();
            });
            libraryToggle(form,getString(R.string.show_custom_groups),groupShelves,checked->{
                groupShelves=checked;getPreferences(0).edit().putBoolean("group-shelves",checked).apply();filter();
            });
            libraryToggle(form,getString(R.string.show_copies_separately),showCopies,LibraryActivity.this::setShowCopies);
            settingsDivider(form);
            settingsSection(form,getString(R.string.winter_effects));
            winterOption(R.string.winter_snow,WinterDecor.SNOW);
            winterOption(R.string.winter_lights,WinterDecor.LIGHTS);
        }

        private void winterOption(int label,String key){
            libraryToggle(form,getString(label),getPreferences(0).getBoolean(key,true),checked->{
                getPreferences(0).edit().putBoolean(key,checked).apply();
                winter.refresh();
            });
        }

        private void showApp(){
            openPage(R.string.library_app_settings);
            AppUpdates.Release cached=AppUpdates.cached(LibraryActivity.this);
            if(cached!=null)release=cached;
            status=detail();
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            check=settingsLink(form,R.string.check_for_app_updates,this::checkNow);
            download=settingsAction(form,getString(R.string.download_app_update),v->download());
            settingsDivider(form);
            whatsNew=settingsLink(form,R.string.app_whats_new,()->{notesOpen=!notesOpen;renderApp();});
            notes=detail();
            iconToggle=settingsLink(form,R.string.launcher_icon,this::toggleIcons);
            iconChoices=new LinearLayout(LibraryActivity.this);
            iconChoices.setGravity(Gravity.CENTER);
            iconChoices.setPadding(0,0,0,dp(8));
            form.addView(iconChoices,new LinearLayout.LayoutParams(-1,-2));
            settingsLink(form,R.string.open_source_licenses,this::showLicenses);
            renderIcons();
            renderApp();
        }

        private void toggleIcons(){
            iconsOpen=!iconsOpen;
            renderIcons();
        }

        private void renderIcons(){
            iconToggle.setSelected(iconsOpen);
            iconChoices.setVisibility(iconsOpen?View.VISIBLE:View.GONE);
            if(!iconsOpen||iconChoices.getChildCount()!=0)return;
            LauncherIcon current=LauncherIcon.current(LibraryActivity.this);
            for(LauncherIcon icon:LauncherIcon.values()){
                ImageButton option=new ImageButton(LibraryActivity.this);
                option.setImageResource(icon.drawable);
                option.setScaleType(ImageView.ScaleType.FIT_CENTER);
                option.setContentDescription(getString(icon.label));
                option.setSelected(icon==current);
                option.setStateListAnimator(null);
                option.setBackgroundTintList(null);
                bindAppearance(option,a->{
                    StateListDrawable background=buttonBackground(option.isSelected()?a.control:Color.TRANSPARENT,a.pressed,12);
                    option.setBackground(background);
                    option.setPadding(dp(13),dp(13),dp(13),dp(13));
                });
                option.setOnClickListener(v->{
                    if(option.isSelected())return;
                    try{
                        if(usesLauncherAliasAsTaskRoot()){
                            // Android removes tasks rooted at a launcher alias when that alias is disabled.
                            startActivity(new Intent(LibraryActivity.this,LibraryIconSettingsActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                                .putExtra(CHANGE_LAUNCHER_ICON,icon.name())
                                .putExtra("launcher-settings-search",query.getText().toString())
                                .putExtra("launcher-settings-notes",notesOpen));
                            return;
                        }
                        icon.select(LibraryActivity.this);
                        for(int i=0;i<iconChoices.getChildCount();i++){
                            View child=iconChoices.getChildAt(i);
                            child.setSelected(child==option);
                            repaint(child);
                        }
                    }catch(RuntimeException failure){
                        Toast.makeText(LibraryActivity.this,R.string.launcher_icon_failed,Toast.LENGTH_SHORT).show();
                    }
                });
                LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(0,dp(66),1);
                size.setMargins(dp(2),0,dp(2),0);
                iconChoices.addView(option,size);
            }
        }

        private void showLicenses(){
            openPage(R.string.open_source_licenses);
            for(ThirdPartyLicenses.Entry entry:ThirdPartyLicenses.entries(LibraryActivity.this))
                settingsAction(form,entry.name,v->ThirdPartyLicenses.show(LibraryActivity.this,entry));
        }

        private TextView detail(){
            TextView detail=label("",14,MUTED);
            themedText(detail,MUTED,Typeface.NORMAL);
            detail.setPadding(dp(12),dp(8),dp(12),dp(8));
            form.addView(detail);
            return detail;
        }

        private void renderApp(){
            boolean newer=websiteUpdates&&installedApp!=null&&release!=null&&release.code>installedVersionCode();
            String version=installedApp==null?"":installedApp.versionName;
            if(updateStatus==R.string.app_update_check_failed||updateStatus==R.string.app_update_no_browser||checking){
                status.setText(checking?R.string.checking_for_app_updates:updateStatus);
            }else if(newer){
                status.setText(getString(R.string.app_update_available,version,release.version));
            }else{
                status.setText(getString(updateStatus==R.string.app_up_to_date?R.string.app_up_to_date:R.string.app_version,version));
            }
            check.setVisibility(websiteUpdates&&installedApp!=null?View.VISIBLE:View.GONE);
            check.setEnabled(!checking);
            download.setVisibility(newer?View.VISIBLE:View.GONE);
            download.setEnabled(!checking);
            List<String> contents=newer?release.notes(getString(R.string.ui_language_tag)):Collections.emptyList();
            String notesVersion=contents.isEmpty()?version:release.version;
            if(contents.isEmpty())contents=Arrays.asList(getResources().getStringArray(R.array.app_release_notes));
            whatsNew.setVisibility(contents.isEmpty()?View.GONE:View.VISIBLE);
            if(!contents.isEmpty())whatsNew.setText(getString(R.string.app_whats_new,notesVersion));
            whatsNew.setSelected(notesOpen);
            notes.setVisibility(notesOpen&&!contents.isEmpty()?View.VISIBLE:View.GONE);
            notes.setText(TextUtils.join("\n\n",contents));
        }

        private void checkNow(){
            if(checking)return;
            checking=true;
            renderApp();
            AppUpdates.check(LibraryActivity.this).whenComplete((found,error)->runOnUiThread(()->{
                if(isFinishing()||isDestroyed()||!panel.isShowing())return;
                checking=false;
                updateStatus=error==null?R.string.app_up_to_date:R.string.app_update_check_failed;
                if(found!=null)release=found;
                if(page==R.string.library_app_settings)renderApp();
            }));
        }

        private void download(){
            if(release==null)return;
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,release.downloadUri()).addCategory(Intent.CATEGORY_BROWSABLE));
            }catch(ActivityNotFoundException error){
                updateStatus=R.string.app_update_no_browser;
                renderApp();
            }
        }
    }

    private Button settingsLink(LinearLayout form,int text,Runnable action){
        Button row=new Button(this,null,android.R.attr.borderlessButtonStyle);
        row.setText(text);row.setAllCaps(false);row.setTextSize(16);
        row.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        row.setMinHeight(dp(48));row.setStateListAnimator(null);row.setBackgroundTintList(null);
        bindAppearance(row,a->{
            row.setTypeface(a.typeface,Typeface.NORMAL);
            row.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},
                new int[]{a.muted,a.ink}));
            row.setBackground(buttonBackground(Color.TRANSPARENT,a.pressed,8));
            row.setPaddingRelative(dp(12),dp(7),dp(12),dp(7));
        });
        row.setOnClickListener(v->action.run());
        form.addView(row,new LinearLayout.LayoutParams(-1,-2));
        return row;
    }
    private void settingsDivider(LinearLayout form){
        View divider=new View(this);
        bindAppearance(divider,a->divider.setBackgroundColor(a.line));
        LinearLayout.LayoutParams line=new LinearLayout.LayoutParams(-1,dp(1));
        line.setMargins(dp(12),dp(5),dp(12),dp(5));
        form.addView(divider,line);
    }

    private void readLibraryNotes(java.util.function.Consumer<List<LibraryNotes.Entry>> loaded){
        ReadingBackup.readNotes(getApplicationContext(),result->{
            if(isDestroyed()||isFinishing())return;
            try{
                Map<String,Book> books=new HashMap<>();
                for(Book b:sourceBooks.values())books.put(b.readerId(),bookEdits.apply(b));
                for(Book b:opened.values())books.putIfAbsent(b.readerId(),bookEdits.apply(b));
                List<LibraryNotes.Entry> notes=LibraryNotes.read(new JSONObject(result==null?"null":result),
                    books,getString(R.string.notes_unknown_book));
                loaded.accept(notes);
            }catch(JSONException failure){
                Toast.makeText(this,R.string.notes_load_failed,Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showLibraryNotes(){
        hideKeyboard();
        query.clearFocus();
        LibraryNotes.show(this,this::readLibraryNotes,this::openLibraryNote,this::chooseNotesFile);
    }

    private void openLibraryNote(LibraryNotes.Entry note){
        Book b=note.book;
        if(b==null||!(b.isDocument()?canReadDocument(b):new File(b.location).isFile())){
            Toast.makeText(this,R.string.notes_book_unavailable,Toast.LENGTH_LONG).show();
            return;
        }
        try{open(b,true,false,note.target());}
        catch(JSONException failure){Toast.makeText(this,R.string.notes_load_failed,Toast.LENGTH_LONG).show();}
    }

    private void chooseNotesFile(List<LibraryNotes.Entry> notes,boolean markdown){
        if(pendingNotesFile!=null)return;
        // Keep the exact selection across picker recreations without putting book text in a Bundle.
        String title=getString(R.string.library_notes);
        String name="notes-"+UUID.randomUUID();
        File snapshot=new File(getCacheDir(),name);
        worker.execute(()->{
            try(java.io.OutputStream out=new java.io.FileOutputStream(snapshot)){
                String text=markdown?LibraryNotes.markdown(notes,title):LibraryNotes.plainText(notes,title);
                out.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }catch(java.io.IOException failure){
                snapshot.delete();
                runOnUiThread(()->Toast.makeText(this,R.string.notes_export_failed,Toast.LENGTH_LONG).show());
                return;
            }
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing()||pendingNotesFile!=null){snapshot.delete();return;}
                pendingNotesFile=name;
                Intent selector=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(markdown?"text/markdown":"text/plain")
                    .putExtra(Intent.EXTRA_TITLE,markdown?"tapex-notes.md":"tapex-notes.txt");
                try{startActivityForResult(selector,EXPORT_NOTES);}
                catch(ActivityNotFoundException failure){
                    exportNotes(null);
                    Toast.makeText(this,R.string.file_picker_unavailable,Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void exportNotes(Uri uri){
        if(pendingNotesFile==null)return;
        File snapshot=new File(getCacheDir(),pendingNotesFile);
        pendingNotesFile=null;
        if(uri==null){snapshot.delete();return;}
        worker.execute(()->{
            int feedback=R.string.notes_export_saved;
            try(java.io.InputStream input=new java.io.FileInputStream(snapshot);
                java.io.OutputStream target=getContentResolver().openOutputStream(uri,"wt")){
                if(target==null)throw new java.io.IOException();
                byte[] buffer=new byte[16384];
                for(int n;(n=input.read(buffer))!=-1;)target.write(buffer,0,n);
            }catch(java.io.IOException|SecurityException failure){feedback=R.string.notes_export_failed;}
            finally{snapshot.delete();}
            int message=feedback;
            runOnUiThread(()->{
                if(!isDestroyed()&&!isFinishing())Toast.makeText(this,message,Toast.LENGTH_LONG).show();
            });
        });
    }
    private void settingsSection(LinearLayout form,String name){
        TextView heading=label(name,13,GREEN);themedText(heading,GREEN,Typeface.BOLD);
        heading.setPadding(0,dp(12),0,dp(4));form.addView(heading);
    }
    private void libraryToggle(LinearLayout form,String title,boolean checked,java.util.function.Consumer<Boolean> change){
        Switch toggle=new Switch(this);toggle.setText(title);themedSwitch(toggle);toggle.setMinHeight(dp(48));
        toggle.setPadding(dp(12),dp(6),dp(10),dp(6));toggle.setTextSize(16);toggle.setSwitchPadding(dp(10));
        toggle.setChecked(checked);toggle.setOnCheckedChangeListener((view,value)->change.accept(value));
        form.addView(toggle,new LinearLayout.LayoutParams(-1,-2));
    }
    private Button settingsAction(LinearLayout form,String title,View.OnClickListener listener){
        Button control=button(title,false,listener);
        control.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
        LinearLayout.LayoutParams row=new LinearLayout.LayoutParams(-1,dp(44));row.topMargin=dp(5);
        form.addView(control,row);
        return control;
    }
    private void archiveSelection(){archiveBooks(new LinkedHashSet<>(selection));}
    private void archiveBooks(Set<String> identities){
        if(archiveScope)shelves.archive.removeAll(identities);else shelves.archive.addAll(identities);
        shelves.save();selection.clear();filter();
    }
    private void chooseGroup(){chooseGroup(new LinkedHashSet<>(selection));}
    private void chooseGroup(Set<String> identities){
        List<String> groups=new ArrayList<>(shelves.groups.keySet());
        if(groups.isEmpty()){newGroup(identities,()->{});return;}
        CharSequence[] labels=new CharSequence[groups.size()];
        boolean[] checked=new boolean[groups.size()];
        boolean[] touched=new boolean[groups.size()];
        for(int i=0;i<groups.size();i++){
            String name=groups.get(i);
            Set<String> members=shelves.groups.get(name);
            int count=0;
            for(String id:identities)if(members.contains(id))count++;
            checked[i]=count==identities.size();
            labels[i]=count==0||checked[i]?name:getString(R.string.group_partial,name,count,identities.size());
        }
        Runnable update=()->{
            for(int i=0;i<groups.size();i++){
                if(!touched[i])continue;
                Set<String> members=shelves.groups.get(groups.get(i));
                if(checked[i])members.addAll(identities);
                else members.removeAll(identities);
            }
            shelves.groups.values().removeIf(Set::isEmpty);
        };
        AlertDialog choices=dialog().setTitle(R.string.groups)
            .setMultiChoiceItems(labels,checked,(d,i,value)->{checked[i]=value;touched[i]=true;})
            .setNeutralButton(R.string.new_group,null)
            .setNegativeButton(R.string.cancel,null)
            .setPositiveButton(R.string.save,(d,w)->{
                update.run();
                shelves.save();
                selection.clear();filter();
            }).show();
        choices.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->
            newGroup(identities,()->{choices.dismiss();update.run();}));
    }
    private void newGroup(Set<String> identities,Runnable beforeSave){
        EditText name=dialogInput(getString(R.string.group_name));
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(45)});
        AlertDialog dialog=dialog().setTitle(getString(R.string.new_group)).setView(name)
            .setNegativeButton(getString(R.string.cancel),null).setPositiveButton(getString(R.string.save),(d,w)->{
                beforeSave.run();
                shelves.addTo(name.getText().toString().trim(),identities);
                selection.clear();filter();
            }).create();
        dialog.show();
        validateInput(name,dialog,text->!text.trim().isEmpty());
    }
    private EditText dialogInput(String hint){
        EditText input=new EditText(this);input.setSingleLine();input.setHint(hint);
        input.setPadding(dp(20),dp(12),dp(20),dp(12));input.setMinHeight(dp(48));
        return input;
    }
    private void validateInput(EditText input,AlertDialog dialog,java.util.function.Predicate<String> accepted){
        Button action=dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        action.setEnabled(accepted.test(input.getText().toString()));
        input.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int n,int after){}
            public void onTextChanged(CharSequence s,int a,int before,int n){action.setEnabled(accepted.test(s.toString()));}
            public void afterTextChanged(Editable s){}
        });
    }
    private void chooseBookToEdit(){
        List<Book> books=new ArrayList<>();
        for(List<Book> copies:selectedRows().values())books.add(copies.get(0));
        if(books.isEmpty())return;
        if(books.size()==1){editBook(books.get(0));return;}
        List<String> titles=new ArrayList<>();
        titles.add(getString(R.string.edit_selected_series));
        for(Book book:books)titles.add(book.displayTitle());
        dialog().setTitle(getString(R.string.choose_book_to_edit))
            .setItems(titles.toArray(new String[0]),(dialog,i)->{
                if(i==0)editSeries(books);
                else editBook(books.get(i-1));
            }).setNegativeButton(getString(R.string.cancel),null).show();
    }
    private void editSeries(List<Book> books){
        Set<String> identities=new LinkedHashSet<>(selection);
        Book first=books.get(0);
        boolean same=books.stream().allMatch(book->book.seriesKey().equals(first.seriesKey()));
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(22),dp(8),dp(22),dp(10));
        AutoCompleteTextView field=seriesField(form,same?first.series:"",same?first.seriesKey():"");
        AlertDialog dialog=dialog().setTitle(getString(R.string.series_for_selection))
            .setView(form).setNegativeButton(getString(R.string.cancel),null)
            .setNeutralButton(getString(R.string.clear_series),(d,w)->saveSeries(identities,"",""))
            .setPositiveButton(getString(R.string.save),(d,w)->{
                String series=field.getText().toString().trim(),key=selectedSeries(field,series);
                saveSeries(identities,series,key.isEmpty()?Book.seriesKey(series,first.author):key);
            }).create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.show();
        validateInput(field,dialog,text->!text.trim().isEmpty());
    }
    private void saveSeries(Set<String> identities,String series,String key){
        saveBookFiles(identities,null,null,series,0,key,null,false);
    }

    private void saveBookFiles(Set<String> identities,String title,String author,String series,double volume,
                                String key,Bitmap image,boolean artworkChanged){
        List<Book> targets=new ArrayList<>();
        for(String id:identities){
            Book book=sourceBooks.get(id);
            if(book!=null)targets.add(book);
        }
        if(targets.isEmpty())return;
        if(targets.size()>1){
            dialog().setTitle(R.string.edit_book).setMessage(getString(R.string.edit_multiple,targets.size()))
                .setPositiveButton(R.string.save,(d,w)->writeBooks(targets,title,author,series,volume,key,image,artworkChanged))
                .setNegativeButton(R.string.cancel,null).show();
        }else writeBooks(targets,title,author,series,volume,key,image,artworkChanged);
    }

    private void writeBooks(List<Book> targets,String title,String author,String series,double volume,
                             String key,Bitmap image,boolean artworkChanged){
        AlertDialog busy=dialog().setMessage(R.string.edit_writing).setCancelable(false).show();
        CatalogRules active=rules;
        worker.execute(()->{
            Map<String,Book> written=new HashMap<>();
            Set<String> failed=new LinkedHashSet<>();
            List<String> failedIds=new ArrayList<>();
            for(Book source:targets){
                if(Thread.currentThread().isInterrupted())break;
                try{
                    boolean groupOnly=title==null;
                    double index=groupOnly&&!series.isEmpty()?bookEdits.apply(source).volume:volume;
                    Bitmap art=image;
                    if(!groupOnly&&!artworkChanged&&BookCovers.hasCustom(this,source.readerId()))
                        art=BookCovers.load(this,source,active);
                    boolean seriesChanged=!series.equals(source.series)||index!=source.volume;
                    BookXml edit=new BookXml(groupOnly||title.equals(source.title)||source.title.isEmpty()&&title.equals(source.displayTitle())?null:title,
                        groupOnly||author.equals(source.author)?null:author,seriesChanged?series:null,index,art);
                    if(edit.title!=null||edit.author!=null||edit.series!=null||art!=null){
                        try(BookFileEditor.Draft draft=BookFileEditor.prepare(this,source,edit,active)){
                            CountDownLatch ready=new CountDownLatch(1);
                            boolean[] accepted={false};
                            main.post(()->ReadingBackup.prepareMetadataEdit(getApplicationContext(),draft,value->{
                                accepted[0]="true".equals(value);ready.countDown();
                            }));
                            if(!ready.await(20,TimeUnit.SECONDS)||!accepted[0])throw new java.io.IOException("No reading binding");
                            draft.commit();
                            written.put(source.identity,draft.updated);
                        }
                    }
                    bookEdits.persisted(source.identity,key,groupOnly);
                    if(!groupOnly)BookCovers.setCustom(this,Collections.singletonList(source.readerId()),null);
                }catch(InterruptedException stopped){
                    Thread.currentThread().interrupt();break;
                }catch(Exception unsafe){
                    android.util.Log.w("TapexEdit","File edit skipped ("+source.type()+"): "+unsafe.getClass().getSimpleName());
                    failed.add(source.identity);failedIds.add(source.readerId());
                }
            }
            runOnUiThread(()->{
                if(isDestroyed())return;
                busy.dismiss();
                if(!written.isEmpty()){
                    List<Book> updated=new ArrayList<>(catalog.size());
                    for(Book source:catalog)updated.add(written.getOrDefault(source.identity,source));
                    catalog=updated;
                    opened.replaceAll((id,old)->written.containsKey(id)?written.get(id).withOpenedAt(old.openedAt):old);
                    saveOpened();
                    openedCopies=Collections.emptyMap();
                    refreshOpenedCopies();
                    worker.execute(()->{
                        try{BookIndex.save(this,updated);}
                        catch(java.io.IOException ignored){main.post(()->{if(!isDestroyed())scan(true);});}
                    });
                }
                finishBookEdit();
                if(!failed.isEmpty()){
                    dialog().setTitle(R.string.edit_cannot_write)
                        .setMessage(getString(R.string.edit_local_option,failed.size()))
                        .setNegativeButton(R.string.cancel,null)
                        .setPositiveButton(R.string.edit_local,(d,w)->{
                            if(title==null)bookEdits.saveSeries(failed,series,key);
                            else bookEdits.save(failed,title,author,series,volume,key);
                            if(artworkChanged)saveCover(failedIds,image);
                            finishBookEdit();
                        }).show();
                }
            });
        });
    }

    private void finishBookEdit(){
        ContinueWidget.refresh(this);
        covers.close();covers=new CoverLoader(this);
        selection.clear();filter();
    }
    private void editBook(Book book){
        Set<String> identities=new LinkedHashSet<>();
        for(Book copy:selectedFiles())if(copy.identity.equals(book.identity)||
            !showCopies&&volumeKey(copy).equals(volumeKey(book)))identities.add(copy.identity);
        editBook(book,identities);
    }
    private void editBook(Book book,Set<String> identities){
        if(identities.isEmpty())return;
        LinearLayout form=new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(22),dp(8),dp(22),dp(8));
        CoverEdit artwork=new CoverEdit(form,book,identities);
        EditText title=bookField(form,getString(R.string.book_title),book.displayTitle());
        EditText author=bookField(form,getString(R.string.author),book.author);
        AutoCompleteTextView series=seriesField(form,book.series,book.seriesKeyOverride);
        EditText volume=bookField(form,getString(R.string.volume_number_label),book.volume>0?Double.toString(book.volume):"");
        artwork.online.setOnClickListener(v->artwork.search(title,author,series,volume));
        volume.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        form.addView(label(getString(BookFileEditor.supported(book)?R.string.edit_in_file:R.string.edit_local_hint),13,MUTED));
        ScrollView scroll=new ScrollView(this);
        scroll.addView(form);
        AlertDialog.Builder editor=dialog().setTitle(getString(R.string.edit_book)).setView(scroll)
            .setNegativeButton(getString(R.string.cancel),null).setPositiveButton(getString(R.string.save),null);
        if(bookEdits.hasAny(identities))editor.setNeutralButton(getString(R.string.restore_book_metadata),(dialog,which)->{
            bookEdits.remove(identities);
            ContinueWidget.refresh(this);
            selection.clear();filter();
        });
        AlertDialog dialog=editor.create();
        coverEdit=artwork;
        dialog.setOnDismissListener(d->{
            artwork.stopSearch();
            if(coverEdit==artwork)coverEdit=null;
        });
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.show();
        artwork.save=dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        artwork.preview(null,false);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view->{
            String name=title.getText().toString().trim(),seriesName=series.getText().toString().trim();
            if(name.isEmpty()){title.setError(getString(R.string.enter_title));return;}
            String number=volume.getText().toString().trim().replace(',','.');
            double value=0;
            if(seriesName.isEmpty()&&!number.isEmpty()&&book.series.isEmpty()){series.setError(getString(R.string.edit_volume_series));return;}
            if(!seriesName.isEmpty()&&!number.isEmpty()){
                try{value=Double.parseDouble(number);}
                catch(NumberFormatException e){volume.setError(getString(R.string.enter_volume_number));return;}
                if(!Double.isFinite(value)||value<0){volume.setError(getString(R.string.enter_volume_number));return;}
            }
            String writer=author.getText().toString().trim(),key=selectedSeries(series,seriesName);
            dialog.dismiss();
            saveBookFiles(identities,name,writer,seriesName,value,key,artwork.image,artwork.changed);
        });
    }

    private final class CoverEdit {
        final Book book;
        final List<String> ids=new ArrayList<>();
        final ImageView picture;
        final TextView placeholder;
        final Button reset,online;
        Button save;
        int request;
        boolean changed;
        Bitmap image;

        CoverEdit(LinearLayout form,Book book,Set<String> identities){
            this.book=book;
            for(String id:identities){
                Book source=sourceBooks.get(id);
                if(source!=null)ids.add(source.readerId());
            }
            LinearLayout row=new LinearLayout(LibraryActivity.this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            FrameLayout thumb=new FrameLayout(LibraryActivity.this);
            placeholder=label(book.type(),13,MUTED);
            placeholder.setGravity(Gravity.CENTER);
            thumb.addView(placeholder,new FrameLayout.LayoutParams(-1,-1));
            picture=new ImageView(LibraryActivity.this);
            picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
            picture.setContentDescription(getString(R.string.cover_of,book.displayTitle()));
            thumb.addView(picture,new FrameLayout.LayoutParams(-1,-1));
            thumb.setOnClickListener(v->pickCover());
            row.addView(thumb,new LinearLayout.LayoutParams(dp(68),dp(98)));
            LinearLayout actions=new LinearLayout(LibraryActivity.this);
            actions.setOrientation(LinearLayout.VERTICAL);
            actions.setPadding(dp(12),0,0,0);
            settingsAction(actions,getString(R.string.pick_cover),v->pickCover());
            online=settingsAction(actions,getString(R.string.cover_online),null);
            reset=settingsAction(actions,getString(R.string.reset_cover),v->preview(null,true));
            reset.setVisibility(ids.stream().anyMatch(id->BookCovers.hasCustom(LibraryActivity.this,id))?View.VISIBLE:View.GONE);
            row.addView(actions,new LinearLayout.LayoutParams(0,-2,1));
            form.addView(row,new LinearLayout.LayoutParams(-1,-2));
        }

        AlertDialog picker;
        void stopSearch(){
            if(picker!=null)picker.dismiss();
        }

        void search(EditText title,EditText author,EditText series,EditText volume){
            String name=title.getText().toString().trim();
            if(name.isEmpty()){title.setError(getString(R.string.enter_title));return;}
            List<CatalogSearch.Source> sources=CoverSearch.sources(LibraryActivity.this);
            if(sources.isEmpty()){
                Toast.makeText(LibraryActivity.this,R.string.cover_sources_off,Toast.LENGTH_LONG).show();
                return;
            }
            LinearLayout body=new LinearLayout(LibraryActivity.this);
            body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(20),dp(6),dp(20),dp(4));
            LinearLayout line=new LinearLayout(LibraryActivity.this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            EditText field=dialogInput(getString(R.string.book_title));
            field.setSingleLine(true);field.setText(CoverSearch.clean(name));
            field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
            line.addView(field,new LinearLayout.LayoutParams(0,dp(48),1));
            String writer=author.getText().toString().trim(),cycle=series.getText().toString().trim(),number=volume.getText().toString().trim();
            body.addView(line);
            ProgressBar busy=new ProgressBar(LibraryActivity.this,null,android.R.attr.progressBarStyleHorizontal);
            busy.setIndeterminate(true);
            body.addView(busy,new LinearLayout.LayoutParams(-1,dp(5)));
            ImageView preview=new ImageView(LibraryActivity.this);
            preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
            body.addView(preview,new LinearLayout.LayoutParams(-1,Math.min(dp(225),getResources().getDisplayMetrics().heightPixels/4)));
            TextView detail=label("",14,MUTED);detail.setGravity(Gravity.CENTER);detail.setMaxLines(3);
            detail.setPadding(0,dp(6),0,dp(6));body.addView(detail);
            HorizontalScrollView strip=new HorizontalScrollView(LibraryActivity.this);
            LinearLayout choices=new LinearLayout(LibraryActivity.this);strip.addView(choices);
            body.addView(strip);
            ScrollView scroll=new ScrollView(LibraryActivity.this);scroll.addView(body);
            AlertDialog window=dialog().setTitle(R.string.cover_results).setView(scroll)
                .setPositiveButton(R.string.cover_replace,null).setNegativeButton(R.string.cancel,null).create();
            picker=window;
            ExecutorService pool=Executors.newFixedThreadPool(2);
            class Results {
                final List<Future<?>> jobs=new ArrayList<>();
                final List<CoverSearch.Choice> items=new ArrayList<>();
                int generation,pending,problem;
                CoverSearch.Choice current;
                boolean selected;
                void cancel(){
                    generation++;
                    for(Future<?> job:jobs)job.cancel(true);
                    jobs.clear();
                }
                void show(CoverSearch.Choice item){
                    current=item;
                    preview.setImageBitmap(item.image);
                    preview.setContentDescription(item.title);
                    detail.setText(item.title+"\n"+(item.author.isEmpty()?"":item.author+" — ")+item.source);
                    for(int i=0;i<choices.getChildCount();i++){
                        View option=choices.getChildAt(i);
                        option.setBackgroundColor(option.getTag()==item?appearance.accent:Color.TRANSPARENT);
                    }
                    window.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                }
                void add(CoverSearch.Choice item){
                    if(items.stream().anyMatch(old->old.digest.equals(item.digest)))return;
                    items.add(item);
                    items.sort(Comparator.comparingInt((CoverSearch.Choice c)->c.score).reversed());
                    if(items.size()>5)items.remove(items.get(5)==current?4:5);
                    choices.removeAllViews();
                    for(CoverSearch.Choice c:items){
                        ImageView option=new ImageView(LibraryActivity.this);
                        option.setTag(c);option.setImageBitmap(c.image);option.setContentDescription(c.title+" "+c.source);
                        option.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        option.setPadding(dp(2),dp(2),dp(2),dp(2));
                        option.setOnClickListener(v->{selected=true;show(c);});
                        LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(dp(54),dp(78));size.setMarginEnd(dp(6));
                        choices.addView(option,size);
                    }
                    strip.setVisibility(items.size()>1?View.VISIBLE:View.GONE);
                    preview.setVisibility(View.VISIBLE);
                    show(selected?current:items.get(0));
                }
                void start(){
                    String q=field.getText().toString().trim();
                    if(q.isEmpty()){field.setError(getString(R.string.enter_title));return;}
                    cancel();items.clear();current=null;selected=false;problem=0;
                    int id=generation;
                    pending=sources.size();
                    getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(field.getWindowToken(),0);
                    strip.setVisibility(View.GONE);preview.setVisibility(View.GONE);
                    busy.setVisibility(View.VISIBLE);detail.setText(R.string.cover_searching);
                    window.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                    for(CatalogSearch.Source src:sources)jobs.add(pool.submit(()->{
                        int error=0;
                        try{
                            CoverSearch.find(src,q,writer,cycle,number,c->runOnUiThread(()->{
                                if(generation==id&&window.isShowing())add(c);
                            }));
                        }catch(Exception e){error=CatalogClient.reason(e);}
                        int failure=error;
                        runOnUiThread(()->{
                            if(generation!=id||!window.isShowing())return;
                            if(failure!=0)problem=failure==R.string.net_status?R.string.net_unavailable:failure;
                            if(--pending!=0)return;
                            busy.setVisibility(View.INVISIBLE);
                            if(items.isEmpty())detail.setText(problem==0?R.string.cover_missing:problem);
                        });
                    }));
                }
            }
            Results results=new Results();
            line.addView(button(getString(R.string.cover_lookup_confirm),false,v->results.start()));
            field.setOnEditorActionListener((v,action,event)->{
                if(action!=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)return false;
                results.start();return true;
            });
            window.setOnDismissListener(d->{results.cancel();pool.shutdownNow();picker=null;});
            window.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN|
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.show();
            window.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                if(results.current==null||coverEdit!=this)return;
                ++request;changed=true;image=results.current.image;
                picture.setImageBitmap(image);placeholder.setVisibility(View.GONE);reset.setVisibility(View.VISIBLE);
                save.setEnabled(true);window.dismiss();
            });
            results.start();
        }

        void preview(Uri uri,boolean edit){
            int current=++request;
            save.setEnabled(!edit);
            worker.execute(()->{
                Bitmap result;
                try{
                    result=uri!=null?BookCovers.pickedImage(LibraryActivity.this,uri):
                        edit?BookCovers.original(LibraryActivity.this,book,rules):BookCovers.load(LibraryActivity.this,book,rules);
                }catch(java.io.IOException|RuntimeException invalid){
                    runOnUiThread(()->{
                        if(coverEdit!=this||request!=current)return;
                        save.setEnabled(true);
                        Toast.makeText(LibraryActivity.this,R.string.cover_failed,Toast.LENGTH_SHORT).show();
                    });
                    return;
                }
                runOnUiThread(()->{
                    if(isDestroyed()||coverEdit!=this||request!=current)return;
                    if(edit){
                        changed=true;
                        image=uri==null?null:result;
                        reset.setVisibility(image==null?View.GONE:View.VISIBLE);
                    }
                    picture.setImageBitmap(result);
                    placeholder.setVisibility(result==null?View.VISIBLE:View.GONE);
                    save.setEnabled(true);
                });
            });
        }
    }
    private EditText bookField(LinearLayout form,String title,String value){
        EditText field=dialogInput(title);
        configureBookField(field,title,value);
        addFieldLabel(form,title);
        form.addView(field,new LinearLayout.LayoutParams(-1,dp(42)));
        return field;
    }
    private void addFieldLabel(LinearLayout form,String title){
        TextView caption=label(title,13,MUTED);
        caption.setPadding(0,dp(5),0,0);
        form.addView(caption);
    }
    private void configureBookField(EditText field,String title,String value){
        field.setSingleLine(true);
        field.setPadding(dp(2),0,dp(2),0);
        field.setText(value);
        field.setContentDescription(title);
    }
    private static final class SeriesSuggestion{
        final String name,key,author;
        final Set<String> members=new HashSet<>();
        SeriesSuggestion(String name,String key,String author){this.name=name;this.key=key;this.author=author;}
        @Override public String toString(){return name;}
        String label(boolean ambiguous,String unknownAuthor){return ambiguous?name+" — "+(author.isEmpty()?unknownAuthor:author):name;}
    }
    private static String selectedSeries(AutoCompleteTextView field,String name){
        if(name.isEmpty())return "";
        Object tag=field.getTag();
        if(tag instanceof SeriesSuggestion){
            SeriesSuggestion suggestion=(SeriesSuggestion)tag;
            if(CatalogRules.normalize(name).equals(CatalogRules.normalize(suggestion.name)))return suggestion.key;
        }
        return "";
    }
    private AutoCompleteTextView seriesField(LinearLayout form,String value,String key){
        Map<String,SeriesSuggestion> distinct=new LinkedHashMap<>();
        for(Book source:sourceBooks.values()){
            Book book=bookEdits.apply(source);
            if(book.series.isEmpty()||!visibleSource(book))continue;
            SeriesSuggestion series=distinct.computeIfAbsent(book.seriesKey(),id->new SeriesSuggestion(book.series,id,book.author));
            series.members.add(book.fingerprint.isEmpty()?"file:"+book.identity:"hash:"+book.fingerprint);
        }
        List<SeriesSuggestion> suggested=new ArrayList<>(distinct.values());
        suggested.sort(Comparator.comparing((SeriesSuggestion series)->series.name,Collator.getInstance()).thenComparing(series->series.author));
        Map<String,Integer> names=new HashMap<>();
        for(SeriesSuggestion series:suggested)names.merge(CatalogRules.normalize(series.name),1,Integer::sum);
        ArrayAdapter<SeriesSuggestion> suggestions=new ArrayAdapter<SeriesSuggestion>(this,android.R.layout.simple_dropdown_item_1line,new ArrayList<>()){
            @Override public View getView(int position,View view,ViewGroup parent){
                TextView item=(TextView)super.getView(position,view,parent);
                SeriesSuggestion series=getItem(position);
                item.setText(series.label(names.get(CatalogRules.normalize(series.name))>1,getString(R.string.unknown_author)));
                item.setTypeface(appearance.typeface);item.setTextColor(appearance.ink);
                return item;
            }
        };
        class SeriesInput extends AutoCompleteTextView{
            private boolean edited;
            private final Runnable tapped=()->{
                if(isAttachedToWindow()&&hasFocus())showSuggestions(edited?getText().toString():"");
            };
            SeriesInput(){super(LibraryActivity.this);}
            @Override public boolean enoughToFilter(){return true;}
            @Override protected void performFiltering(CharSequence text,int keyCode){
                edited=true;
                showSuggestions(text.toString());
            }
            void showOnTap(){
                removeCallbacks(tapped);
                postDelayed(tapped,280);
            }
            private void showSuggestions(String text){
                String query=CatalogRules.normalize(text);
                int minimum=query.isEmpty()?3:query.codePointCount(0,query.length())<3?2:1;
                List<SeriesSuggestion> matches=new ArrayList<>();
                for(SeriesSuggestion series:suggested)
                    if(series.members.size()>=minimum&&CatalogRules.normalize(series.name).contains(query))matches.add(series);
                suggestions.setNotifyOnChange(false);
                suggestions.clear();suggestions.addAll(matches);suggestions.notifyDataSetChanged();
                if(matches.isEmpty())dismissDropDown();
                else if(hasFocus()&&isAttachedToWindow())showDropDown();
            }
        }
        SeriesInput field=new SeriesInput();
        configureBookField(field,getString(R.string.series),value);
        field.setDropDownBackgroundDrawable(shape(appearance.paper,8));
        if(!key.isEmpty())field.setTag(new SeriesSuggestion(value,key,""));
        field.setHint(getString(R.string.series_name));
        field.setAdapter(suggestions);
        field.setOnClickListener(view->field.showOnTap());
        field.setOnTouchListener((view,event)->{
            if(event.getActionMasked()==MotionEvent.ACTION_DOWN)field.showOnTap();
            return false;
        });
        field.setOnItemClickListener((parent,view,index,id)->field.setTag(suggestions.getItem(index)));
        addFieldLabel(form,getString(R.string.series));
        form.addView(field,new LinearLayout.LayoutParams(-1,dp(42)));
        return field;
    }
    private void confirmDelete(){
        boolean grouped=selectedRows().size()<selection.size();
        confirmDelete(selectedFiles(),grouped);
    }
    private void confirmDelete(List<Book> items,boolean grouped){
        confirmDelete(items,grouped,null);
    }
    private void confirmDelete(List<Book> items,boolean grouped,String warning){
        if(items.isEmpty()||deleting||scanning)return;
        String copies=grouped?" "+getString(R.string.delete_includes_copies):"";
        AlertDialog dialog=dialog().setTitle(getString(R.string.delete_from_device))
            .setMessage(warning==null?getString(R.string.delete_files_confirmation,items.size(),copies):warning)
            .setNegativeButton(getString(R.string.cancel),null).setPositiveButton(getString(R.string.delete),(d,w)->deleteBooks(items)).create();
        dialog.show();
        if(getPreferences(0).getInt("confirmed-deletes",0)<GUIDED_DELETES)delayDeleteConfirmation(dialog);
    }
    private void delayDeleteConfirmation(AlertDialog dialog){
        Button confirm=dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        confirm.setEnabled(false);
        confirm.setText(getString(R.string.delete_countdown,3));
        CountDownTimer timer=new CountDownTimer(3000,250){
            @Override public void onTick(long remaining){confirm.setText(getString(R.string.delete_countdown,(remaining+999)/1000));}
            @Override public void onFinish(){confirm.setText(getString(R.string.delete));confirm.setEnabled(true);}
        };
        dialog.setOnDismissListener(ignored->timer.cancel());
        timer.start();
    }
    private void deleteBooks(List<Book> items){
        deleting=true;filter();
        List<Book> indexedBooks=new ArrayList<>(catalog);
        worker.execute(()->{
            Set<String> removed=new HashSet<>();
            List<String> failed=new ArrayList<>();
            for(Book book:items){
                try{
                    if(deleteFile(book))removed.add(book.identity);else failed.add(book.displayTitle());
                }catch(Exception e){failed.add(book.displayTitle());}
            }
            if(!removed.isEmpty()){
                SharedPreferences preferences=getPreferences(0);
                int confirmed=preferences.getInt("confirmed-deletes",0);
                if(confirmed<GUIDED_DELETES)preferences.edit().putInt("confirmed-deletes",confirmed+1).apply();
                bookEdits.remove(removed);
                readingStatus.remove(removed);
            }
            indexedBooks.removeIf(b->removed.contains(b.identity));
            boolean saved=true;
            try{BookIndex.save(this,indexedBooks);}catch(java.io.IOException e){saved=false;}
            boolean indexSaved=saved;
            runOnUiThread(()->{
                if(isDestroyed())return;
                catalog=indexedBooks;opened.keySet().removeAll(removed);saveOpened();
                ContinueWidget.removed(this,removed);
                refreshOpenedCopies();
                shelves.forget(removed);selection.clear();deleting=false;
                filter();
                String message=getString(R.string.deleted_files_count,removed.size());
                if(!failed.isEmpty())message+=". "+getString(R.string.failed_deletions_count,failed.size());
                if(!indexSaved)message+=". "+getString(R.string.index_refresh_next_scan);
                Toast.makeText(this,message,Toast.LENGTH_LONG).show();
            });
        });
    }
    private boolean deleteFile(Book book) throws java.io.IOException{
        if(book.identity.startsWith("/")){
            java.nio.file.Path path=java.nio.file.Paths.get(book.identity);
            if(java.nio.file.Files.isRegularFile(path,java.nio.file.LinkOption.NOFOLLOW_LINKS)){
                java.nio.file.attribute.BasicFileAttributes current=java.nio.file.Files.readAttributes(path,
                    java.nio.file.attribute.BasicFileAttributes.class,java.nio.file.LinkOption.NOFOLLOW_LINKS);
                if(book.modified>=0&&book.modified!=current.lastModifiedTime().toMillis()||
                   book.size>=0&&book.size!=current.size())return false;
                try{java.nio.file.Files.delete(path);return true;}
                catch(java.io.IOException e){if(!book.isDocument())throw e;}
            }else if(!book.isDocument())return false;
        }
        return book.isDocument()&&DocumentsContract.deleteDocument(getContentResolver(),Uri.parse(book.location));
    }
    private void editRules(){editRules(rules);}

    private void editRules(CatalogRules draft){
        exclusions=new ExclusionEditor(draft);
        exclusions.show();
    }

    private final class ExclusionEditor {
        private final LinkedHashSet<String> formats;
        private final List<String> folders=new ArrayList<>();
        private final Button chooseFormats;
        private final LinearLayout folderRows;
        private final AlertDialog editor;

        ExclusionEditor(CatalogRules draft){
            formats=CatalogRules.extensionTokens(draft.extensions);
            for(String folder:draft.folders.split("\\R"))if(!CatalogRules.folderKey(folder).isEmpty())folders.add(folder.trim());
            LinearLayout form=new LinearLayout(LibraryActivity.this);
            form.setOrientation(LinearLayout.VERTICAL);
            form.setPadding(dp(20),dp(8),dp(20),dp(12));
            settingsSection(form,getString(R.string.excluded_formats));
            chooseFormats=settingsAction(form,"",v->chooseFormats());
            settingsSection(form,getString(R.string.excluded_folders));
            folderRows=new LinearLayout(LibraryActivity.this);folderRows.setOrientation(LinearLayout.VERTICAL);
            form.addView(folderRows,-1,-2);
            settingsAction(form,getString(R.string.choose_excluded_folder),v->pickFolder());
            settingsAction(form,getString(R.string.enter_excluded_folder),v->enterFolder());
            ScrollView scroll=new ScrollView(LibraryActivity.this);scroll.addView(form);
            editor=dialog().setTitle(R.string.exclusion_list).setView(scroll)
                .setPositiveButton(R.string.save,(d,w)->applyRules(new CatalogRules(String.join(" ",formats),String.join("\n",folders))))
                .setNeutralButton(R.string.use_defaults,(d,w)->applyRules(new CatalogRules(CatalogRules.DEFAULT_EXTENSIONS,CatalogRules.DEFAULT_FOLDERS)))
                .setNegativeButton(R.string.cancel,null).create();
            editor.setOnDismissListener(d->{if(exclusions==this)exclusions=null;});
            refresh();
        }

        void show(){editor.show();}

        private void refresh(){
            chooseFormats.setText(getString(R.string.choose_excluded_formats,formats.size()));
            folderRows.removeAllViews();
            if(folders.isEmpty())folderRows.addView(label(getString(R.string.no_excluded_folders),13,MUTED));
            for(String folder:folders){
                LinearLayout row=new LinearLayout(LibraryActivity.this);row.setGravity(Gravity.CENTER_VERTICAL);
                TextView name=label(folder,14,INK);name.setMaxLines(2);name.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(name,new LinearLayout.LayoutParams(0,-2,1));
                ImageButton remove=iconButton(R.drawable.library_close,getString(R.string.remove_excluded_folder,folder),()->{
                    folders.remove(folder);refresh();
                });
                row.addView(remove,new LinearLayout.LayoutParams(dp(40),dp(40)));
                folderRows.addView(row,new LinearLayout.LayoutParams(-1,-2));
            }
        }

        private void chooseFormats(){
            TreeSet<String> options=new TreeSet<>(Book.FORMATS);options.addAll(formats);
            String[] types=options.toArray(new String[0]);
            String[] labels=new String[types.length];
            boolean[] excluded=new boolean[types.length];
            for(int i=0;i<types.length;i++){
                labels[i]=types[i].toUpperCase(Locale.ROOT);
                excluded[i]=formats.contains(types[i]);
            }
            dialog().setTitle(R.string.excluded_formats)
                .setMultiChoiceItems(labels,excluded,(d,index,checked)->excluded[index]=checked)
                .setPositiveButton(R.string.done,(d,w)->{saveFormats(types,excluded);refresh();})
                .setNeutralButton(R.string.enter_excluded_format,(d,w)->{saveFormats(types,excluded);refresh();enterFormat();})
                .setNegativeButton(R.string.cancel,null).show();
        }

        private void saveFormats(String[] types,boolean[] excluded){
            formats.clear();
            for(int i=0;i<types.length;i++)if(excluded[i])formats.add(types[i]);
        }

        private void enterFormat(){
            EditText field=dialogInput(getString(R.string.extension_exclusions_hint));
            dialog().setTitle(R.string.enter_excluded_format).setView(field)
                .setPositiveButton(R.string.add_exclusion,(d,w)->{formats.addAll(CatalogRules.extensionTokens(field.getText().toString()));refresh();})
                .setNegativeButton(R.string.cancel,null).show();
        }

        private void enterFolder(){
            EditText field=dialogInput(getString(R.string.excluded_path_hint));
            dialog().setTitle(R.string.enter_excluded_folder).setView(field)
                .setPositiveButton(R.string.add_exclusion,(d,w)->addFolder(field.getText().toString().trim()))
                .setNegativeButton(R.string.cancel,null).show();
        }

        private void pickFolder(){
            Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            picker.putExtra(DocumentsContract.EXTRA_INITIAL_URI,DocumentsContract.buildDocumentUri("com.android.externalstorage.documents","primary:"));
            try{startActivityForResult(picker,PICK_EXCLUDED_FOLDER);}
            catch(ActivityNotFoundException unavailable){enterFolder();}
        }

        void addPickedFolder(Uri tree){
            String path=null;
            try{if(tree!=null)path=Book.storagePath(DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree)));}
            catch(IllegalArgumentException unavailable){}
            if(path==null){
                Toast.makeText(LibraryActivity.this,R.string.excluded_folder_unavailable,Toast.LENGTH_SHORT).show();
                return;
            }
            addFolder(path);
        }

        private void addFolder(String folder){
            String key=CatalogRules.folderKey(folder);
            if(!key.isEmpty()&&folders.stream().noneMatch(value->CatalogRules.folderKey(value).equals(key))){
                folders.add(folder);
                refresh();
            }
        }
    }
    private void applyRules(CatalogRules updated) {
        if(rules.sameExclusions(updated))return;
        rules=updated;rules.save(this);filter();
        if(scanDevice()||!bookFolders.folders().isEmpty())scan(false);
    }
    private void pickFile() {
        pickFile(PICK);
    }

    private boolean pickFile(int requestCode) {
        ++openRequest;
        try{
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION),requestCode);
            return true;
        }catch(ActivityNotFoundException failure){
            Toast.makeText(this,R.string.file_picker_unavailable,Toast.LENGTH_LONG).show();
            return false;
        }
    }
    private void pickBookFolder(){
        Intent selector=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try{startActivityForResult(selector,PICK_BOOK_FOLDER);}
        catch(ActivityNotFoundException failure){Toast.makeText(this,R.string.file_picker_unavailable,Toast.LENGTH_LONG).show();}
    }

    private void connectBookFolder(Uri tree){
        if(tree==null)return;
        worker.execute(()->{
            try{
                bookFolders.connect(tree);
                runOnUiThread(()->{if(!isDestroyed())scan(false);});
            }catch(SecurityException|IllegalArgumentException failure){
                runOnUiThread(()->{if(!isDestroyed())Toast.makeText(this,R.string.book_folder_connect_failed,Toast.LENGTH_LONG).show();});
            }
        });
    }

    private boolean hasAccess() {
        return Build.VERSION.SDK_INT>=30?Environment.isExternalStorageManager():
            checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED;
    }
    private boolean scanDevice(){
        return hasAccess()&&getPreferences(0).getBoolean("scan-device",true);
    }
    private void setDeviceScan(boolean enabled){
        getPreferences(0).edit().putBoolean("scan-device",enabled).apply();
        scan(false);
    }
    private void requestScan() {
        if(deleting)return;
        if(scanDevice()||!bookFolders.folders().isEmpty())startRequestedScan();
        else dialog().setTitle(getString(R.string.refresh_library))
            .setMessage(getString(R.string.refresh_needs_folder))
            .setPositiveButton(getString(R.string.choose_book_folder),(d,w)->pickBookFolder())
            .setNegativeButton(getString(R.string.cancel),null).show();
    }
    private void startRequestedScan(){
        if(scanning&&!scanProgress){
            scanProgress=true;
            error="";
            filter();
        }else scan(false);
    }
    private void requestAllFilesScan(){
        if(deleting)return;
        if(hasAccess()){setDeviceScan(true);return;}
        if(Build.VERSION.SDK_INT<30){requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE},ACCESS);return;}
        dialog().setTitle(getString(R.string.scan_all_folders))
            .setMessage(getString(R.string.all_files_access_explanation))
            .setPositiveButton(getString(R.string.open_android_settings),(d,w)->{
                try {startActivityForResult(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,Uri.parse("package:"+getPackageName())),ACCESS);}
                catch(ActivityNotFoundException e){startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),ACCESS);}
            }).setNegativeButton(getString(R.string.cancel),null).show();
    }
    private void schedulePassiveScan(long delay){
        if(!resumed||!catalogReady||(!scanDevice()&&bookFolders.folders().isEmpty()))return;
        main.removeCallbacks(passiveScan);
        main.postDelayed(passiveScan,delay);
    }
    private void refreshOnReturn(){
        if(scanning){entryScanPending=true;return;}
        schedulePassiveScan(0);
    }
    private void runPassiveScan(){
        if(!resumed||(!scanDevice()&&bookFolders.folders().isEmpty()))return;
        if(openingBook.getVisibility()==View.VISIBLE){schedulePassiveScan(1500);return;}
        if(scanning||deleting||selecting()){schedulePassiveScan(5000);return;}
        scan(true);
    }
    @Override public void onUserInteraction(){
        super.onUserInteraction();
        if(winter!=null)winter.interaction();
    }
    @Override void onThemeClockChanged(){
        super.onThemeClockChanged();
        if(winter!=null)winter.refresh();
    }

    @Override protected void onResume(){
        super.onResume();
        if(!readerInFlight&&pendingNextVolume==null&&openingBook.getVisibility()!=View.VISIBLE)readingSession.enter(null);
        refreshAppearance();
        resumed=true;
        CloudSync.onLibrary(this,()->resumed&&!readerInFlight);
        winter.refresh();
        winter.resume(true);
        refreshTransferredState();
        AppUpdates.preferences(this).registerOnSharedPreferenceChangeListener(updateChanged);
        syncUpdateBadge();
        readingStatus.listen(readingStatusChanged);
        if(openedOrderChanged)refreshOpenedOrder();
        else if(filterByProgress())filter();
        else if(adapter!=null)adapter.notifyDataSetChanged();
        if(scanDevice()){
            File downloads=Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if(downloads.isDirectory()){
                downloadsObserver=new FileObserver(downloads.getAbsolutePath(),FileObserver.CLOSE_WRITE|FileObserver.MOVED_TO){
                    @Override public void onEvent(int event,String path){
                        if(path!=null&&Book.FORMATS.contains(Book.extension(path)))main.post(()->{
                            if(!resumed)return;
                            if(scanning)downloadsChanged=true;
                            else schedulePassiveScan(1500);
                        });
                    }
                };
                downloadsObserver.startWatching();
            }
        }
        refreshOnReturn();
    }
    @Override protected void onPause(){
        resumed=false;
        winter.resume(false);
        AppUpdates.preferences(this).unregisterOnSharedPreferenceChangeListener(updateChanged);
        readingStatus.unlisten(readingStatusChanged);
        main.removeCallbacks(refreshStatus);
        main.removeCallbacks(passiveScan);
        if(downloadsObserver!=null){downloadsObserver.stopWatching();downloadsObserver=null;}
        super.onPause();
    }
    @Override protected void onStop(){
        super.onStop();
        refreshOpenedOrder();
    }
    private void refreshOpenedOrder(){
        if(!openedOrderChanged)return;
        openedOrderChanged=false;
        filter();
    }
    private void showScanReport(){
        String details=String.join("\n\n",scanReport.lines);
        if(scanReport.errors>scanReport.lines.size())
            details+="\n\n"+getString(R.string.scan_extra,scanReport.errors-scanReport.lines.size());
        dialog().setTitle(R.string.scan_report).setMessage(details)
            .setPositiveButton(R.string.done,null).show();
    }
    private void chooseInitialFormats(){
        if(firstFormats!=null||isFinishing()||isDestroyed())return;
        Set<String> ordered=new LinkedHashSet<>(Arrays.asList("fb2","epub","pdf","txt","cbz","cbr","djvu","mobi","docx"));
        ordered.addAll(new TreeSet<>(Book.FORMATS));
        String[] extensions=ordered.toArray(new String[0]);
        String[] labels=new String[extensions.length];
        boolean[] chosen=new boolean[extensions.length];
        Set<String> excluded=CatalogRules.extensionTokens(rules.extensions);
        for(int i=0;i<extensions.length;i++){
            labels[i]=extensions[i].toUpperCase(Locale.ROOT);
            chosen[i]=!excluded.contains(extensions[i]);
        }
        firstFormats=dialog().setTitle(R.string.first_formats)
            .setMultiChoiceItems(labels,chosen,(d,i,checked)->{
                chosen[i]=checked;
                boolean any=false;
                for(boolean on:chosen)any|=on;
                firstFormats.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(any);
            })
            .setPositiveButton(R.string.find_books,(d,w)->{
                for(int i=0;i<extensions.length;i++){
                    if(chosen[i])excluded.remove(extensions[i]);
                    else excluded.add(extensions[i]);
                }
                rules=new CatalogRules(String.join(" ",excluded),rules.folders);
                rules.save(this);
                startFirstScan();
            })
            .setNegativeButton(R.string.first_formats_skip,(d,w)->startFirstScan())
            .setOnCancelListener(d->startFirstScan()).create();
        firstFormats.show();
    }

    private void startFirstScan(){
        firstFormats=null;
        getPreferences(0).edit().putBoolean("initial-formats-chosen",true).apply();
        scan(false);
    }

    private void scan(boolean passive) {
        if(!catalogReady||scanning||deleting){
            if(!passive)rescanRequested=true;
            return;
        }
        main.removeCallbacks(passiveScan);
        if(!indexed&&!getPreferences(0).getBoolean("initial-formats-chosen",false)
                &&(scanDevice()||!bookFolders.folders().isEmpty())){
            chooseInitialFormats();
            return;
        }
        scanning=true;scanProgress=!passive;downloadsChanged=false;
        if(!passive){error="";filter();}
        CatalogRules activeRules=rules;
        List<Book> previous=catalog;
        boolean wasIndexed=indexed;
        boolean allFiles=scanDevice();
        List<Uri> trees=new ArrayList<>(bookFolders.folders().keySet());
        SharedPreferences preferences=getPreferences(0);
        boolean refreshMetadata=preferences.getInt("catalog-revision",0)<CATALOG_REVISION;
        boolean refreshArchives=!activeRules.extensions.equals(preferences.getString("indexed-archive-extensions",null));
        worker.execute(()->{
            try {
                BookIndex.Scan result=BookIndex.scan(this,activeRules,previous,wasIndexed,allFiles,trees,refreshMetadata,refreshArchives);
                List<Book> books=result.books;
                boolean changed=!wasIndexed||!books.equals(previous)||refreshMetadata;
                if(changed)BookIndex.save(this,books);
                Set<Uri> grants=BookTreeSources.readGrants(getContentResolver());
                Set<String> present=new HashSet<>();
                for(Book book:books)present.add(book.identity);
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    catalog=books;indexed=true;
                    boolean removed=opened.values().removeIf(b->b.isDocument()?
                        !BookTreeSources.canRead(grants,Uri.parse(b.location))||
                            DocumentsContract.isTreeUri(Uri.parse(b.location))&&!present.contains(b.identity):
                        allFiles&&!new File(b.identity).isFile());
                    if(removed)saveOpened();
                    if(changed||removed)refreshOpenedCopies();
                    if(changed||refreshArchives)preferences.edit().putBoolean("indexed",true).putInt("catalog-revision",CATALOG_REVISION)
                        .putString("indexed-archive-extensions",activeRules.extensions).apply();
                    boolean reportChanged=scanReport.errors!=result.report.errors;
                    scanReport=result.report;
                    finishScan("",changed||removed||reportChanged||!error.isEmpty());
                });
            } catch(Exception e){runOnUiThread(()->finishScan(scanProgress?getString(R.string.scan_failed):"",false));}
        });
    }
    private void finishScan(String message,boolean changed){
        if(isDestroyed())return;
        scanning=false;
        if(browsingFolders()){
            folderIndex=new LibraryFolders(this,bookFolders,scanDevice());
            updateScopeHeader();
            changed=true;
        }
        if(scanProgress||changed){scanProgress=false;error=message;filter();}
        long delay=entryScanPending?0:downloadsChanged?1500:PASSIVE_SCAN_INTERVAL;
        entryScanPending=false;
        if(rescanRequested){rescanRequested=false;scan(false);}
        else schedulePassiveScan(delay);
    }
    @Override public void onRequestPermissionsResult(int code,String[] p,int[] result){super.onRequestPermissionsResult(code,p,result);if(code==ACCESS && hasAccess()) setDeviceScan(true);}
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==PICK_EDITION){
            Book source=editionSource;
            editionSource=null;
            if(source!=null&&result==RESULT_OK&&data!=null)accept(data,source,true);
            return;
        }
        if(code==PICK_COVER){
            if(coverEdit!=null&&result==RESULT_OK&&data!=null&&data.getData()!=null&&"content".equals(data.getData().getScheme()))
                coverEdit.preview(data.getData(),true);
            return;
        }
        if(code==TRANSFER && result==RESULT_OK)refreshTransferredState();
        if(code==READ_BOOK){
            readerInFlight=false;
            CloudSync.bookClosed();
            hideOpeningBook();
            readingSession.enter(null);
        }
        if(code==ACCESS && hasAccess()) setDeviceScan(true);
        if(code==PICK && result==RESULT_OK && data!=null) accept(data);
        if(code==PICK_REPLACEMENT){
            pickingReplacement=false;
            if(missingReading!=null){
                if(result==RESULT_OK&&data!=null)accept(data,missingReading);
                else offerReadingRecovery();
            }
        }
        if(code==PICK_EXCLUDED_FOLDER&&result==RESULT_OK&&data!=null&&exclusions!=null)exclusions.addPickedFolder(data.getData());
        if(code==PICK_BOOK_FOLDER&&result==RESULT_OK&&data!=null)connectBookFolder(data.getData());
        if(code==EXPORT_NOTES)exportNotes(result==RESULT_OK&&data!=null?data.getData():null);
        if(code==READ_BOOK&&result==ReaderActivity.RECENT_BOOK_RESULT&&data!=null){
            Book recent=opened.get(data.getStringExtra(ReaderActivity.RECENT_BOOK_ID));
            if(recent!=null)resumeBook(recent.withOpenedAt(System.currentTimeMillis()),BookTreeSources.readGrants(getContentResolver()));
            else Toast.makeText(this,R.string.book_file_unavailable,Toast.LENGTH_SHORT).show();
        }
        if(code==READ_BOOK&&result==ReaderActivity.NEXT_VOLUME_RESULT&&data!=null){
            String identity=data.getStringExtra(ReaderActivity.NEXT_VOLUME_ID);
            if(catalogReady)openNextVolume(identity);
            else pendingNextVolume=identity;
        }
    }
    private void openNextVolume(String identity){
        Book next=sourceBooks.get(identity);
        if(next!=null&&(next.isDocument()||new File(next.location).isFile()))open(next.withOpenedAt(System.currentTimeMillis()),true,true);
        else Toast.makeText(this,getString(R.string.next_volume_unavailable),Toast.LENGTH_SHORT).show();
    }
    private void accept(Intent data) {
        accept(data,null);
    }

    private void accept(Intent data,Book previous) {
        accept(data,previous,false);
    }

    private void accept(Intent data,Book previous,boolean edition) {
        ++openRequest;
        hideOpeningBook();
        Uri uri=data.getData();
        if(uri==null||(!"content".equals(uri.getScheme())&&!"file".equals(uri.getScheme()))){
            if(previous!=null&&!edition)offerReadingRecovery();
            return;
        }
        Book book=Book.selected(this,uri,data.getType());
        if(book==null||!Book.FORMATS.contains(Book.extension(book.name))){
            Toast.makeText(this,getString(R.string.unsupported_format),Toast.LENGTH_LONG).show();
            if(previous!=null&&!edition)offerReadingRecovery();
            return;
        }
        boolean persisted=!book.isDocument();
        if(book.isDocument()){
            int permissions=Intent.FLAG_GRANT_READ_URI_PERMISSION|(data.getFlags()&Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            try {getContentResolver().takePersistableUriPermission(uri,permissions);persisted=true;}
            catch(SecurityException ignored){persisted=canReadDocument(book);}
        }
        accept(book,persisted,previous,edition);
    }

    private void accept(Book book,boolean canReopen,Book previous){
        accept(book,canReopen,previous,false);
    }
    private void accept(Book book,boolean canReopen,Book previous,boolean edition){
        openingBook.setVisibility(View.VISIBLE);
        Book existing=sourceBooks.get(book.identity);
        long added=existing==null?System.currentTimeMillis():existing.recentDate();
        int request=++openRequest;
        CatalogRules activeRules=rules;
        worker.execute(()->{
            Book download=BookImport.downloadedFile(this,book);
            Book source=download==null?book:download;
            if(download==null&&!canReopen){
                try{source=BookImport.keep(this,book);}
                catch(java.io.IOException|RuntimeException ignored){}
            }
            boolean remember=canReopen||!source.isDocument();
            BookDiscovery discovery=new BookDiscovery(this);
            Book metadata=BookMetadata.read(this,source,activeRules);
            if(BookImport.isCatalogCopy(this,source))metadata=source.withIndexMetadata(metadata);
            Book enriched=discovery.record(metadata,added);
            discovery.save();
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing()||request!=openRequest)return;
                if(edition){
                    hideOpeningBook();
                    if(!remember){editionError();return;}
                    reviewEdition(previous,bookEdits.apply(sourceBooks.getOrDefault(enriched.identity,enriched)));
                }else if(previous==null)open(enriched,remember);
                else if(missingShortcut!=null){
                    if(!remember)replacementFailed();
                    else checkShortcut(missingShortcut,previous,Collections.singletonList(enriched),true);
                }else checkReplacement(previous,enriched,remember,request);
            });
        });
    }
    private void restoreReadingSession(Set<Uri> readableUris){
        Book recent=opened.isEmpty()?null:opened.values().iterator().next();
        Book previous=readingSession.resumeFrom(recent);
        if(previous!=null)resumeBook(previous,readableUris);
    }

    private void resumeBook(Book previous,Set<Uri> readableUris){
        resumeBook(previous,readableUris,true);
    }

    private void resumeBook(Book previous,Set<Uri> readableUris,boolean offerRecovery){
        openingBook.setVisibility(View.VISIBLE);
        int request=++openRequest;
        worker.execute(()->{
            boolean available=canResume(previous,readableUris);
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing()||request!=openRequest)return;
                if(available)open(previous,true,true);
                else if(!offerRecovery){
                    hideOpeningBook();
                    readingSession.enter(null);
                    Toast.makeText(this,R.string.book_file_unavailable,Toast.LENGTH_SHORT).show();
                }
                else {
                    hideOpeningBook();
                    missingReading=previous;
                    offerReadingRecovery();
                }
            });
        });
    }

    private boolean canResume(Book book,Set<Uri> readableUris){
        if(!book.isDocument()){
            File file=new File(book.location);
            return file.isFile()&&file.canRead();
        }
        if(!BookTreeSources.canRead(readableUris,Uri.parse(book.location)))return false;
        try(java.io.InputStream stream=BookMetadata.open(this,book)){return true;}
        catch(java.io.IOException|SecurityException ignored){return false;}
    }

    private void offerReadingRecovery(){
        Book previous=missingReading;
        if(previous==null)return;
        dialog().setTitle(bookEdits.apply(previous).displayTitle()).setMessage(missingShortcut==null?R.string.last_book_unavailable:R.string.shortcut_missing)
            .setPositiveButton(R.string.choose_book_again,(d,w)->{
                pickingReplacement=pickFile(PICK_REPLACEMENT);
                if(!pickingReplacement)finishReadingRecovery();
            })
            .setNegativeButton(R.string.back_to_library,(d,w)->finishReadingRecovery())
            .setOnCancelListener(d->finishReadingRecovery()).show();
    }

    private void finishReadingRecovery(){
        if(missingReading!=null&&missingShortcut==null)readingSession.leave(missingReading.location);
        missingShortcut=null;
        missingReading=null;
        hideOpeningBook();
    }

    private void checkReplacement(Book previous,Book replacement,boolean remember,int request){
        String oldType=Book.extension(previous.name);
        String newType=Book.extension(replacement.name);
        if(!remember||!oldType.equals(newType)){
            replacementFailed();
            return;
        }
        ReadingBackup.readBinding(getApplicationContext(),previous.readerId(),result->{
            if(isDestroyed()||isFinishing()||request!=openRequest)return;
            try{
                JSONObject binding=new JSONObject(result==null?"null":result);
                String entry=binding.getString("entry");
                String expected=binding.getString("digest");
                worker.execute(()->{
                    String digest="";
                    try{
                        if("rar".equals(newType)&&!entry.isEmpty())BookContent.hash(this,replacement,"");
                        else digest=BookContent.hashForOpening(this,replacement,entry);
                    }catch(java.io.IOException|SecurityException failure){
                        runOnUiThread(()->{
                            if(!isDestroyed()&&!isFinishing()&&request==openRequest)replacementFailed();
                        });
                        return;
                    }
                    String actual=digest;
                    runOnUiThread(()->{
                        if(isDestroyed()||isFinishing()||request!=openRequest)return;
                        if(!expected.isEmpty()&&expected.equals(actual)){
                            recoverReading(previous,replacement,entry,actual,true,request);
                            return;
                        }
                        hideOpeningBook();
                        boolean unknown=expected.isEmpty()||actual.isEmpty();
                        dialog().setTitle(bookEdits.apply(replacement).displayTitle())
                            .setMessage(unknown?R.string.replacement_unverified:R.string.replacement_different)
                            .setPositiveButton(unknown?R.string.replacement_same_edition:R.string.replacement_keep_notes,
                                (d,w)->recoverReading(previous,replacement,entry,actual,unknown,request))
                            .setNegativeButton(android.R.string.cancel,(d,w)->offerReadingRecovery())
                            .setOnCancelListener(d->offerReadingRecovery()).show();
                    });
                });
            }catch(JSONException failure){replacementFailed();}
        });
    }

    private void recoverReading(Book previous,Book replacement,String entry,String digest,boolean exact,int request){
        openingBook.setVisibility(View.VISIBLE);
        ReadingBackup.relink(getApplicationContext(),previous.readerId(),replacement.readerId(),entry,digest,exact,result->{
            if(isDestroyed()||isFinishing()||request!=openRequest)return;
            if(!"true".equals(result)){replacementFailed();return;}
            if(exact){
                readingStatus.copyStatus(previous.identity,replacement.identity);
                if(!previous.identity.equals(replacement.identity))opened.remove(previous.identity);
            }else if(previous.identity.equals(replacement.identity))readingStatus.remove(Collections.singleton(previous.identity));
            if(missingShortcut!=null){
                shelves.relink(previous.identity,replacement.identity);
                BookShortcuts.remember(this,missingShortcut,replacement);
            }
            missingShortcut=null;missingReading=null;
            open(replacement.withOpenedAt(System.currentTimeMillis()),true,true);
        });
    }

    private void replacementFailed(){
        hideOpeningBook();
        Toast.makeText(this,R.string.replacement_unavailable,Toast.LENGTH_LONG).show();
        offerReadingRecovery();
    }
    private void openTransfer(ArrayList<String> selection){
        Intent intent=new Intent(this,LibraryTransferActivity.class);
        if(selection!=null)intent.putStringArrayListExtra(LibraryTransferActivity.BOOKS,selection);
        startActivityForResult(intent,TRANSFER);
    }

    private void addTransferredBooks(List<Book> books){
        Set<String> seen=new HashSet<>();
        for(Book book:books)seen.add(book.identity);
        for(Book book:LibraryTransfer.storedBooks(this))if(seen.add(book.identity))books.add(book);
    }

    private void refreshTransferredState(){
        long revision=LibraryTransfer.revision(this);
        if(revision==transferRevision)return;
        transferRevision=revision;
        ContinueWidget.refresh(this);
        shelves=new LibraryShelves(this);
        List<Book> updated=new ArrayList<>(catalog);
        addTransferredBooks(updated);
        catalog=updated;
        refreshOpenedCopies();
        filter();
        scan(true);
    }

    private void open(Book b) {open(sourceBooks.getOrDefault(b.identity,b),true);}
    private void open(Book b,boolean remember) {open(b,remember,false);}
    private void open(Book source,boolean remember,boolean resume) {
        open(source,remember,resume,null);
    }
    private void open(Book source,boolean remember,boolean resume,String note) {
        if(!LibraryTransfer.hasPending(this)){
            startBook(source,remember,resume,note);
            return;
        }
        int request=++openRequest;
        worker.execute(()->{
            List<LibraryTransfer.Pending> pending;
            try{pending=LibraryTransfer.pendingMatches(this,source);}
            catch(Exception unavailable){pending=Collections.emptyList();}
            List<LibraryTransfer.Pending> matches=pending;
            runOnUiThread(()->restorePending(source,matches,0,request,()->startBook(source,remember,resume,note)));
        });
    }

    private void restorePending(Book book,List<LibraryTransfer.Pending> matches,int index,int request,Runnable done){
        if(isDestroyed()||isFinishing()||openRequest!=request)return;
        if(index==matches.size()){done.run();return;}
        LibraryTransfer.Pending pending=matches.get(index);
        JSONObject records=new JSONObject(),verified=new JSONObject();
        try{
            if(LibraryTransfer.has(pending.chosen,LibraryTransfer.READING))
                pending.item.addRecords(records,verified,new LibraryTransfer.Match(book,""));
        }catch(JSONException invalid){done.run();return;}
        Runnable finish=()->{
            if(isDestroyed()||isFinishing()||openRequest!=request)return;
            try{
                pending.apply(this,book);
                shelves=new LibraryShelves(this);
            }catch(JSONException ignored){}
            restorePending(book,matches,index+1,request,done);
        };
        if(records.length()==0)finish.run();
        else ReadingBackup.importState(getApplicationContext(),records,verified,pending.preferLocal,count->{
            if(isDestroyed()||isFinishing()||openRequest!=request)return;
            if(count!=null)finish.run();else done.run();
        });
    }

    private void startBook(Book source,boolean remember,boolean resume,String note) {
        ++openRequest;
        if(remember&&!resume)source=source.withOpenedAt(System.currentTimeMillis());
        if(remember)readingSession.enter(source);
        if(remember){
            LinkedHashMap<String,Book> prior=new LinkedHashMap<>(opened);
            Book priorBook=prior.remove(source.identity);
            opened.clear();opened.put(source.identity,source);opened.putAll(prior);
            saveOpened();openedOrderChanged=true;
            ContinueWidget.opened(this,source);
            if(priorBook==null||source.size!=priorBook.size||source.modified!=priorBook.modified||source.isDocument())
                refreshOpenedCopies();
        }
        Book b=bookEdits.apply(source);
        Intent reader=new Intent(this,ReaderActivity.class).putExtra("name",b.name)
            .putExtra("location",b.location).putExtra("title",b.displayTitle()).putExtra("author",b.author)
            .putExtra("metadataEdited",bookEdits.hasDisplayEdits(b.identity))
            .putExtra("seriesKey",b.series.isEmpty()?"":b.seriesKey())
            .putExtra("hasBookTitle",!b.title.trim().isEmpty())
            .putExtra("modified",b.modified).putExtra("size",b.size)
            .putExtra("resume",resume);
        if(note!=null)reader.putExtra(ReaderActivity.OPEN_NOTE,note);
        ArrayList<String> nextIds=new ArrayList<>(),nextTitles=new ArrayList<>();
        List<Book> volumes=nextVolumes(b);
        for(Book next:volumes){
            nextIds.add(next.identity);
            nextTitles.add(next.displayTitle());
        }
        Book queued=nextQueued(b,volumes);
        if(queued!=null){
            nextIds.add(queued.identity);
            reader.putExtra(ReaderActivity.QUEUED_TITLE,queued.displayTitle());
        }
        reader.putStringArrayListExtra(ReaderActivity.NEXT_VOLUME_IDS,nextIds)
            .putStringArrayListExtra(ReaderActivity.NEXT_VOLUME_TITLES,nextTitles);
        addRecentBooks(reader,b);
        readerInFlight=true;
        startActivityForResult(reader,READ_BOOK);
    }

    private void addRecentBooks(Intent reader,Book current){
        ArrayList<Book> recent=new ArrayList<>();
        ArrayList<String> books=new ArrayList<>(),paths=new ArrayList<>();
        for(Book item:opened.values()){
            if(item.identity.equals(current.identity)||shelves.archive.contains(item.identity))continue;
            recent.add(bookEdits.apply(item));
            if(recent.size()==5)break;
        }
        if(recent.isEmpty())return;
        List<Book> visible=new ArrayList<>(recent);
        visible.add(current);
        for(Book item:recent){
            books.add(item.json().toString());
            String label="";
            if(visible.stream().anyMatch(other->other!=item&&other.displayTitle().equals(item.displayTitle())&&
                    other.author.equals(item.author)&&other.type().equals(item.type()))){
                String path=item.identity.startsWith("/")?item.identity:Uri.parse(item.location).getLastPathSegment();
                File parent=path==null?null:new File(path).getParentFile();
                label=(parent==null?"":parent.getName()+"/")+item.name;
            }
            paths.add(label);
        }
        reader.putStringArrayListExtra(ReaderActivity.RECENT_BOOKS,books)
            .putStringArrayListExtra(ReaderActivity.RECENT_PATHS,paths);
    }
    private List<Book> nextVolumes(Book current){
        if(current.series.isEmpty())return Collections.emptyList();
        String series=current.seriesKey();
        String currentKey=volumeKey(current);
        Book numberedNext=null;
        Map<String,Book> unread=new LinkedHashMap<>();
        Set<String> read=new HashSet<>();
        for(Book source:sourceBooks.values()){
            Book candidate=bookEdits.apply(source);
            String key=volumeKey(candidate);
            if(currentKey.equals(key)||!series.equals(candidate.seriesKey()))continue;
            if(readingStatus.isRead(candidate.identity))read.add(key);
            if(!visibleSource(candidate)||shelves.archive.contains(candidate.identity)
                    ||(!candidate.isDocument()&&!new File(candidate.location).isFile()))continue;
            if(current.volume>0&&candidate.volume>0){
                if(candidate.volume>current.volume&&(numberedNext==null||candidate.volume<numberedNext.volume))
                    numberedNext=candidate;
            }else unread.putIfAbsent(key,candidate);
        }
        if(numberedNext!=null)return Collections.singletonList(numberedNext);
        unread.keySet().removeAll(read);
        List<Book> choices=new ArrayList<>(unread.values());
        choices.sort(Comparator.comparing(Book::displayTitle,java.text.Collator.getInstance()));
        return choices;
    }
    void yearPaging(boolean active){winter.paging(active);}
    Book yearBook(Book book){return bookEdits.apply(book);}
    void yearCovers(LibraryCoverTile.CoverStack stack,List<Book> books){stack.bind(books,covers,rules);}
    static int distinctBooks(List<Book> files){
        Set<String> keys=new HashSet<>();
        for(Book file:files)keys.add(volumeKey(file));
        return keys.size();
    }
    static String volumeKey(Book book){
        return book.fingerprint.isEmpty()?"file:"+book.identity:"hash:"+book.fingerprint;
    }
    private void saveOpened(){
        JSONArray a=new JSONArray();for(Book item:opened.values())a.put(item.json());
        getPreferences(0).edit().putString("opened",a.toString()).apply();
    }
    private void leaveLibrary(){
        if(openingBook.getVisibility()==View.VISIBLE){
            ++openRequest;
            readingSession.enter(null);
            hideOpeningBook();
            return;
        }
        if(shelfKey!=null&&!deleting)leaveScope();
        else if(selecting()&&!deleting)clearSelection();
        else if(!inLibrary())leaveScope();
        else if(filtered()&&!deleting)setStatusFilter(StatusFilter.ALL);
        else if(!deleting){
            readingSession.enter(null);
            finish();
        }
    }
    private void hideOpeningBook(){
        shortcutOpening=false;
        openingBook.setVisibility(View.GONE);
    }
    @Override public void onBackPressed(){leaveLibrary();}
    @Override protected void onDestroy(){
        if(editionSession!=null)editionSession.close();
        main.removeCallbacks(applySearch);sampleWorker.shutdownNow();shareWorker.shutdownNow();worker.shutdownNow();covers.close();super.onDestroy();
    }
    private static class LibraryRow{
        final Book book;
        final String title,group,series,parentKey;
        final List<Book> members;
        boolean expanded;
        String special;
        LibraryRow(Book book){this(book,null);}
        LibraryRow(Book book,String parentKey){
            this.book=book;this.title=book.displayTitle();group=null;series=null;this.parentKey=parentKey;
            members=Collections.emptyList();
        }
        LibraryRow(Book book,String title,String group,String series){
            this.book=book;this.title=title;this.group=group;this.series=series;
            parentKey=null;members=new ArrayList<>();
        }
        boolean isCollection(){return group!=null||series!=null;}
        String key(){return special!=null?special:group!=null?"group:"+group:"series:"+series;}
        String expansionKey(){return "expanded:"+key();}
        String rowKey(){return isCollection()?expansionKey():(parentKey==null?"":parentKey+"\n")+"book:"+book.identity;}
    }

    private static final class LibraryAnchor {
        final String key;
        final int index,top;
        LibraryAnchor(String key,int index,int top){this.key=key;this.index=index;this.top=top;}
        Bundle save(){
            Bundle values=new Bundle();
            values.putString("key",key);
            values.putInt("index",index);
            values.putInt("top",top);
            return values;
        }
        static LibraryAnchor read(Bundle values){
            return values==null?null:new LibraryAnchor(values.getString("key",""),values.getInt("index"),values.getInt("top"));
        }
    }

    private class BookAdapter extends BaseAdapter {
        private int lastFirst=-1,lastEnd=-1,direction=1;
        @Override public void notifyDataSetChanged(){
            lastFirst=lastEnd=-1;
            covers.prefetch(Collections.emptyList(),rules);
            super.notifyDataSetChanged();
        }
        void prefetch(int first,int count){
            int end=first+count;
            if(first==lastFirst&&end==lastEnd)return;
            if(lastFirst>=0)direction=first<lastFirst||first==lastFirst&&end<lastEnd?-1:1;
            else if(first==0)direction=1;
            lastFirst=first;
            lastEnd=end;
            if(count==0||libraryMode==LibraryMode.COMPACT){
                covers.prefetch(Collections.emptyList(),rules);
                return;
            }
            // Count individual images, including the two covers of a stack.
            int start=direction>0?libraryIndex(end):libraryIndex(first)-1;
            List<Book> next=new ArrayList<>(2);
            for(int i=start;i>=0&&i<libraryRows.size()&&next.size()<2;i+=direction){
                LibraryRow row=libraryRows.get(i);
                if(!row.isCollection())next.add(row.book);
                else if(libraryMode==LibraryMode.COVERS||!LibraryShelves.FAVORITES.equals(row.special)){
                    for(int j=0;j<Math.min(2,row.members.size())&&next.size()<2;j++)next.add(row.members.get(j));
                }
            }
            covers.prefetch(next,rules);
        }
        int libraryIndex(int displayIndex){return Math.max(0,displayIndex-folders.size())*(libraryMode==LibraryMode.COVERS?coverColumns:1);}
        int displayIndex(int libraryIndex){return folders.size()+(libraryMode==LibraryMode.COVERS?libraryIndex/coverColumns:libraryIndex);}
        public int getCount(){
            return folders.size()+(libraryMode==LibraryMode.COVERS?(libraryRows.size()+coverColumns-1)/coverColumns:libraryRows.size());
        }
        public LibraryRow getItem(int i){return i<folders.size()?null:libraryRows.get(libraryIndex(i));}
        public long getItemId(int i){return i;}
        @Override public int getViewTypeCount(){return 4;}
        @Override public int getItemViewType(int i){
            if(i<folders.size())return 3;
            return libraryMode==LibraryMode.COVERS?2:libraryMode==LibraryMode.COMPACT?1:0;
        }
        public View getView(int i,View recycled,ViewGroup parent){
            if(i<folders.size()){
                FolderRow row=recycled==null?new FolderRow():(FolderRow)recycled;
                row.bind(folders.get(i));
                return row;
            }
            if(libraryMode==LibraryMode.COVERS){
                CoverLine row=recycled==null?new CoverLine():(CoverLine)recycled;
                row.bind(libraryIndex(i));
                return row;
            }
            BookRow row=recycled==null?new BookRow(libraryMode==LibraryMode.COMPACT):(BookRow)recycled;
            row.bind(getItem(i));
            return row;
        }
    }

    private final class FolderRow extends LinearLayout {
        final TextView name=label("",16,INK),count=label("",14,MUTED);
        FolderRow(){
            super(LibraryActivity.this);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(20),dp(10),dp(16),dp(10));
            setMinimumHeight(dp(60));
            ImageView icon=new ImageView(getContext()),arrow=new ImageView(getContext());
            icon.setImageResource(R.drawable.library_open_file);
            arrow.setImageResource(R.drawable.library_disclosure);
            bindAppearance(icon,a->icon.setColorFilter(a.accent));
            bindAppearance(arrow,a->arrow.setColorFilter(a.muted));
            addView(icon,dp(26),dp(26));
            name.setMaxLines(2);name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(dp(14),0,dp(8),0);
            addView(name,new LayoutParams(0,-2,1));
            count.setPadding(0,0,dp(8),0);
            addView(count);
            addView(arrow,dp(18),dp(18));
        }
        void bind(LibraryFolders.Row child){
            name.setText(child.denied?getString(R.string.book_folder_disconnected,child.name):child.name);
            count.setText(child.denied?"":String.valueOf(child.count));
            count.setContentDescription(child.denied?null:getString(R.string.books_count,child.count));
        }
    }

    private final class CoverLine extends LinearLayout {
        CoverLine(){
            super(LibraryActivity.this);
            setGravity(Gravity.TOP);
            setBaselineAligned(false);
            setPadding(dp(16),dp(7),dp(16),dp(9));
        }
        void bind(int start){
            while(getChildCount()>coverColumns)removeViewAt(getChildCount()-1);
            for(int i=getChildCount();i<coverColumns;i++){
                LayoutParams params=new LayoutParams(0,-2,1);
                if(i>0)params.setMarginStart(dp(10));
                addView(new LibraryCoverTile(LibraryActivity.this),params);
            }
            for(int i=0;i<coverColumns;i++){
                LibraryCoverTile tile=(LibraryCoverTile)getChildAt(i);
                int index=start+i;
                tile.setVisibility(index<libraryRows.size()?View.VISIBLE:View.INVISIBLE);
                if(index>=libraryRows.size())continue;
                LibraryRow row=libraryRows.get(index);
                if(row.isCollection()){
                    tile.bindCollection(row.title,row.group!=null,row.special,row.members,selecting(),selectedMembers(row),covers,rules,
                        ()->activateLibraryRow(row,false),()->activateLibraryRow(row,true));
                    continue;
                }
                Book book=row.book;
                String byline=showCopies?displayPath(book):book.author;
                if(seriesShelf()&&book.volume>0){
                    String volume=getString(R.string.volume_number,java.text.NumberFormat.getInstance(
                        getResources().getConfiguration().getLocales().get(0)).format(book.volume));
                    byline=showCopies?volume+" — "+displayPath(book):volume;
                }
                if(byline.isEmpty())byline=book.type();
                boolean selecting=selecting();
                bindBadges(tile.badges,book);
                tile.bind(book,queueRank(book),byline,readingProgress(book),selecting,isRowSelected(book),covers,rules,
                    ()->activateLibraryRow(row,false),()->activateLibraryRow(row,true),
                    !selecting&&!deleting?anchor->showBookActions(anchor,book):null);
            }
        }
    }

    private int selectedMembers(LibraryRow row){
        if(selection.isEmpty())return 0;
        int count=0;
        for(Book member:row.members)if(isRowSelected(member))count++;
        return count;
    }

    private int readingProgress(Book book){
        return readingProgress(rowFiles.get(book.identity));
    }

    private int readingProgress(List<Book> files){
        int progress=-1;
        for(Book file:files){
            if(readingStatus.isRead(file.identity))return 100;
            progress=Math.max(progress,readingStatus.progress(file.identity));
        }
        return progress;
    }

    private class BookRow extends LinearLayout {
        private final TextView subtitle, details;
        private final BookBadges badges;
        private final LibraryCoverTile.QueueTitle heading;
        private final ImageView cover,selectionMark,star;
        private final FrameLayout thumb;
        private LibraryCoverTile.CoverStack stack;
        private final Button bookActions;
        private final FrameLayout actions;
        private final ImageView chevron;
        private final LinearLayout progressRow;
        private final ProgressBar bookProgress;
        private final TextView percent;
        private boolean collection,nested;
        private LibraryRow boundRow;
        private final boolean compact;
        private ReadingAppearance rowAppearance;
        BookRow(boolean compact){
            super(LibraryActivity.this);
            this.compact=compact;
            setGravity(Gravity.CENTER_VERTICAL);
            thumb=new FrameLayout(LibraryActivity.this);
            bindAppearance(thumb,a->thumb.setBackground(shape(a.control,5)));thumb.setClipToOutline(true);
            addView(thumb,new LayoutParams(dp(43),dp(60)));
            if(compact)thumb.setVisibility(View.GONE);
            ImageView placeholder=new ImageView(LibraryActivity.this);
            placeholder.setImageResource(android.R.drawable.ic_menu_agenda);
            bindAppearance(placeholder,a->placeholder.setColorFilter(a.muted));placeholder.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            placeholder.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            placeholder.setPadding(dp(10),dp(14),dp(10),dp(14));
            thumb.addView(placeholder,-1,-1);
            cover=new ImageView(LibraryActivity.this);cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
            bindAppearance(cover,a->cover.setBackgroundColor(a.control));
            thumb.addView(cover,-1,-1);
            star=new ImageView(LibraryActivity.this);
            star.setImageResource(R.drawable.library_star);
            star.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            star.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            bindAppearance(star,a->{
                star.setImageTintList(ColorStateList.valueOf(a.accent));
                star.setBackground(shape(ReadingAppearance.mix(a.paper,a.accent,.1f),8));
            });
            addView(star,new LayoutParams(dp(compact?32:43),dp(compact?32:60)));

            LinearLayout info=new LinearLayout(LibraryActivity.this);info.setOrientation(1);info.setPadding(compact?0:dp(12),0,0,0);
            addView(info,new LayoutParams(0,-2,1));
            TextView title=label("",compact?15:16,INK);themedText(title,INK,Typeface.BOLD);
            title.setMaxLines(2);title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            heading=new LibraryCoverTile.QueueTitle(LibraryActivity.this,title);
            info.addView(heading,new LayoutParams(-2,-2));
            LinearLayout byline=new LinearLayout(LibraryActivity.this);
            byline.setGravity(Gravity.CENTER_VERTICAL);
            badges=new BookBadges(LibraryActivity.this,false);
            byline.addView(badges);
            subtitle=label("",13,MUTED);subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
            subtitle.setMaxLines(getResources().getConfiguration().fontScale>1.2f?2:1);
            byline.addView(subtitle,new LayoutParams(0,-2,1));
            info.addView(byline,new LayoutParams(-1,-2));
            details=label("",11,MUTED);details.setPadding(0,dp(2),0,0);info.addView(details);
            details.setSingleLine();details.setEllipsize(TextUtils.TruncateAt.END);
            if(compact)details.setVisibility(View.GONE);
            progressRow=new LinearLayout(LibraryActivity.this);progressRow.setGravity(Gravity.CENTER_VERTICAL);
            progressRow.setPadding(0,dp(3),0,0);
            bookProgress=new ProgressBar(LibraryActivity.this,null,android.R.attr.progressBarStyleHorizontal);
            bookProgress.setMax(100);
            bindAppearance(bookProgress,a->{
                bookProgress.setProgressTintList(ColorStateList.valueOf(a.accent));
                bookProgress.setProgressBackgroundTintList(ColorStateList.valueOf(a.line));
            });
            progressRow.addView(bookProgress,new LayoutParams(0,dp(3),1));
            percent=label("",11,GREEN);percent.setPadding(dp(7),0,0,0);
            progressRow.addView(percent);
            info.addView(progressRow,new LayoutParams(-1,-2));
            if(compact)progressRow.setVisibility(View.GONE);
            bookActions=button("⋮",false,null);
            bookActions.setFocusable(false);
            bookActions.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,22);bookActions.setMinWidth(0);bookActions.setPadding(0,0,0,0);
            bookActions.setTooltipText(getString(R.string.book_actions));
            bindAppearance(bookActions,a->{
                bookActions.setBackground(buttonBackground(Color.TRANSPARENT,a.pressed,12));bookActions.setPadding(0,0,0,0);
            });
            actions=new FrameLayout(LibraryActivity.this);
            actions.addView(bookActions,new FrameLayout.LayoutParams(-1,-1));
            selectionMark=new ImageView(LibraryActivity.this);
            selectionMark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            selectionMark.setScaleType(ImageView.ScaleType.CENTER);
            actions.addView(selectionMark,new FrameLayout.LayoutParams(-1,-1));
            addView(actions,new LayoutParams(dp(44),dp(48)));
            chevron=new ImageView(LibraryActivity.this);
            chevron.setImageResource(R.drawable.library_disclosure);
            chevron.setScaleType(ImageView.ScaleType.CENTER);
            bindAppearance(chevron,a->chevron.setImageTintList(ColorStateList.valueOf(a.accent)));
            chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(chevron,new LayoutParams(dp(44),dp(48)));
            bindAppearance(this,a->paintRow(a));
        }
        private void paintRow(ReadingAppearance a){
            rowAppearance=a;
            setBackground(isActivated()?new ColorDrawable(ReadingAppearance.mix(a.paper,a.accent,.10f)):null);
            int space=dp(compact?4:nested?7:10);
            setPadding(dp(16)+dp(nested?22:2),space,dp(16)+dp(2),space);
        }
        void bind(LibraryRow row){
            animate().cancel();setTranslationY(0);setAlpha(1f);
            chevron.animate().cancel();
            boundRow=row;
            Book book=row.book;
            collection=row.isCollection();
            nested=row.parentKey!=null;
            boolean favorite=LibraryShelves.FAVORITES.equals(row.special);
            boolean automatic=SmartShelves.isSmart(row.special);
            star.setImageResource(automatic?R.drawable.library_search:R.drawable.library_star);
            star.setVisibility(favorite||automatic?View.VISIBLE:View.GONE);
            boolean stacked=collection&&!compact&&!favorite&&!automatic&&row.members.size()>1;
            thumb.setVisibility(compact||favorite||automatic||stacked?View.GONE:View.VISIBLE);
            if(stacked){
                if(stack==null){
                    stack=new LibraryCoverTile.CoverStack(LibraryActivity.this,true);
                    addView(stack,0,new LayoutParams(dp(43),dp(60)));
                }
                stack.bind(row.members,covers,rules);
            }
            if(stack!=null)stack.setVisibility(stacked?View.VISIBLE:View.GONE);
            if(compact)((LayoutParams)star.getLayoutParams()).setMarginEnd(dp(10));
            if(rowAppearance!=appearance)repaint(this);
            boolean selecting=selecting();
            chevron.setVisibility(collection&&!selecting?View.VISIBLE:View.GONE);
            chevron.setRotation(row.expanded?90:0);
            boolean showActions=!selecting&&!deleting;
            bookActions.setVisibility(showActions?View.VISIBLE:View.INVISIBLE);
            selectionMark.setVisibility(selecting?View.VISIBLE:View.GONE);
            int members=collection?selectedMembers(row):0;
            boolean selected=collection?members==row.members.size():isRowSelected(book);
            setActivated(selected);
            if(selecting){
                selectionMark.setImageResource(selected?R.drawable.library_checked:R.drawable.library_unchecked);
                selectionMark.setImageTintList(ColorStateList.valueOf(selected?appearance.accent:
                    ReadingAppearance.mix(appearance.paper,appearance.muted,.65f)));
            }
            if(Build.VERSION.SDK_INT>=30)setStateDescription(selecting?getString(selected?R.string.book_selected:R.string.book_not_selected):
                collection?getString(row.expanded?R.string.collection_expanded:R.string.collection_collapsed):null);
            paintRow(appearance);
            boolean paths=showCopies&&!collection;
            details.setVisibility(!compact||paths?View.VISIBLE:View.GONE);
            details.setEllipsize(paths?TextUtils.TruncateAt.MIDDLE:TextUtils.TruncateAt.END);
            if(row.isCollection()){
                badges.reset();
                progressRow.setVisibility(View.GONE);
                heading.bind(row.title,null);
                if(showActions){
                    bookActions.setContentDescription(getString(R.string.actions_for_book,row.title));
                    bookActions.setOnClickListener(v->showShelfActions(v,row));
                }
                String name=automatic?getString(R.string.smart_shelf):row.special!=null?row.members.get(0).displayTitle():row.group!=null?getString(R.string.group):
                    book.author.isEmpty()?getString(R.string.series):getString(R.string.series_with_author,book.author);
                String count=getString(row.group!=null?R.string.books_count:R.string.volumes_count,row.members.size());
                String summary=members>0&&!selected?members+"/"+row.members.size():count;
                if(LibraryShelves.QUEUE.equals(row.special)){
                    subtitle.setText(summary);
                    details.setVisibility(View.GONE);
                }else{
                    subtitle.setText(compact?summary+" — "+name:name);
                    details.setText(summary);
                }
                if(!favorite&&!automatic&&!stacked)bindCover(row.members.get(0),row.title);
                return;
            }
            bindBadges(badges,book);
            heading.bind(book.displayTitle(),queueRank(book));
            String author=book.author.isEmpty()?book.subtitle(LibraryActivity.this):book.author;
            String volume=(nested||seriesShelf())&&book.volume>0?getString(R.string.volume_number,java.text.NumberFormat.getInstance(getResources().getConfiguration().getLocales().get(0)).format(book.volume))+" — ":"";
            details.setText(paths?displayPath(book):volume+book.type());
            int progress=readingProgress(book);
            if(compact){
                String status=progress==100?getString(R.string.finished):progress<0?"":progress+"%";
                List<String> fields=new ArrayList<>(3);
                fields.add(volume+book.type());
                if(!status.isEmpty())fields.add(status);
                String description=author;
                if(!description.isEmpty())fields.add(description);
                subtitle.setText(String.join(" — ",fields));
            }else{
                subtitle.setText(paths?volume+book.type()+" — "+author:author);
                bindProgress(progress);
            }
            if(showActions){
                bookActions.setContentDescription(getString(R.string.actions_for_book,book.displayTitle()));
                bookActions.setOnClickListener(v->showBookActions(v,book));
            }
            bindCover(book,book.displayTitle());
        }
        private void bindCover(Book book,String title){
            if(compact)return;
            cover.setContentDescription(getString(R.string.cover_of,title));
            covers.bind(cover,book,rules);
        }
        void animateEntry(float fromY,float fromAlpha){
            setTranslationY(fromY);setAlpha(fromAlpha);
            animate().translationY(0).alpha(1f).setDuration(COLLECTION_ANIMATION_MS)
                .setInterpolator(new DecelerateInterpolator()).start();
        }
        void animateChevron(float fromAngle,boolean expanded){
            chevron.setRotation(fromAngle);
            chevron.animate().rotation(expanded?90:0).setDuration(COLLECTION_ANIMATION_MS)
                .setInterpolator(new DecelerateInterpolator()).start();
        }
        private void bindProgress(int progress){
            boolean read=progress==100;
            progressRow.setVisibility(progress>=0?View.VISIBLE:View.GONE);
            bookProgress.setVisibility(read?View.GONE:View.VISIBLE);
            bookProgress.setProgress(Math.max(0,progress));
            percent.setText(read?getString(R.string.finished):progress+"%");
            percent.setPadding(read?0:dp(7),0,0,0);
        }
    }
}
