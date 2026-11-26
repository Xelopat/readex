package ru.readex.reader;

import android.Manifest;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.provider.DocumentsContract;
import android.text.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;
import java.text.Collator;

public class LibraryActivity extends Surface {
    private static final int PICK=20, ACCESS=21;
    private static final int CATALOG_REVISION=5;
    private static final int COPIES_OPTION=-1;
    private static final int GUIDED_DELETES=3;
    private static final String[] SORT_OPTIONS={"Недавние","По названию","По автору","По дате файла"};
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private List<Book> catalog=new ArrayList<>(), shown=new ArrayList<>();
    private final List<LibraryRow> libraryRows=new ArrayList<>();
    private final Map<String,List<Book>> rowFiles=new HashMap<>();
    private final Map<String,Book> sourceBooks=new HashMap<>();
    private final LinkedHashMap<String,Book> opened=new LinkedHashMap<>();
    private EditText query;
    private TextView headingTitle,status,empty;
    private Button scan, exclusions, sort, shelvesButton, archiveButton, backLibrary;
    private ListView list;
    private LinearLayout selectionBar;
    private int sortOrder;
    private CatalogRules rules;
    private BookAdapter adapter;
    private CoverLoader covers;
    private LibraryShelves shelves;
    private BookEdits bookEdits;
    private ReadingSession readingSession;
    private int openRequest;
    private final Set<String> selection=new LinkedHashSet<>();
    private String group,seriesKey;
    private String libraryQuery="";
    private int libraryScroll;
    private boolean archiveScope, deleting, showCopies, volumeOrder;
    private boolean scanning, indexed;
    private String error="";

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::leaveLibrary);
        covers=new CoverLoader(this);
        shelves=new LibraryShelves(this);
        bookEdits=new BookEdits(this);
        readingSession=new ReadingSession(this);
        rules=CatalogRules.load(this);
        sortOrder=Math.max(0,Math.min(SORT_OPTIONS.length-1,getPreferences(0).getInt("sort",0)));
        showCopies=getPreferences(0).getBoolean("show-copies",false);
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
        backLibrary=button("‹",false,v->leaveScope());backLibrary.setContentDescription("К библиотеке");
        backLibrary.setTextSize(24);backLibrary.setMinWidth(0);backLibrary.setVisibility(View.GONE);
        LinearLayout.LayoutParams backBox=new LinearLayout.LayoutParams(dp(43),dp(45));backBox.rightMargin=dp(8);
        heading.addView(backLibrary,backBox);
        headingTitle=label("Библиотека",26,INK);headingTitle.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        headingTitle.setSingleLine();headingTitle.setEllipsize(TextUtils.TruncateAt.END);
        heading.addView(headingTitle,new LinearLayout.LayoutParams(0,-2,1));
        exclusions=button("Исключения",false,v->editRules());
        exclusions.setContentDescription("Чёрный список");
        heading.addView(exclusions);page.addView(heading);
        query=new EditText(this); query.setSingleLine(true); query.setTextSize(15); query.setHint("Название, автор или файл");
        query.setTextColor(INK); query.setHintTextColor(MUTED); query.setBackground(shape(0xffe9eef1,12));
        query.setPadding(dp(14),0,dp(8),0); page.addView(query,-1,dp(50));
        LinearLayout actions=new LinearLayout(this); actions.setPadding(0,dp(12),0,dp(7)); page.addView(actions);
        scan=button("Найти книги",true,v->requestScan()); actions.addView(scan);
        Button pick=button("Открыть файл",false,v->pickFile()); LinearLayout.LayoutParams gap=new LinearLayout.LayoutParams(-2,-2);gap.leftMargin=dp(8);actions.addView(pick,gap);
        shelvesButton=button("Разделы",false,v->chooseShelf());
        shelvesButton.setMaxWidth(dp(112));shelvesButton.setSingleLine();
        LinearLayout.LayoutParams shelfGap=new LinearLayout.LayoutParams(-2,-2);shelfGap.leftMargin=dp(8);
        actions.addView(shelvesButton,shelfGap);
        LinearLayout summary=new LinearLayout(this);summary.setGravity(Gravity.CENTER_VERTICAL);
        status=label("",13,MUTED);summary.addView(status,new LinearLayout.LayoutParams(0,-2,1));
        sort=button(SORT_OPTIONS[sortOrder]+" ▾",false,v->chooseSort());
        sort.setContentDescription("Сортировка: "+SORT_OPTIONS[sortOrder]);
        summary.addView(sort);page.addView(summary);
        list=new ListView(this); list.setDivider(new android.graphics.drawable.ColorDrawable(0xffdfe4e8));list.setDividerHeight(1);
        page.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        empty=label("",18,MUTED); empty.setGravity(Gravity.CENTER);page.addView(empty,new LinearLayout.LayoutParams(-1,0,1));
        list.setEmptyView(empty); adapter=new BookAdapter();list.setAdapter(adapter);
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
            public void onTextChanged(CharSequence s,int a,int before,int count){filter();}
        });
        page.setFocusableInTouchMode(true); page.requestFocus(); filter();
        worker.execute(()->{
            List<Book> books=BookIndex.load(this);
            boolean granted=hasAccess();
            boolean missing=granted&&books.removeIf(book->!book.isDocument()&&!new java.io.File(book.location).isFile());
            runOnUiThread(()->{
                if(isDestroyed())return;
                catalog=books;filter();
                if(indexed&&granted&&(missing||getPreferences(0).getInt("catalog-revision",0)<CATALOG_REVISION))scan();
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
    private Button button(String text,boolean primary,View.OnClickListener listener){
        Button b=new Button(this);b.setText(text);b.setAllCaps(false);b.setTextColor(primary?0xffffffff:GREEN);
        b.setBackground(shape(primary?GREEN:0xffe8edf0,6));b.setPadding(dp(12),0,dp(12),0);b.setOnClickListener(listener);return b;
    }
    private Button addSelectionButton(String title,Runnable action){
        Button control=button(title,false,v->action.run());
        control.setTextSize(12);control.setPadding(dp(3),0,dp(3),0);control.setMinWidth(0);
        LinearLayout.LayoutParams box=new LinearLayout.LayoutParams(0,-2,1);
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
            if(seriesKey!=null&&(!seriesKey.equals(b.seriesKey())||memberships.containsKey(b.identity)))continue;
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
        sort.setVisibility(volumeOrder?View.GONE:View.VISIBLE);
        sortShown();
        buildLibraryRows(memberships);
        selection.retainAll(visible);
        selectionBar.setVisibility(selection.isEmpty()?View.GONE:View.VISIBLE);
        archiveButton.setText(archiveScope?"Вернуть":"В архив");
        for(int i=0;i<selectionBar.getChildCount();i++)selectionBar.getChildAt(i).setEnabled(!deleting&&!scanning);
        adapter.notifyDataSetChanged();
        status.setText(deleting?"Удаляем выбранные книги…":scanning?"Поиск в памяти устройства…":!selection.isEmpty()?"Выбрано файлов · "+selection.size():!error.isEmpty()?error:
            all.isEmpty()&&!indexed?"Книги на устройстве":q.isEmpty()?(showCopies?"Файлов · ":"Книг · ")+shown.size():"Найдено · "+libraryRows.size());
        empty.setText(scanning?"Ищем книги…":!q.isEmpty()?"Совпадений нет":archiveScope?"Архив пуст":group!=null?"В группе пока нет книг":
            indexed?"Подходящих книг пока нет":"Нажмите «Найти книги», чтобы собрать библиотеку с телефона и SD-карты.");
    }
    private void buildLibraryRows(Map<String,List<String>> memberships){
        libraryRows.clear();
        if(!inLibrary()||showCopies){
            for(Book book:shown)libraryRows.add(new LibraryRow(book));
            return;
        }
        Map<String,LibraryRow> collections=new LinkedHashMap<>();
        for(Book book:shown){
            Set<String> groups=new LinkedHashSet<>();
            for(Book file:rowFiles.get(book.identity))groups.addAll(memberships.getOrDefault(file.identity,Collections.emptyList()));
            if(!groups.isEmpty()){
                for(String name:groups)addCollection(collections,"group:"+name,book,name,name,null);
            }else if(!book.series.isEmpty())addCollection(collections,"series:"+book.seriesKey(),book,book.series,null,book.seriesKey());
            else libraryRows.add(new LibraryRow(book));
        }
        libraryRows.replaceAll(row->row.series!=null&&row.count==1?new LibraryRow(row.book):row);
    }
    private void addCollection(Map<String,LibraryRow> collections,String key,Book book,String title,String group,String series){
        LibraryRow row=collections.get(key);
        if(row==null){
            row=new LibraryRow(book,title,group,series);
            collections.put(key,row);libraryRows.add(row);
        }
        row.count++;
    }
    private void sortShown() {
        Collator alphabet=Collator.getInstance();
        alphabet.setStrength(Collator.SECONDARY);
        Comparator<Book> title=Comparator.comparing(Book::displayTitle,alphabet).thenComparing(b->b.location);
        if(volumeOrder){
            shown.sort(Comparator.comparingDouble((Book b)->b.volume>0?b.volume:Double.MAX_VALUE).thenComparing(title));
            return;
        }
        if(sortOrder==1)shown.sort(title);
        if(sortOrder==2)shown.sort(Comparator.comparing((Book b)->b.author.isEmpty())
            .thenComparing(b->b.author,alphabet).thenComparing(title));
        if(sortOrder==3)shown.sort(Comparator.comparingLong((Book b)->b.modified).reversed().thenComparing(title));
    }
    private static boolean oneSeries(List<Book> books){
        if(books.isEmpty()||books.get(0).series.isEmpty())return false;
        String key=books.get(0).seriesKey();
        return books.stream().allMatch(book->key.equals(book.seriesKey()));
    }
    private void chooseSort() {
        PopupMenu menu=new PopupMenu(this,sort);
        for(int i=0;i<SORT_OPTIONS.length;i++)menu.getMenu().add(1,i,i,SORT_OPTIONS[i]).setChecked(i==sortOrder);
        menu.getMenu().setGroupCheckable(1,true,true);
        menu.setOnMenuItemClickListener(item->{
            sortOrder=item.getItemId();
            getPreferences(0).edit().putInt("sort",sortOrder).apply();
            sort.setText(SORT_OPTIONS[sortOrder]+" ▾");
            sort.setContentDescription("Сортировка: "+SORT_OPTIONS[sortOrder]);
            filter();
            return true;
        });
        menu.show();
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
    private void chooseShelf(){
        if(deleting)return;
        PopupMenu menu=new PopupMenu(this,shelvesButton);
        List<String> groups=new ArrayList<>(shelves.groups.keySet());
        menu.getMenu().add(0,0,0,"Все книги");
        menu.getMenu().add(0,1,1,"Архив");
        for(int i=0;i<groups.size();i++)menu.getMenu().add(0,i+2,i+2,groups.get(i));
        menu.getMenu().add(1,COPIES_OPTION,groups.size()+2,"Показывать копии отдельно")
            .setCheckable(true).setChecked(showCopies);
        menu.setOnMenuItemClickListener(item->{
            int id=item.getItemId();
            if(id==COPIES_OPTION){setShowCopies(!showCopies);return true;}
            if(id==0)leaveScope();
            else navigate(id>=2?groups.get(id-2):null,null,id==1,item.getTitle().toString());
            return true;
        });
        menu.show();
    }
    private boolean inLibrary(){return group==null&&seriesKey==null&&!archiveScope;}
    private void navigate(String nextGroup,String nextSeries,boolean archived,String title){
        if(inLibrary()){libraryQuery=query.getText().toString();libraryScroll=list.getFirstVisiblePosition();}
        group=nextGroup;seriesKey=nextSeries;archiveScope=archived;selection.clear();
        headingTitle.setText(title);backLibrary.setVisibility(View.VISIBLE);
        shelvesButton.setContentDescription("Разделы: "+title);
        query.clearFocus();query.setText("");list.setSelection(0);
    }
    private void leaveScope(){
        if(deleting||inLibrary())return;
        group=null;seriesKey=null;archiveScope=false;selection.clear();
        headingTitle.setText("Библиотека");backLibrary.setVisibility(View.GONE);
        shelvesButton.setContentDescription("Разделы: Все книги");
        query.clearFocus();query.setText(libraryQuery);list.setSelection(libraryScroll);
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
        action.setEnabled(false);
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
        String[] titles=books.stream().map(Book::displayTitle).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("Книга для редактирования")
            .setItems(titles,(dialog,i)->editBook(books.get(i))).setNegativeButton("Отмена",null).show();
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
        EditText series=bookField(form,"Серия",book.series);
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
            bookEdits.save(identities,name,author.getText().toString().trim(),seriesName,value);
            selection.clear();filter();dialog.dismiss();
        });
    }
    private EditText bookField(LinearLayout form,String title,String value){
        TextView caption=label(title,13,MUTED);
        caption.setPadding(0,dp(5),0,0);
        form.addView(caption);
        EditText field=dialogInput(title);
        field.setPadding(dp(2),0,dp(2),0);
        field.setText(value);
        field.setContentDescription(title);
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
        deleting=true;scan.setEnabled(false);exclusions.setEnabled(false);filter();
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
            }
            indexedBooks.removeIf(b->removed.contains(b.identity));
            boolean saved=true;
            try{BookIndex.save(this,indexedBooks);}catch(java.io.IOException e){saved=false;}
            boolean indexSaved=saved;
            runOnUiThread(()->{
                if(isDestroyed())return;
                catalog=indexedBooks;opened.keySet().removeAll(removed);saveOpened();
                shelves.forget(removed);selection.clear();deleting=false;
                scan.setEnabled(true);exclusions.setEnabled(true);filter();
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
        if(hasAccess())scan();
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
        if(hasAccess()){scan();return;}
        if(Build.VERSION.SDK_INT<30){requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE},ACCESS);return;}
        new AlertDialog.Builder(this).setTitle("Поиск во всех папках")
            .setMessage("Разрешите доступ ко всем файлам в настройках Android. Readex прочитает названия книг во внутренней памяти и на SD-карте.")
            .setPositiveButton("Открыть настройки",(d,w)->{
                try {startActivityForResult(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,Uri.parse("package:"+getPackageName())),ACCESS);}
                catch(ActivityNotFoundException e){startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),ACCESS);}
            }).setNegativeButton("Отмена",null).show();
    }
    private void scan() {
        if(scanning||deleting)return;
        scanning=true;error="";scan.setEnabled(false);exclusions.setEnabled(false);filter();
        CatalogRules activeRules=rules;
        boolean refreshMetadata=getPreferences(0).getInt("catalog-revision",0)<CATALOG_REVISION;
        worker.execute(()->{
            try {
                List<Book> books=BookIndex.scan(this,activeRules,refreshMetadata);
                BookIndex.save(this,books);
                runOnUiThread(()->{
                    catalog=books;indexed=true;
                    opened.values().removeIf(b->b.identity.startsWith("/")&&!new java.io.File(b.identity).isFile());
                    saveOpened();
                    getPreferences(0).edit().putBoolean("indexed",true).putInt("catalog-revision",CATALOG_REVISION).apply();
                    finishScan("");
                });
            } catch(Exception e){runOnUiThread(()->finishScan("Не удалось просканировать память"));}
        });
    }
    private void finishScan(String message){if(isDestroyed())return;scanning=false;error=message;scan.setEnabled(true);exclusions.setEnabled(true);filter();}
    @Override public void onRequestPermissionsResult(int code,String[] p,int[] result){super.onRequestPermissionsResult(code,p,result);if(code==ACCESS && hasAccess()) scan();}
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==ACCESS && hasAccess()) scan();
        if(code==PICK && result==RESULT_OK && data!=null) accept(data);
    }
    private void accept(Intent data) {
        Uri uri=data.getData(); if(uri==null||!"content".equals(uri.getScheme()))return;
        Book book=Book.selected(this,uri);
        if(!Book.FORMATS.contains(Book.extension(book.name))){Toast.makeText(this,"Этот формат пока не поддерживается",Toast.LENGTH_LONG).show();return;}
        boolean persisted=false;
        int permissions=Intent.FLAG_GRANT_READ_URI_PERMISSION|(data.getFlags()&Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try {getContentResolver().takePersistableUriPermission(uri,permissions);persisted=true;}catch(SecurityException ignored){}
        boolean remember=persisted;
        int request=++openRequest;
        CatalogRules activeRules=rules;
        worker.execute(()->{
            Book enriched=BookMetadata.read(this,book,activeRules);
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
        startActivity(new Intent(this,ReaderActivity.class).putExtra("name",b.name)
            .putExtra("location",b.location).putExtra("title",b.displayTitle()).putExtra("author",b.author)
            .putExtra("metadataEdited",bookEdits.has(b.identity))
            .putExtra("modified",b.modified).putExtra("size",b.size)
            .putExtra("resume",resume));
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
        int count;
        LibraryRow(Book book){this(book,book.displayTitle(),null,null);}
        LibraryRow(Book book,String title,String group,String series){
            this.book=book;this.title=title;this.group=group;this.series=series;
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
        private final Button copies;
        private final TextView chevron;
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
            copies=button("",false,null);
            copies.setFocusable(false);copies.setTextSize(12);copies.setMinWidth(0);
            addView(copies,new LayoutParams(-2,dp(44)));
            chevron=label("›",29,GREEN);chevron.setGravity(Gravity.CENTER);
            chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(chevron,new LayoutParams(dp(32),-2));
        }
        void bind(LibraryRow row){
            Book book=row.book;
            chevron.setVisibility(row.isCollection()?View.VISIBLE:View.GONE);
            if(row.isCollection()){
                setActivated(false);setBackgroundColor(0x00000000);copies.setVisibility(View.GONE);
                title.setText(row.title);
                subtitle.setText(row.group!=null?"Группа":book.author.isEmpty()?"Серия":book.author);
                details.setText((row.group!=null?"Книг · ":"Томов · ")+row.count);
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
            copies.setVisibility(count>1?View.VISIBLE:View.GONE);
            copies.setEnabled(selection.isEmpty()&&!deleting);
            if(count>1){
                copies.setText("Копии · "+count);
                copies.setOnClickListener(v->showBookCopies(book));
            }
            cover.setContentDescription("Обложка: "+book.displayTitle());
            covers.bind(cover,book,rules);
        }
    }
}
