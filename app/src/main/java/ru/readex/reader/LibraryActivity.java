package ru.readex.reader;

import android.Manifest;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.provider.DocumentsContract;
import android.text.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.text.Collator;

public class LibraryActivity extends Surface {
    private static final int PICK=20, ACCESS=21, READ_BOOK=22;
    private static final int CATALOG_REVISION=5;
    private static final int GUIDED_DELETES=3;
    private static final long PASSIVE_SCAN_INTERVAL=60_000;
    private static final String[] SORT_OPTIONS={"Недавние","По названию","По автору","По дате файла"};
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable passiveScan=this::runPassiveScan;
    private List<Book> catalog=new ArrayList<>(), shown=new ArrayList<>();
    private final List<LibraryRow> libraryRows=new ArrayList<>();
    private final Map<String,List<Book>> rowFiles=new HashMap<>();
    private final Map<String,Book> sourceBooks=new HashMap<>();
    private final LinkedHashMap<String,Book> opened=new LinkedHashMap<>();
    private EditText query;
    private TextView headingTitle,status,empty;
    private Button firstScan,archiveButton,readingStatusButton;
    private ImageButton librarySettings,sortButton,backButton;
    private ListView list;
    private LibraryRefreshLayout refreshLayout;
    private LinearLayout selectionBar;
    private int sortOrder,volumeSort=-1;
    private boolean sortDescending,volumeDescending;
    private CatalogRules rules;
    private BookAdapter adapter;
    private CoverLoader covers;
    private LibraryShelves shelves;
    private BookEdits bookEdits;
    private ReadingSession readingSession;
    private ReadingStatus readingStatus;
    private final SharedPreferences.OnSharedPreferenceChangeListener readingStatusChanged=(prefs,key)->{
        if(adapter!=null&&!isDestroyed())adapter.notifyDataSetChanged();
    };
    private int openRequest;
    private final Set<String> selection=new LinkedHashSet<>();
    private String group,seriesKey;
    private String libraryQuery="";
    private int libraryScroll,libraryTop;
    private boolean archiveScope, deleting, showCopies, volumeOrder, groupSeries, groupShelves;
    private boolean scanning,indexed,scanProgress,catalogReady,resumed,rescanRequested,downloadsChanged;
    private String pendingNextVolume;
    private FileObserver downloadsObserver;
    private String error="";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::leaveLibrary);
        covers=new CoverLoader(this);
        shelves=new LibraryShelves(this);
        bookEdits=new BookEdits(this);
        readingSession=new ReadingSession(this);
        readingStatus=new ReadingStatus(this);
        rules=CatalogRules.load(this);
        sortOrder=Math.max(0,Math.min(SORT_OPTIONS.length-1,getPreferences(0).getInt("sort",0)));
        sortDescending=getPreferences(0).getBoolean("sort-descending",defaultDescending(sortOrder));
        showCopies=getPreferences(0).getBoolean("show-copies",false);
        groupSeries=getPreferences(0).getBoolean("group-series",true);
        groupShelves=getPreferences(0).getBoolean("group-shelves",true);
        Set<String> readableUris=new HashSet<>();
        for(UriPermission p:getContentResolver().getPersistedUriPermissions())
            if(p.isReadPermission())readableUris.add(p.getUri().toString());
        try {
            JSONArray a=new JSONArray(getPreferences(0).getString("opened","[]"));
            for(int i=0;i<a.length();i++) {
                Book b=Book.read(a.getJSONArray(i));
                if(b.isDocument()?readableUris.contains(b.location):!hasAccess()||new java.io.File(b.location).isFile())
                    opened.putIfAbsent(b.identity,b);
            }
        } catch(JSONException ignored) {}
        indexed=getPreferences(0).getBoolean("indexed",false);
        LinearLayout shell=new LinearLayout(this); shell.setOrientation(1); mount(shell);
        LinearLayout page=new LinearLayout(this); page.setOrientation(1); page.setPadding(dp(16),dp(10),dp(16),0);
        shell.addView(page,-1,-1);
        LinearLayout heading=new LinearLayout(this);heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setPadding(0,0,0,dp(9));
        backButton=iconButton(R.drawable.library_back,"Назад к библиотеке",this::leaveScope);
        backButton.setVisibility(View.GONE);
        LinearLayout.LayoutParams backBox=new LinearLayout.LayoutParams(dp(44),dp(44));
        backBox.rightMargin=dp(8);heading.addView(backButton,backBox);
        headingTitle=label("Библиотека",26,INK);headingTitle.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        headingTitle.setSingleLine();headingTitle.setEllipsize(TextUtils.TruncateAt.END);
        heading.addView(headingTitle,new LinearLayout.LayoutParams(0,-2,1));
        ImageButton pick=iconButton(R.drawable.library_open_file,"Открыть файл",this::pickFile);
        heading.addView(pick,new LinearLayout.LayoutParams(dp(44),dp(44)));
        librarySettings=iconButton(R.drawable.library_settings,"Настройки библиотеки",this::openLibrarySettings);
        librarySettings.setBackground(buttonBackground(0xffe9eef1,0xffe0f0fb,22));
        LinearLayout.LayoutParams settingsBox=new LinearLayout.LayoutParams(dp(44),dp(44));
        settingsBox.leftMargin=dp(6);heading.addView(librarySettings,settingsBox);
        page.addView(heading);
        query=new EditText(this); query.setSingleLine(true); query.setTextSize(15); query.setHint("Название, автор или файл");
        query.setTextColor(INK);query.setHintTextColor(MUTED);query.setBackgroundColor(Color.TRANSPARENT);
        query.setPadding(dp(14),0,dp(8),0);
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        query.setOnEditorActionListener((view,action,event)->{
            if(action!=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)return false;
            hideKeyboard();query.clearFocus();return true;
        });
        LinearLayout searchBox=new LinearLayout(this);searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setBackground(shape(0xffe9eef1,12));
        searchBox.addView(query,new LinearLayout.LayoutParams(0,-1,1));
        Button clearSearch=toolbarButton("×","Очистить поиск",()->query.setText(""));
        searchBox.addView(clearSearch,new LinearLayout.LayoutParams(dp(44),dp(44)));
        clearSearch.setVisibility(View.GONE);
        LinearLayout searchBar=new LinearLayout(this);
        searchBar.addView(searchBox,new LinearLayout.LayoutParams(0,dp(50),1));
        sortButton=iconButton(R.drawable.library_sort,"Сортировка",this::chooseSort);
        LinearLayout.LayoutParams sortBox=new LinearLayout.LayoutParams(dp(50),dp(50));
        sortBox.leftMargin=dp(8);searchBar.addView(sortButton,sortBox);
        page.addView(searchBar,-1,-2);
        LinearLayout summary=new LinearLayout(this);summary.setGravity(Gravity.CENTER_VERTICAL);
        summary.setPadding(0,dp(10),0,dp(5));
        readingStatusButton=button("Статус",false,v->chooseReadingStatus());
        readingStatusButton.setVisibility(View.GONE);
        summary.addView(readingStatusButton,new LinearLayout.LayoutParams(-2,dp(38)));
        status=label("",13,MUTED);status.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        status.setPadding(dp(8),0,0,0);
        summary.addView(status,new LinearLayout.LayoutParams(0,-2,1));
        page.addView(summary);
        list=new ListView(this); list.setDivider(new android.graphics.drawable.ColorDrawable(0xffdfe4e8));list.setDividerHeight(1);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        FrameLayout emptyState=new FrameLayout(this);emptyState.setClickable(true);
        emptyState.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout emptyBody=new LinearLayout(this);emptyBody.setOrientation(LinearLayout.VERTICAL);
        emptyBody.setGravity(Gravity.CENTER);emptyBody.setPadding(dp(20),0,dp(20),0);
        empty=label("",16,MUTED);empty.setGravity(Gravity.CENTER);
        emptyBody.addView(empty);
        firstScan=button("Найти книги",true,v->requestScan());
        LinearLayout.LayoutParams scanBox=new LinearLayout.LayoutParams(-2,dp(44));scanBox.topMargin=dp(14);
        emptyBody.addView(firstScan,scanBox);
        emptyState.addView(emptyBody,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER));
        refreshLayout=new LibraryRefreshLayout(this,list,emptyState,()->!scanning&&!deleting&&selection.isEmpty(),this::requestScan);
        page.addView(refreshLayout,new LinearLayout.LayoutParams(-1,0,1));
        list.setEmptyView(emptyState);adapter=new BookAdapter();list.setAdapter(adapter);
        selectionBar=new LinearLayout(this);selectionBar.setGravity(Gravity.CENTER_VERTICAL);
        selectionBar.setPadding(0,dp(4),0,dp(5));
        addSelectionButton("Редактировать",this::chooseBookToEdit);
        addSelectionButton("В группу",this::chooseGroup);
        archiveButton=addSelectionButton("В архив",this::archiveSelection);
        Button delete=addSelectionButton("Удалить",this::confirmDelete);
        delete.setTextColor(0xff9b3937);
        page.addView(selectionBar);
        list.setOnItemClickListener((parent,v,pos,id)->{
            if(deleting)return;
            LibraryRow row=libraryRows.get(pos);
            if(row.isCollection())navigate(row.group,row.series,false,row.title);
            else if(selection.isEmpty())open(row.book);else toggleSelection(row.book);
        });
        list.setOnItemLongClickListener((parent,v,pos,id)->{
            if(!deleting&&!scanning){
                LibraryRow row=libraryRows.get(pos);
                if(row.isCollection())navigate(row.group,row.series,false,row.title);
                else toggleSelection(row.book);
            }
            return true;
        });
        query.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int c,int f){}
            public void afterTextChanged(Editable e){}
            public void onTextChanged(CharSequence s,int a,int before,int count){
                clearSearch.setVisibility(s.length()>0?View.VISIBLE:View.GONE);
                filter();list.setSelection(0);
            }
        });
        page.setFocusableInTouchMode(true); page.requestFocus(); filter();
        worker.execute(()->{
            List<Book> books=BookIndex.load(this);
            boolean granted=hasAccess();
            boolean missing=granted&&books.removeIf(book->!book.isDocument()&&!new java.io.File(book.location).isFile());
            runOnUiThread(()->{
                if(isDestroyed())return;
                catalog=books;catalogReady=true;filter();
                if(pendingNextVolume!=null){
                    String identity=pendingNextVolume;
                    pendingNextVolume=null;
                    openNextVolume(identity);
                }
                if(rescanRequested){rescanRequested=false;scan(false);}
                else if(indexed&&granted&&(missing||getPreferences(0).getInt("catalog-revision",0)<CATALOG_REVISION))scan(true);
                else schedulePassiveScan(1500);
            });
        });
        if(state==null){
            String action=getIntent().getAction();
            if(Intent.ACTION_VIEW.equals(action))accept(getIntent());
            else if(Intent.ACTION_MAIN.equals(action)&&isTaskRoot())restoreReadingSession(readableUris);
        }
    }
    private TextView label(String text,int size,int color){
        TextView t=new TextView(this);t.setText(text);t.setTextSize(size);t.setTextColor(color);return t;
    }
    private GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private StateListDrawable buttonBackground(int normal,int pressed,int radius){
        StateListDrawable background=new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_pressed},shape(pressed,radius));
        background.addState(new int[]{android.R.attr.state_focused},shape(pressed,radius));
        background.addState(new int[]{},shape(normal,radius));
        return background;
    }
    private Button button(String text,boolean primary,View.OnClickListener listener){
        Button b=new Button(this);b.setText(text);b.setAllCaps(false);
        b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},
            new int[]{MUTED,primary?0xffffffff:GREEN}));
        b.setStateListAnimator(null);b.setBackgroundTintList(null);
        b.setBackground(buttonBackground(primary?GREEN:0xffe8edf0,primary?0xff32758e:0xffe0f0fb,8));
        b.setPadding(dp(12),0,dp(12),0);b.setOnClickListener(listener);return b;
    }
    private Button toolbarButton(String glyph,String description,Runnable action){
        Button control=button(glyph,false,v->action.run());
        control.setContentDescription(description);control.setTextSize(23);control.setMinWidth(0);
        control.setTooltipText(description);
        control.setPadding(0,0,0,0);control.setBackground(buttonBackground(0xffe9eef1,0xffe0f0fb,12));
        return control;
    }
    private ImageButton iconButton(int icon,String description,Runnable action){
        ImageButton control=new ImageButton(this);
        control.setImageResource(icon);control.setScaleType(ImageView.ScaleType.CENTER);
        control.setPadding(0,0,0,0);control.setBackgroundTintList(null);control.setStateListAnimator(null);
        control.setBackground(buttonBackground(0xffe9eef1,0xffe0f0fb,12));
        control.setContentDescription(description);control.setTooltipText(description);
        control.setOnClickListener(view->action.run());return control;
    }
    private void openLibrarySettings(){
        if(!android.animation.ValueAnimator.areAnimatorsEnabled()){showLibrarySettings();return;}
        librarySettings.animate().rotationBy(60).setDuration(220).withEndAction(()->{
            librarySettings.setRotation(0);
            if(!isFinishing()&&!isDestroyed()&&hasWindowFocus()&&librarySettings.isEnabled())showLibrarySettings();
        }).start();
    }
    private void hideKeyboard(){
        getSystemService(android.view.inputmethod.InputMethodManager.class)
            .hideSoftInputFromWindow(query.getWindowToken(),0);
    }
    private Button addSelectionButton(String title,Runnable action){
        Button control=button(title,false,v->action.run());
        control.setTextSize(12);control.setPadding(dp(3),0,dp(3),0);control.setMinWidth(0);
        LinearLayout.LayoutParams box=new LinearLayout.LayoutParams(0,-2,selectionBar.getChildCount()==0?1.35f:1);
        if(selectionBar.getChildCount()>0)box.leftMargin=dp(4);
        selectionBar.addView(control,box);
        return control;
    }
    private void filter() {
        if(group!=null&&!shelves.groups.containsKey(group)){
            leaveScope();return;
        }
        String q=CatalogRules.normalize(query.getText().toString());
        String[] words=q.isEmpty()?new String[0]:q.split("\\s+");
        Map<String,Book> updated=new HashMap<>();
        for(Book b:catalog) updated.putIfAbsent(b.identity,b);
        LinkedHashMap<String,Book> all=new LinkedHashMap<>();
        for(Book b:opened.values()) all.put(b.identity,b.withIndexMetadata(updated.get(b.identity)));
        for(Book b:catalog) all.putIfAbsent(b.identity,b);
        sourceBooks.clear();sourceBooks.putAll(all);
        Map<String,List<String>> memberships=new HashMap<>();
        shelves.groups.forEach((name,members)->members.forEach(id->memberships.computeIfAbsent(id,k->new ArrayList<>()).add(name)));
        Map<String,List<Book>> rows=new LinkedHashMap<>();
        for(Book source:all.values()) {
            Book b=bookEdits.apply(source);
            if(!rules.allows(b)||archiveScope!=shelves.archive.contains(b.identity))continue;
            if(group!=null&&!shelves.groups.getOrDefault(group,Collections.emptySet()).contains(b.identity))continue;
            if(seriesKey!=null&&(!seriesKey.equals(b.seriesKey())||groupShelves&&memberships.containsKey(b.identity)))continue;
            String haystack=b.searchText();
            if(inLibrary()&&!showCopies&&memberships.containsKey(b.identity))
                haystack+=" "+CatalogRules.normalize(String.join(" ",memberships.get(b.identity)));
            boolean matches=true;
            for(String word:words) if(!haystack.contains(word)){matches=false;break;}
            if(matches){
                String key=showCopies||b.fingerprint.isEmpty()?"file:"+b.identity:"hash:"+b.fingerprint;
                rows.computeIfAbsent(key,k->new ArrayList<>()).add(b);
            }
        }
        shown=new ArrayList<>();
        rowFiles.clear();
        Set<String> visible=new HashSet<>();
        for(List<Book> files:rows.values()){
            Book first=files.get(0);
            shown.add(first);
            rowFiles.put(first.identity,files);
            for(Book file:files)visible.add(file.identity);
        }
        volumeOrder=seriesKey!=null||group!=null&&oneSeries(shown);
        sortButton.setImageResource(descending()?R.drawable.library_sort:R.drawable.library_sort_ascending);
        sortButton.setContentDescription("Сортировка: "+sortName(currentSort())+
            (descending()?", по убыванию":", по возрастанию"));
        sortShown();
        if(!q.isEmpty())shown.sort(Comparator.comparing(book->!hasExactTitle(book,q)));
        buildLibraryRows(memberships,q);
        selection.retainAll(visible);
        selectionBar.setVisibility(selection.isEmpty()?View.GONE:View.VISIBLE);
        readingStatusButton.setVisibility(selection.isEmpty()?View.GONE:View.VISIBLE);
        readingStatusButton.setEnabled(!deleting&&!scanning);
        archiveButton.setText(archiveScope?"Вернуть":"В архив");
        refreshLayout.setRefreshing(scanProgress);
        firstScan.setVisibility(q.isEmpty()&&inLibrary()&&all.isEmpty()&&!indexed&&!scanning?View.VISIBLE:View.GONE);
        librarySettings.setEnabled(!deleting&&!scanProgress);
        for(int i=0;i<selectionBar.getChildCount();i++)selectionBar.getChildAt(i).setEnabled(!deleting&&!scanning);
        adapter.notifyDataSetChanged();
        status.setText(deleting?"Удаляем выбранные книги…":scanProgress?"":!selection.isEmpty()?"Выбрано файлов · "+selection.size():!error.isEmpty()?error:
            all.isEmpty()&&!indexed&&!archiveScope?"":q.isEmpty()?(showCopies?"Файлов · ":"Книг · ")+shown.size():"Найдено · "+shown.size());
        empty.setText(scanProgress?"":!q.isEmpty()?"Совпадений нет":archiveScope?"Архив пуст":group!=null?"В группе пока нет книг":
            indexed?"Подходящих книг пока нет":"Книги с телефона и SD-карты появятся здесь");
    }
    private boolean hasExactTitle(Book book,String query){
        return CatalogRules.normalize(book.displayTitle()).equals(query);
    }
    private void buildLibraryRows(Map<String,List<String>> memberships,String query){
        libraryRows.clear();
        if(!inLibrary()||showCopies){
            for(Book book:shown)libraryRows.add(new LibraryRow(book));
            return;
        }
        Map<String,LibraryRow> collections=new LinkedHashMap<>();
        List<LibraryRow> ordered=new ArrayList<>();
        for(Book book:shown){
            Set<String> groups=new LinkedHashSet<>();
            if(groupShelves)
                for(Book file:rowFiles.get(book.identity))groups.addAll(memberships.getOrDefault(file.identity,Collections.emptyList()));
            if(!groups.isEmpty()){
                for(String name:groups)addCollection(collections,ordered,"group:"+name,book,name,name,null);
            }else if(groupSeries&&!book.series.isEmpty())
                addCollection(collections,ordered,"series:"+book.seriesKey(),book,book.series,null,book.seriesKey());
            else ordered.add(new LibraryRow(book));
        }
        if(query.isEmpty()){
            for(LibraryRow row:ordered)libraryRows.add(row.series!=null&&row.members.size()==1?new LibraryRow(row.book):row);
            return;
        }
        Set<String> nested=new HashSet<>();
        List<LibraryRow> results=new ArrayList<>();
        for(LibraryRow row:collections.values()){
            if(row.members.size()<2)continue;
            results.add(row);
            for(Book book:row.members)nested.add(book.identity);
        }
        for(Book book:shown)if(!nested.contains(book.identity))results.add(new LibraryRow(book));
        results.sort(Comparator.comparing(row->row.isCollection()
            ?row.members.stream().noneMatch(book->hasExactTitle(book,query)):!hasExactTitle(row.book,query)));
        for(LibraryRow row:results){
            libraryRows.add(row);
            if(row.isCollection())for(Book book:row.members)libraryRows.add(new LibraryRow(book,true));
        }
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
        int order=currentSort();
        Comparator<Book> key;
        switch(order){
            case -1:key=Comparator.comparingDouble(b->b.volume);break;
            case 0:key=Comparator.comparingLong(this::recentDate);break;
            case 2:key=Comparator.comparing(b->b.author,alphabet);break;
            case 3:key=Comparator.comparingLong(b->b.modified);break;
            default:key=Comparator.comparing(Book::displayTitle,alphabet);
        }
        shown.sort(Comparator.comparing((Book b)->missingSortValue(b,order))
            .thenComparing(descending()?key.reversed():key).thenComparing(title));
    }
    private boolean missingSortValue(Book book,int order){
        switch(order){
            case -1:return book.volume<=0;
            case 0:return recentDate(book)<=0;
            case 2:return book.author.isEmpty();
            case 3:return book.modified<=0;
            default:return false;
        }
    }
    private long recentDate(Book book){
        long date=book.recentDate();
        for(Book copy:rowFiles.get(book.identity))date=Math.max(date,copy.recentDate());
        return date;
    }
    private static boolean oneSeries(List<Book> books){
        if(books.isEmpty()||books.get(0).series.isEmpty())return false;
        String key=books.get(0).seriesKey();
        return books.stream().allMatch(book->key.equals(book.seriesKey()));
    }
    private void toggleSelection(Book book){
        List<Book> files=rowFiles.get(book.identity);
        boolean selected=isRowSelected(book);
        for(Book file:files){
            if(selected)selection.remove(file.identity);else selection.add(file.identity);
        }
        filter();
    }
    private boolean isRowSelected(Book book){
        return rowFiles.get(book.identity).stream().allMatch(file->selection.contains(file.identity));
    }
    private void chooseReadingStatus(){
        chooseReadingStatus(new LinkedHashSet<>(selection),true);
    }
    private void showBookActions(View anchor,Book book){
        PopupMenu menu=new PopupMenu(this,anchor);
        menu.getMenu().add("Статус чтения").setOnMenuItemClickListener(item->{
            Set<String> files=new LinkedHashSet<>();
            for(Book copy:rowFiles.getOrDefault(book.identity,Collections.singletonList(book)))files.add(copy.identity);
            chooseReadingStatus(files,false);
            return true;
        });
        menu.getMenu().add("Поделиться файлом").setOnMenuItemClickListener(item->{
            BookShare.openChooser(this,sourceBooks.getOrDefault(book.identity,book));
            return true;
        });
        menu.show();
    }
    private void chooseReadingStatus(Set<String> books,boolean fromSelection){
        if(books.isEmpty())return;
        new AlertDialog.Builder(this).setTitle("Статус чтения")
            .setItems(new String[]{fromSelection?"Отметить прочитанными":"Отметить прочитанной",
                "Снять отметку «Прочитано»"},(dialog,index)->{
                readingStatus.setRead(books,index==0);
                if(fromSelection)selection.clear();
                filter();
            }).setNegativeButton("Отмена",null).show();
    }
    private void showBookCopies(Book book){
        List<Book> files=rowFiles.get(book.identity);
        String[] paths=files.stream().map(LibraryActivity::displayPath).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle(book.displayTitle())
            .setItems(paths,(dialog,i)->open(files.get(i)))
            .setNeutralButton("Показывать отдельно",(dialog,w)->setShowCopies(true))
            .setNegativeButton("Закрыть",null).show();
    }
    private static String displayPath(Book book){
        String root=Environment.getExternalStorageDirectory().getAbsolutePath()+"/";
        if(book.identity.startsWith(root))return book.identity.substring(root.length());
        return book.identity.startsWith("/")?book.identity:book.name+" · "+book.subtitle();
    }
    private void setShowCopies(boolean value){
        showCopies=value;
        selection.clear();
        getPreferences(0).edit().putBoolean("show-copies",value).apply();
        filter();
    }
    private int currentSort(){return volumeOrder?volumeSort:sortOrder;}
    private boolean descending(){return volumeOrder?volumeDescending:sortDescending;}
    private static boolean defaultDescending(int order){return order==0||order==3;}
    private static String sortName(int order){return order==-1?"По номеру тома":SORT_OPTIONS[order];}
    private String sortMenuTitle(int order){
        return sortName(order)+(currentSort()==order?(descending()?" ↓":" ↑"):"");
    }
    private void chooseSort(){
        hideKeyboard();query.clearFocus();
        PopupMenu menu=new PopupMenu(this,sortButton);
        if(volumeOrder)menu.getMenu().add(1,SORT_OPTIONS.length,0,sortMenuTitle(-1)).setChecked(volumeSort==-1);
        for(int i=0;i<SORT_OPTIONS.length;i++)
            menu.getMenu().add(1,i,i+1,sortMenuTitle(i)).setChecked(currentSort()==i);
        menu.getMenu().setGroupCheckable(1,true,true);
        menu.setOnMenuItemClickListener(item->{
            int next=item.getItemId()==SORT_OPTIONS.length?-1:item.getItemId();
            boolean reverse=next==currentSort()?!descending():defaultDescending(next);
            if(volumeOrder){volumeSort=next;volumeDescending=reverse;}
            else{
                sortOrder=next;sortDescending=reverse;
                getPreferences(0).edit().putInt("sort",next).putBoolean("sort-descending",reverse).apply();
            }
            filter();list.setSelection(0);return true;
        });
        menu.show();
    }
    private boolean inLibrary(){return group==null&&seriesKey==null&&!archiveScope;}
    private void navigate(String nextGroup,String nextSeries,boolean archived,String title){
        if(inLibrary()){
            libraryQuery=query.getText().toString();libraryScroll=list.getFirstVisiblePosition();
            View first=list.getChildAt(0);libraryTop=first==null?0:first.getTop();
        }
        group=nextGroup;seriesKey=nextSeries;archiveScope=archived;volumeSort=-1;volumeDescending=false;selection.clear();
        headingTitle.setText(title);backButton.setVisibility(View.VISIBLE);
        hideKeyboard();query.clearFocus();query.setText("");list.setSelection(0);
    }
    private void leaveScope(){
        if(deleting||inLibrary())return;
        group=null;seriesKey=null;archiveScope=false;selection.clear();
        headingTitle.setText("Библиотека");backButton.setVisibility(View.GONE);
        hideKeyboard();query.clearFocus();query.setText(libraryQuery);list.setSelectionFromTop(libraryScroll,libraryTop);
    }
    private void showLibrarySettings(){
        hideKeyboard();query.clearFocus();
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20),dp(6),dp(20),dp(10));
        settingsSection(form,"Вид библиотеки");
        libraryToggle(form,"Объединять книги по сериям",groupSeries,checked->{
            groupSeries=checked;getPreferences(0).edit().putBoolean("group-series",checked).apply();filter();
        });
        libraryToggle(form,"Объединять книги в ручные группы",groupShelves,checked->{
            groupShelves=checked;getPreferences(0).edit().putBoolean("group-shelves",checked).apply();filter();
        });
        libraryToggle(form,"Показывать копии отдельно",showCopies,this::setShowCopies);
        settingsSection(form,"Файлы");
        ScrollView scroll=new ScrollView(this);scroll.addView(form);
        AlertDialog settings=new AlertDialog.Builder(this).setTitle("Настройки библиотеки").setView(scroll)
            .setPositiveButton("Готово",null).create();
        settingsAction(form,"Исключения",v->{settings.dismiss();editRules();});
        settingsAction(form,"Архив",v->{settings.dismiss();if(!archiveScope)navigate(null,null,true,"Архив");});
        settingsAction(form,"Обновить библиотеку",v->{settings.dismiss();requestScan();});
        settings.show();
        settings.getWindow().setDimAmount(.22f);
    }
    private void settingsSection(LinearLayout form,String name){
        TextView heading=label(name,13,GREEN);heading.setTypeface(null,Typeface.BOLD);
        heading.setPadding(0,dp(12),0,dp(4));form.addView(heading);
    }
    private void libraryToggle(LinearLayout form,String title,boolean checked,java.util.function.Consumer<Boolean> change){
        Switch toggle=new Switch(this);toggle.setText(title);toggle.setTextColor(INK);toggle.setMinHeight(dp(48));
        toggle.setPadding(0,0,dp(3),0);toggle.setSwitchPadding(dp(10));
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
    private void archiveSelection(){
        if(archiveScope)shelves.archive.removeAll(selection);else shelves.archive.addAll(selection);
        shelves.save();selection.clear();filter();
    }
    private void chooseGroup(){
        List<String> groups=new ArrayList<>(shelves.groups.keySet());
        List<String> options=new ArrayList<>();options.add("Новая группа…");options.addAll(groups);
        String current=group;
        if(current!=null)options.add("Убрать из группы «"+current+"»");
        new AlertDialog.Builder(this).setTitle("Группы")
            .setItems(options.toArray(new String[0]),(dialog,i)->{
                if(i==0){newGroup();return;}
                if(i<=groups.size())shelves.addTo(groups.get(i-1),selection);
                else if(current!=null)shelves.removeFrom(current,selection);
                selection.clear();filter();
            }).setNegativeButton("Отмена",null).show();
    }
    private void newGroup(){
        EditText name=dialogInput("Название группы");
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(45)});
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Новая группа").setView(name)
            .setNegativeButton("Отмена",null).setPositiveButton("Сохранить",(d,w)->{
                shelves.addTo(name.getText().toString().trim(),selection);
                selection.clear();filter();
            }).create();
        dialog.show();
        validateInput(name,dialog,text->!text.trim().isEmpty());
    }
    private EditText dialogInput(String hint){
        EditText input=new EditText(this);input.setSingleLine();input.setHint(hint);input.setPadding(dp(20),0,dp(20),0);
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
        for(Book book:shown)if(isRowSelected(book))books.add(book);
        if(books.isEmpty())return;
        if(books.size()==1){editBook(books.get(0));return;}
        List<String> titles=new ArrayList<>();
        titles.add("Серия для всех выбранных…");
        for(Book book:books)titles.add(book.displayTitle());
        new AlertDialog.Builder(this).setTitle("Книга для редактирования")
            .setItems(titles.toArray(new String[0]),(dialog,i)->{
                if(i==0)editSeries(books);
                else editBook(books.get(i-1));
            }).setNegativeButton("Отмена",null).show();
    }
    private void editSeries(List<Book> books){
        Set<String> identities=new LinkedHashSet<>(selection);
        Book first=books.get(0);
        boolean same=books.stream().allMatch(book->book.seriesKey().equals(first.seriesKey()));
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(22),dp(8),dp(22),dp(10));
        AutoCompleteTextView field=seriesField(form,same?first.series:"",same?first.seriesKey():"");
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Серия для выбранных книг")
            .setView(form).setNegativeButton("Отмена",null)
            .setNeutralButton("Убрать серию",(d,w)->saveSeries(identities,"",""))
            .setPositiveButton("Сохранить",(d,w)->{
                String series=field.getText().toString().trim(),key=selectedSeries(field,series);
                saveSeries(identities,series,key.isEmpty()?Book.seriesKey(series,first.author):key);
            }).create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.show();
        validateInput(field,dialog,text->!text.trim().isEmpty());
    }
    private void saveSeries(Set<String> identities,String series,String key){
        bookEdits.saveSeries(identities,series,key);
        selection.clear();filter();
    }
    private void editBook(Book book){
        List<String> identities=new ArrayList<>();
        for(Book copy:rowFiles.get(book.identity))if(selection.contains(copy.identity))identities.add(copy.identity);
        if(identities.isEmpty())return;
        LinearLayout form=new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(22),dp(8),dp(22),dp(8));
        EditText title=bookField(form,"Название",book.displayTitle());
        EditText author=bookField(form,"Автор",book.author);
        AutoCompleteTextView series=seriesField(form,book.series,book.seriesKeyOverride);
        EditText volume=bookField(form,"Номер тома",book.volume>0?Double.toString(book.volume):"");
        volume.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        form.addView(label("Чтобы книга показывалась вне автосерии, оставьте поле «Серия» пустым.",13,MUTED));
        ScrollView scroll=new ScrollView(this);
        scroll.addView(form);
        AlertDialog.Builder editor=new AlertDialog.Builder(this).setTitle("Редактировать книгу").setView(scroll)
            .setNegativeButton("Отмена",null).setPositiveButton("Сохранить",null);
        if(bookEdits.hasAny(identities))editor.setNeutralButton("Из файла",(dialog,which)->{
            bookEdits.remove(identities);
            selection.clear();filter();
        });
        AlertDialog dialog=editor.create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view->{
            String name=title.getText().toString().trim(),seriesName=series.getText().toString().trim();
            if(name.isEmpty()){title.setError("Введите название");return;}
            String number=volume.getText().toString().trim().replace(',','.');
            double value=0;
            if(!seriesName.isEmpty()&&!number.isEmpty()){
                try{value=Double.parseDouble(number);}
                catch(NumberFormatException e){volume.setError("Введите номер тома");return;}
                if(!Double.isFinite(value)||value<0){volume.setError("Введите номер тома");return;}
            }
            bookEdits.save(identities,name,author.getText().toString().trim(),seriesName,value,selectedSeries(series,seriesName));
            selection.clear();filter();dialog.dismiss();
        });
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
        String label(boolean ambiguous){return ambiguous?name+" · "+(author.isEmpty()?"Без автора":author):name;}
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
            if(book.series.isEmpty()||!rules.allows(book))continue;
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
                item.setText(series.label(names.get(CatalogRules.normalize(series.name))>1));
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
        configureBookField(field,"Серия",value);
        if(!key.isEmpty())field.setTag(new SeriesSuggestion(value,key,""));
        field.setHint("Название серии");
        field.setAdapter(suggestions);
        field.setOnClickListener(view->field.showOnTap());
        field.setOnTouchListener((view,event)->{
            if(event.getActionMasked()==MotionEvent.ACTION_DOWN)field.showOnTap();
            return false;
        });
        field.setOnItemClickListener((parent,view,index,id)->field.setTag(suggestions.getItem(index)));
        addFieldLabel(form,"Серия");
        form.addView(field,new LinearLayout.LayoutParams(-1,dp(42)));
        return field;
    }
    private void confirmDelete(){
        List<Book> items=new ArrayList<>();
        boolean grouped=false;
        for(Book row:shown){
            List<Book> files=rowFiles.get(row.identity);
            if(files.size()>1&&isRowSelected(row))grouped=true;
            for(Book file:files)if(selection.contains(file.identity))items.add(file);
        }
        if(items.isEmpty()||deleting||scanning)return;
        String copies=grouped?" В выбор входят все копии выделенных книг.":"";
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Удалить с устройства")
            .setMessage("Выбрано файлов: "+items.size()+"."+copies+" Файлы будут безвозвратно удалены с устройства.")
            .setNegativeButton("Отмена",null).setPositiveButton("Удалить",(d,w)->deleteBooks(items)).create();
        dialog.show();
        if(getPreferences(0).getInt("confirmed-deletes",0)<GUIDED_DELETES)delayDeleteConfirmation(dialog);
    }
    private void delayDeleteConfirmation(AlertDialog dialog){
        Button confirm=dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        confirm.setEnabled(false);
        confirm.setText("Удалить (3)");
        CountDownTimer timer=new CountDownTimer(3000,250){
            @Override public void onTick(long remaining){confirm.setText("Удалить ("+((remaining+999)/1000)+")");}
            @Override public void onFinish(){confirm.setText("Удалить");confirm.setEnabled(true);}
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
                shelves.forget(removed);selection.clear();deleting=false;
                filter();
                String message="Удалено файлов: "+removed.size();
                if(!failed.isEmpty())message+=". Не удалось удалить: "+failed.size();
                if(!indexSaved)message+=". Индекс обновится при следующем сканировании.";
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
    private void editRules() {
        LinearLayout form=new LinearLayout(this);form.setOrientation(1);form.setPadding(dp(20),dp(8),dp(20),dp(8));
        EditText extensions=rulesField(form,"Расширения через пробел или запятую",rules.extensions);
        EditText folders=rulesField(form,"Папки: одно имя или путь на строку",rules.folders);
        ScrollView scroll=new ScrollView(this);scroll.addView(form);
        new AlertDialog.Builder(this).setTitle("Чёрный список").setView(scroll)
            .setPositiveButton("Сохранить",(d,w)->applyRules(new CatalogRules(extensions.getText().toString(),folders.getText().toString())))
            .setNeutralButton("По умолчанию",(d,w)->applyRules(new CatalogRules(CatalogRules.DEFAULT_EXTENSIONS,CatalogRules.DEFAULT_FOLDERS)))
            .setNegativeButton("Отмена",null).show();
    }
    private EditText rulesField(LinearLayout form,String caption,String value) {
        TextView title=label(caption,13,MUTED);title.setPadding(0,dp(10),0,0);form.addView(title);
        EditText field=new EditText(this);field.setText(value);field.setTextSize(16);field.setMinLines(2);field.setMaxLines(5);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        form.addView(field,-1,-2);
        return field;
    }
    private void applyRules(CatalogRules updated) {
        rules=updated;rules.save(this);filter();
        if(hasAccess())scan(false);
    }
    private void pickFile() {
        ++openRequest;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION),PICK);
    }
    private boolean hasAccess() {
        return Build.VERSION.SDK_INT>=30?Environment.isExternalStorageManager():
            checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED;
    }
    private void requestScan() {
        if(deleting)return;
        if(hasAccess()){scan(false);return;}
        if(Build.VERSION.SDK_INT<30){requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE},ACCESS);return;}
        new AlertDialog.Builder(this).setTitle("Поиск во всех папках")
            .setMessage("Разрешите доступ ко всем файлам в настройках Android. Readex прочитает названия книг во внутренней памяти и на SD-карте.")
            .setPositiveButton("Открыть настройки",(d,w)->{
                try {startActivityForResult(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,Uri.parse("package:"+getPackageName())),ACCESS);}
                catch(ActivityNotFoundException e){startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),ACCESS);}
            }).setNegativeButton("Отмена",null).show();
    }
    private void schedulePassiveScan(long delay){
        if(!resumed||!catalogReady||!hasAccess())return;
        main.removeCallbacks(passiveScan);
        main.postDelayed(passiveScan,delay);
    }
    private void runPassiveScan(){
        if(!resumed||!hasAccess())return;
        if(scanning||deleting||!selection.isEmpty()){schedulePassiveScan(5000);return;}
        scan(true);
    }
    @Override protected void onResume(){
        super.onResume();
        resumed=true;
        readingStatus.listen(readingStatusChanged);
        if(adapter!=null)adapter.notifyDataSetChanged();
        if(hasAccess()){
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
            schedulePassiveScan(1500);
        }
    }
    @Override protected void onPause(){
        resumed=false;
        readingStatus.unlisten(readingStatusChanged);
        main.removeCallbacks(passiveScan);
        if(downloadsObserver!=null){downloadsObserver.stopWatching();downloadsObserver=null;}
        super.onPause();
    }
    private void scan(boolean passive) {
        if(!catalogReady||scanning||deleting){
            if(!passive)rescanRequested=true;
            return;
        }
        main.removeCallbacks(passiveScan);
        scanning=true;scanProgress=!passive;downloadsChanged=false;
        if(!passive){error="";filter();}
        CatalogRules activeRules=rules;
        List<Book> previous=catalog;
        boolean wasIndexed=indexed;
        boolean refreshMetadata=getPreferences(0).getInt("catalog-revision",0)<CATALOG_REVISION;
        worker.execute(()->{
            try {
                List<Book> books=BookIndex.scan(this,activeRules,previous,wasIndexed,refreshMetadata,passive);
                boolean changed=!wasIndexed||!books.equals(previous)||refreshMetadata;
                if(changed)BookIndex.save(this,books);
                runOnUiThread(()->{
                    if(isDestroyed())return;
                    catalog=books;indexed=true;
                    if(changed){
                        if(opened.values().removeIf(b->b.identity.startsWith("/")&&!new File(b.identity).isFile()))saveOpened();
                        getPreferences(0).edit().putBoolean("indexed",true).putInt("catalog-revision",CATALOG_REVISION).apply();
                    }
                    finishScan("",changed);
                });
            } catch(Exception e){runOnUiThread(()->finishScan(passive?"":"Не удалось просканировать память",false));}
        });
    }
    private void finishScan(String message,boolean changed){
        if(isDestroyed())return;
        scanning=false;
        if(scanProgress||changed){scanProgress=false;error=message;filter();}
        if(rescanRequested){rescanRequested=false;scan(false);}
        else schedulePassiveScan(downloadsChanged?1500:PASSIVE_SCAN_INTERVAL);
    }
    @Override public void onRequestPermissionsResult(int code,String[] p,int[] result){super.onRequestPermissionsResult(code,p,result);if(code==ACCESS && hasAccess()) scan(false);}
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==ACCESS && hasAccess()) scan(false);
        if(code==PICK && result==RESULT_OK && data!=null) accept(data);
        if(code==READ_BOOK&&result==ReaderActivity.NEXT_VOLUME_RESULT&&data!=null){
            String identity=data.getStringExtra(ReaderActivity.NEXT_VOLUME_ID);
            if(catalogReady)openNextVolume(identity);
            else pendingNextVolume=identity;
        }
    }
    private void openNextVolume(String identity){
        Book next=sourceBooks.get(identity);
        if(next!=null&&(next.isDocument()||new File(next.location).isFile()))open(next,true,true);
        else Toast.makeText(this,"Следующий том недоступен",Toast.LENGTH_SHORT).show();
    }
    private void accept(Intent data) {
        Uri uri=data.getData(); if(uri==null||!"content".equals(uri.getScheme()))return;
        Book book=Book.selected(this,uri);
        if(!Book.FORMATS.contains(Book.extension(book.name))){Toast.makeText(this,"Этот формат пока не поддерживается",Toast.LENGTH_LONG).show();return;}
        boolean persisted=false;
        int permissions=Intent.FLAG_GRANT_READ_URI_PERMISSION|(data.getFlags()&Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try {getContentResolver().takePersistableUriPermission(uri,permissions);persisted=true;}catch(SecurityException ignored){}
        boolean remember=persisted;
        Book existing=sourceBooks.get(book.identity);
        long added=existing==null?System.currentTimeMillis():existing.recentDate();
        int request=++openRequest;
        CatalogRules activeRules=rules;
        worker.execute(()->{
            Book enriched=BookMetadata.read(this,book,activeRules).withAddedAt(added);
            runOnUiThread(()->{if(!isDestroyed()&&!isFinishing()&&request==openRequest)open(enriched,remember);});
        });
    }
    private void restoreReadingSession(Set<String> readableUris){
        Book recent=opened.isEmpty()?null:opened.values().iterator().next();
        Book previous=readingSession.resumeFrom(recent);
        if(previous==null)return;
        int request=++openRequest;
        worker.execute(()->{
            boolean readable=false;
            if(previous.isDocument()){
                if(readableUris.contains(previous.location)){
                    try(java.io.InputStream stream=BookMetadata.open(this,previous)){readable=true;}
                    catch(java.io.IOException|SecurityException ignored){}
                }
            }else{
                java.io.File file=new java.io.File(previous.location);
                readable=file.isFile()&&file.canRead();
            }
            boolean available=readable;
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing()||request!=openRequest)return;
                if(available)open(previous,true,true);
                else readingSession.leave(previous.location);
            });
        });
    }
    private void open(Book b) {open(sourceBooks.getOrDefault(b.identity,b),true);}
    private void open(Book b,boolean remember) {open(b,remember,false);}
    private void open(Book source,boolean remember,boolean resume) {
        ++openRequest;
        readingSession.enter(remember?source:null);
        if(remember){
            LinkedHashMap<String,Book> prior=new LinkedHashMap<>(opened);prior.remove(source.identity);
            opened.clear();opened.put(source.identity,source);opened.putAll(prior);
            saveOpened();filter();
        }
        Book b=bookEdits.apply(source);
        Intent reader=new Intent(this,ReaderActivity.class).putExtra("name",b.name)
            .putExtra("location",b.location).putExtra("title",b.displayTitle()).putExtra("author",b.author)
            .putExtra("metadataEdited",bookEdits.hasDisplayEdits(b.identity))
            .putExtra("modified",b.modified).putExtra("size",b.size)
            .putExtra("resume",resume);
        Book next=nextVolume(b);
        if(next!=null)reader.putExtra(ReaderActivity.NEXT_VOLUME_ID,next.identity)
            .putExtra(ReaderActivity.NEXT_VOLUME_TITLE,next.displayTitle());
        startActivityForResult(reader,READ_BOOK);
    }
    private Book nextVolume(Book current){
        if(current.series.isEmpty()||current.volume<=0)return null;
        String series=current.seriesKey();
        Book next=null;
        for(Book source:sourceBooks.values()){
            Book candidate=bookEdits.apply(source);
            if(candidate.volume<=current.volume||next!=null&&candidate.volume>=next.volume)continue;
            if(series.equals(candidate.seriesKey())&&rules.allows(candidate)&&!shelves.archive.contains(candidate.identity)
                    &&(candidate.isDocument()||new File(candidate.location).isFile()))
                next=candidate;
        }
        return next;
    }
    private void saveOpened(){
        JSONArray a=new JSONArray();for(Book item:opened.values())a.put(item.json());
        getPreferences(0).edit().putString("opened",a.toString()).apply();
    }
    private void leaveLibrary(){
        if(!selection.isEmpty()&&!deleting){selection.clear();filter();}
        else if(!inLibrary())leaveScope();
        else if(!deleting)finish();
    }
    @Override public void onBackPressed(){leaveLibrary();}
    @Override protected void onDestroy(){worker.shutdownNow();covers.close();super.onDestroy();}
    private static class LibraryRow{
        final Book book;
        final String title,group,series;
        final boolean nested;
        final List<Book> members;
        LibraryRow(Book book){this(book,false);}
        LibraryRow(Book book,boolean nested){
            this.book=book;this.title=book.displayTitle();group=null;series=null;this.nested=nested;
            members=Collections.emptyList();
        }
        LibraryRow(Book book,String title,String group,String series){
            this.book=book;this.title=title;this.group=group;this.series=series;
            nested=false;members=new ArrayList<>();
        }
        boolean isCollection(){return group!=null||series!=null;}
    }
    private class BookAdapter extends BaseAdapter {
        public int getCount(){return libraryRows.size();}
        public Object getItem(int i){return libraryRows.get(i);}
        public long getItemId(int i){return i;}
        public View getView(int i,View recycled,ViewGroup parent){
            BookRow row=recycled==null?new BookRow():(BookRow)recycled;
            row.bind(libraryRows.get(i));
            return row;
        }
    }
    private class BookRow extends LinearLayout {
        private final TextView title, subtitle, details;
        private final ImageView cover;
        private final Button copies,bookActions;
        private final TextView chevron;
        private final LinearLayout progressRow;
        private final ProgressBar bookProgress;
        private final TextView percent;
        BookRow(){
            super(LibraryActivity.this);
            setPadding(dp(2),dp(10),dp(2),dp(10));setGravity(Gravity.CENTER_VERTICAL);
            FrameLayout thumb=new FrameLayout(LibraryActivity.this);
            thumb.setBackground(shape(0xffe1e8ee,5));thumb.setClipToOutline(true);
            addView(thumb,new LayoutParams(dp(43),dp(60)));
            ImageView placeholder=new ImageView(LibraryActivity.this);
            placeholder.setImageResource(android.R.drawable.ic_menu_agenda);
            placeholder.setColorFilter(MUTED);placeholder.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            placeholder.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            placeholder.setPadding(dp(10),dp(14),dp(10),dp(14));
            thumb.addView(placeholder,-1,-1);
            cover=new ImageView(LibraryActivity.this);cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
            cover.setBackgroundColor(0xffe1e8ee);
            thumb.addView(cover,-1,-1);

            LinearLayout info=new LinearLayout(LibraryActivity.this);info.setOrientation(1);info.setPadding(dp(12),0,0,0);
            addView(info,new LayoutParams(0,-2,1));
            title=label("",16,INK);title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
            title.setMaxLines(2);title.setEllipsize(android.text.TextUtils.TruncateAt.END);info.addView(title);
            subtitle=label("",13,MUTED);subtitle.setSingleLine();subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);info.addView(subtitle);
            details=label("",11,MUTED);details.setPadding(0,dp(2),0,0);info.addView(details);
            details.setSingleLine();details.setEllipsize(TextUtils.TruncateAt.END);
            progressRow=new LinearLayout(LibraryActivity.this);progressRow.setGravity(Gravity.CENTER_VERTICAL);
            progressRow.setPadding(0,dp(3),0,0);
            bookProgress=new ProgressBar(LibraryActivity.this,null,android.R.attr.progressBarStyleHorizontal);
            bookProgress.setMax(100);
            bookProgress.setProgressTintList(ColorStateList.valueOf(GREEN));
            bookProgress.setProgressBackgroundTintList(ColorStateList.valueOf(0xffd9e4ec));
            progressRow.addView(bookProgress,new LayoutParams(0,dp(3),1));
            percent=label("",11,GREEN);percent.setPadding(dp(7),0,0,0);
            progressRow.addView(percent);
            info.addView(progressRow,new LayoutParams(-1,-2));
            copies=button("",false,null);
            copies.setFocusable(false);copies.setTextSize(12);copies.setMinWidth(0);
            addView(copies,new LayoutParams(-2,dp(44)));
            bookActions=button("⋮",false,null);
            bookActions.setFocusable(false);
            bookActions.setTextSize(22);bookActions.setMinWidth(0);bookActions.setPadding(0,0,0,0);
            bookActions.setTooltipText("Действия с книгой");
            bookActions.setBackground(buttonBackground(Color.TRANSPARENT,0xffe0f0fb,12));
            addView(bookActions,new LayoutParams(dp(44),dp(48)));
            chevron=label("›",29,GREEN);chevron.setGravity(Gravity.CENTER);
            chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(chevron,new LayoutParams(dp(32),-2));
        }
        void bind(LibraryRow row){
            Book book=row.book;
            setPadding(dp(row.nested?22:2),dp(row.nested?7:10),dp(2),dp(row.nested?7:10));
            chevron.setVisibility(row.isCollection()?View.VISIBLE:View.GONE);
            boolean showActions=!row.isCollection()&&selection.isEmpty()&&!deleting;
            bookActions.setVisibility(showActions?View.VISIBLE:View.GONE);
            if(row.isCollection()){
                progressRow.setVisibility(View.GONE);
                setActivated(false);setBackgroundColor(0xffedf2f5);copies.setVisibility(View.GONE);
                title.setText(row.title);
                subtitle.setText(row.group!=null?"Группа":book.author.isEmpty()?"Серия":"Серия · "+book.author);
                details.setText((row.group!=null?"Книг · ":"Томов · ")+row.members.size());
                cover.setContentDescription("Обложка: "+row.title);covers.bind(cover,book,rules);
                return;
            }
            boolean selected=isRowSelected(book);
            setActivated(selected);
            setBackgroundColor(selected?0xffdcebf4:0x00000000);
            title.setText(book.displayTitle());
            subtitle.setText(book.author.isEmpty()?book.subtitle():book.author);
            String volume=volumeOrder&&book.volume>0?"Том "+java.text.NumberFormat.getInstance().format(book.volume)+" · ":"";
            details.setText(showCopies?book.type()+" · "+displayPath(book):volume+book.type());
            int count=rowFiles.get(book.identity).size();
            bindProgress(rowFiles.get(book.identity));
            if(showActions){
                bookActions.setContentDescription("Действия с книгой: "+book.displayTitle());
                bookActions.setOnClickListener(v->showBookActions(v,book));
            }
            copies.setVisibility(count>1?View.VISIBLE:View.GONE);
            copies.setEnabled(selection.isEmpty()&&!deleting);
            if(count>1){
                copies.setText("Копии · "+count);
                copies.setOnClickListener(v->showBookCopies(book));
            }
            cover.setContentDescription("Обложка: "+book.displayTitle());
            covers.bind(cover,book,rules);
        }
        private void bindProgress(List<Book> files){
            int progress=-1;
            boolean read=false;
            for(Book file:files){
                read|=readingStatus.isRead(file.identity);
                progress=Math.max(progress,readingStatus.progress(file.identity));
            }
            progressRow.setVisibility(read||progress>=0?View.VISIBLE:View.GONE);
            bookProgress.setVisibility(read?View.GONE:View.VISIBLE);
            bookProgress.setProgress(Math.max(0,progress));
            percent.setText(read?"Прочитано":progress+"%");
            percent.setPadding(read?0:dp(7),0,0,0);
        }
    }
}
