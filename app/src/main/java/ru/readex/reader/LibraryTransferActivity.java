package ru.readex.reader;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.ImageButton;
import android.content.ContentResolver;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

public final class LibraryTransferActivity extends Surface {
    static final String BOOK = "transfer-book", ENTRY = "transfer-entry", BOOKS = "transfer-selection";
    static final int RESULT_TRANSFER=61;
    private static final int PICK_IMPORT=1, PICK_EXPORT=2, PICK_MATCH=3, PICK_BACKUP_FOLDER=4;
    private static final int[] SECTIONS={LibraryTransfer.FILES,LibraryTransfer.METADATA,LibraryTransfer.READING,LibraryTransfer.SETTINGS};
    private static final int[] LABELS={R.string.transfer_files,R.string.transfer_metadata,R.string.transfer_reading,R.string.transfer_settings};
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private LinearLayout pane;
    private ScrollView scroll;
    private int page;
    private Book current;
    private String entry;
    private boolean rarContainer;
    private ArrayList<String> selection,initialSelection;
    private List<Book> exportScope;
    private LibraryTransfer.Preview preview;
    private LibraryTransfer.Item manual;
    private File exported;
    private Future<?> job;
    private int generation;
    private boolean applying;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            String book=getIntent().getStringExtra(BOOK);
            if(book!=null) current=Book.read(new JSONArray(book));
        } catch(Exception failure) { finish();return; }
        entry=getIntent().getStringExtra(ENTRY);
        rarContainer=entry!=null&&!entry.isEmpty()&&current!=null&&current.type().equals("RAR");
        if(entry==null || current!=null && !current.type().equals("ZIP"))entry="";
        initialSelection=getIntent().getStringArrayListExtra(BOOKS);
        selection=initialSelection;
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll=new ScrollView(this);
        pane=new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);
        pane.setPadding(dp(18),dp(10),dp(18),dp(24));
        scroll.addView(pane);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,-1));
        mount(root);
        home();
    }

    private void home() {
        clearPreview();
        if(exported!=null){exported.delete();exported=null;}
        if(initialSelection!=null){chooseExport();return;}
        heading(R.string.transfer_title);
        text(getString(R.string.transfer_intro));
        button(R.string.transfer_create,this::chooseExport);
        button(R.string.transfer_restore,()->pick(PICK_IMPORT));
        if(current==null)button(R.string.auto_backup,this::automatic);
    }

    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener backupChange=(prefs,key)->{
        if(page==R.string.auto_backup&&"state".equals(key))automatic();
    };

    @Override protected void onResume(){
        super.onResume();
        AutoBackupJob.prefs(this).registerOnSharedPreferenceChangeListener(backupChange);
        if(page==R.string.auto_backup)automatic();
    }

    @Override protected void onPause(){
        AutoBackupJob.prefs(this).unregisterOnSharedPreferenceChangeListener(backupChange);
        super.onPause();
    }

    private void automatic(){
        heading(R.string.auto_backup);
        text(getString(R.string.auto_backup_scope));
        text(getString(R.string.auto_backup_privacy));
        Uri folder=AutoBackupJob.tree(this);
        if(folder==null){
            button(R.string.auto_backup_enable,this::chooseBackupFolder);
            return;
        }
        android.content.SharedPreferences prefs=AutoBackupJob.prefs(this);
        String path=android.provider.DocumentsContract.getTreeDocumentId(folder);
        String label=prefs.getString("label",path.substring(Math.max(path.lastIndexOf('/'),path.lastIndexOf(':'))+1));
        long last=new AutoBackupStore(this,folder).last();
        text(getString(R.string.auto_backup_folder,label));
        if(last>0)text(getString(R.string.auto_backup_last,java.text.DateFormat.getDateTimeInstance(
            java.text.DateFormat.SHORT,java.text.DateFormat.SHORT).format(new java.util.Date(last))));
        if(AutoBackupJob.running()){
            text(getString(R.string.auto_backup_checking));
            return;
        }
        String state=prefs.getString("state","");
        if("unchanged".equals(state))text(getString(R.string.auto_backup_unchanged));
        if("failed".equals(state)||"checking".equals(state))text(getString(R.string.auto_backup_failed));
        button(R.string.auto_backup_check,()->AutoBackupJob.check(this));
        button(R.string.auto_backup_change,this::chooseBackupFolder);
        button(R.string.auto_backup_disable,()->configureBackup(null));
    }

    private void chooseBackupFolder(){
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .putExtra(Intent.EXTRA_LOCAL_ONLY,true)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),PICK_BACKUP_FOLDER);
    }

    private void configureBackup(Uri folder){
        boolean success=AutoBackupJob.configure(this,folder);
        automatic();
        if(!success)alert(R.string.auto_backup_unavailable);
    }

    private void chooseExport() {
        heading(R.string.transfer_create);
        exportScope=null;
        Button selected=current==null?button(R.string.transfer_whole_library,null):null;
        if(selected==null)text(entry.isEmpty()?current.displayTitle():entry);
        else {
            selected.setText(exportLabel());
            selected.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
            selected.setCompoundDrawablePadding(dp(10));
            android.graphics.drawable.Drawable arrow=getDrawable(R.drawable.library_disclosure).mutate();
            arrow.setTint(appearance.accent);
            selected.setCompoundDrawablesRelativeWithIntrinsicBounds(null,null,arrow,null);
            selected.setOnClickListener(v->chooseBooks(selected));
            selected.setEnabled(false);
        }
        if(rarContainer)text(getString(R.string.transfer_rar_archive));
        CheckBox[] sections=sectionChoices(LibraryTransfer.ALL,current!=null?7:LibraryTransfer.ALL);
        TextView privacy=text(getString(R.string.transfer_private_notes));
        Button prepare=button(R.string.transfer_prepare,()->beginExport(chosen(sections)));
        Runnable update=()->{
            int mask=chosen(sections);
            privacy.setVisibility(LibraryTransfer.has(mask,LibraryTransfer.READING)?View.VISIBLE:View.GONE);
            boolean ready=mask!=0&&(current!=null||mask==LibraryTransfer.SETTINGS||exportScope!=null);
            prepare.setEnabled(ready);
            prepare.setAlpha(ready?1f:.45f);
            if(selected!=null)selected.setVisibility(mask==LibraryTransfer.SETTINGS?View.GONE:View.VISIBLE);
        };
        for(CheckBox check:sections)if(check!=null)check.setOnCheckedChangeListener((v,value)->update.run());
        update.run();
        if(selected!=null){
            work(()->{
                Map<String,Book> library=LibraryTransfer.library(this);
                List<Book> books=new ArrayList<>();
                for(String id:initialSelection==null?library.keySet():initialSelection){
                    Book book=library.get(id);
                    if(book!=null)books.add(book);
                }
                return books;
            },books->{
                if(page!=R.string.transfer_create||!selected.isAttachedToWindow())return;
                exportScope=books;
                selected.setText(exportLabel());
                selected.setEnabled(true);
                update.run();
            });
        }
        if(initialSelection==null)button(R.string.transfer_settings_only,()->beginExport(LibraryTransfer.SETTINGS));
    }

    private String exportLabel(){
        if(exportScope==null)return selection==null?getString(R.string.transfer_whole_library):
            getString(R.string.files_selected_count,selection.size());
        Set<String> ids=selection==null?null:new LinkedHashSet<>(selection);
        List<Book> files=new ArrayList<>();
        for(Book book:exportScope)if(ids==null||ids.contains(book.identity))files.add(book);
        String counts=getString(R.string.book_file_counts,LibraryActivity.distinctBooks(files),files.size());
        return selection==null?getString(R.string.transfer_whole_library)+"\n"+counts:counts;
    }

    private void chooseBooks(Button button){
        // Keep the original scope. Unchecking a file here must not change the library selection.
        List<Book> books=new ArrayList<>();
        BookEdits edits=new BookEdits(this);
        for(Book file:exportScope)books.add(edits.apply(file));
        if(books.isEmpty()){alert(R.string.no_books_found);return;}
        Set<String> selected=selection==null?null:new LinkedHashSet<>(selection);
        boolean[] checked=new boolean[books.size()];
        CharSequence[] labels=new CharSequence[books.size()];
        Map<String,Integer> titles=new HashMap<>();
        for(Book book:books)titles.merge(book.displayTitle(),1,Integer::sum);
        for(int i=0;i<books.size();i++){
            Book book=books.get(i);
            checked[i]=selected==null||selected.contains(book.identity);
            String title=book.displayTitle();
            String detail=book.author;
            if(titles.get(title)>1){
                String root=android.os.Environment.getExternalStorageDirectory().getAbsolutePath()+"/";
                detail=book.identity.startsWith(root)?book.identity.substring(root.length()):book.name;
            }
            SpannableString line=new SpannableString(detail.isEmpty()?title:title+"\n"+detail);
            if(line.length()>title.length()){
                int start=title.length()+1;
                line.setSpan(new RelativeSizeSpan(.84f),start,line.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                line.setSpan(new ForegroundColorSpan(appearance.muted),start,line.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            labels[i]=line;
        }
        AlertDialog picker=dialog().setTitle(R.string.transfer_book_list)
            .setMultiChoiceItems(labels,checked,null)
            .setNeutralButton(R.string.select_all,null)
            .setNegativeButton(R.string.cancel,null)
            .setPositiveButton(R.string.apply,(d,w)->{
                ArrayList<String> ids=new ArrayList<>();
                for(int i=0;i<checked.length;i++)if(checked[i])ids.add(books.get(i).identity);
                selection=ids;
                button.setText(exportLabel());
            }).show();
        Button all=picker.getButton(AlertDialog.BUTTON_NEUTRAL);
        Runnable refresh=()->{
            List<Book> picked=new ArrayList<>();
            for(int i=0;i<checked.length;i++)if(checked[i])picked.add(books.get(i));
            int count=picked.size();
            picker.setTitle(getString(R.string.book_file_counts,LibraryActivity.distinctBooks(picked),count));
            picker.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(count>0);
            all.setText(count==checked.length?R.string.unselect_all:R.string.select_all);
        };
        picker.getListView().setOnItemClickListener((parent,view,index,id)->{
            checked[index]=picker.getListView().isItemChecked(index);
            refresh.run();
        });
        all.setOnClickListener(v->{
            boolean add=false;
            for(boolean value:checked)if(!value){add=true;break;}
            for(int i=0;i<checked.length;i++){
                checked[i]=add;
                picker.getListView().setItemChecked(i,add);
            }
            refresh.run();
        });
        refresh.run();
    }

    private void beginExport(int sections) {
        if(sections==0) return;
        busy(R.string.transfer_working,true);
        work(()->{
            if(sections==LibraryTransfer.SETTINGS)return new ArrayList<Book>();
            List<Book> books=new ArrayList<>();
            if(current!=null) books.add(current);
            else {
                Set<String> ids=selection==null?null:new LinkedHashSet<>(selection);
                for(Book file:exportScope)if(ids==null||ids.contains(file.identity))books.add(file);
            }
            return books;
        },books->work(()->LibraryTransfer.unavailable(this,books,entry),missing->{
            if(missing.isEmpty())writeExport(books,sections);
            else confirmMissing(books,missing,sections);
        }));
    }

    private void confirmMissing(List<Book> books,Set<String> missing,int sections) {
        List<String> names=new ArrayList<>();
        for(Book book:books)if(missing.contains(book.identity))names.add(book.displayTitle());
        chooseExport();
        dialog().setTitle(R.string.transfer_unavailable)
            .setMessage(String.join("\n",names)).setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(R.string.transfer_continue_available,(dialog,which)->{
                books.removeIf(book->missing.contains(book.identity));
                writeExport(books,sections);
            }).show();
    }

    private void writeExport(List<Book> books,int sections) {
        busy(R.string.transfer_working,true);
        int request=generation;
        ReadingBackup.transferSnapshot(getApplicationContext(),json->{
            if(!live(request))return;
            work(()->LibraryTransfer.export(this,books,entry,sections,new JSONObject(json)),file->{
                if(exported!=null)exported.delete();
                exported=file;
                exportReady(books.size());
            });
        });
    }

    private void exportReady(int books) {
        heading(R.string.transfer_ready);
        text(getString(R.string.transfer_ready_detail,books,android.text.format.Formatter.formatFileSize(this,exported.length())));
        button(R.string.transfer_save,()->pick(PICK_EXPORT));
        button(R.string.share_file,()->{
            File source=exported;
            busy(R.string.transfer_working,false);
            work(()->BookShare.shareTransfer(this,source),transfer->{
                exported=null;
                transfer.choose(this);
                home();
            });
        });
    }

    private void pick(int request) {
        boolean save=request==PICK_EXPORT;
        Intent intent=new Intent(save?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType(request==PICK_MATCH?"*/*":"application/zip");
        if(save) intent.putExtra(Intent.EXTRA_TITLE,"tapex-transfer.zip");
        try {startActivityForResult(intent,request);}
        catch(android.content.ActivityNotFoundException failure){fail();}
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK || data==null || data.getData()==null)return;
        Uri uri=data.getData();
        if(request==PICK_BACKUP_FOLDER)configureBackup(uri);
        if(request==PICK_IMPORT) readImport(uri);
        if(request==PICK_MATCH && preview!=null && manual!=null) matchFile(uri);
        if(request==PICK_EXPORT && exported!=null) {
            File source=exported;
            busy(R.string.transfer_working,false);
            work(()->{LibraryTransfer.save(this,source,uri);return null;},ignored->{
                home();
                alert(R.string.reading_profile_exported);
            });
        }
    }

    private void readImport(Uri uri) {
        clearPreview();
        busy(R.string.transfer_working,true);
        work(()->LibraryTransfer.inspect(this,uri,LibraryTransfer.library(this)),result->{
            preview=result;
            showPreview();
        });
    }

    private void showPreview() {
        LibraryTransfer.Preview backup=preview;
        heading(R.string.transfer_restore);
        if(backup.legacy) {
            text(getString(R.string.transfer_legacy));
            button(R.string.transfer_apply,()->apply(LibraryTransfer.ALL,false));
            return;
        }
        TextView summary=text("");
        CheckBox[] sections=sectionChoices(backup.sections,backup.sections);
        CheckBox replace=choice();
        replace.setText(R.string.transfer_replace_position);
        pane.addView(replace);
        Button resolve=button(R.string.transfer_resolve,this::chooseItem);
        Button applyButton=button(R.string.transfer_apply,()->apply(chosen(sections),!replace.isChecked()));
        Runnable update=()->{
            int mask=chosen(sections);
            int missing=previewSummary(summary,LibraryTransfer.has(mask,LibraryTransfer.FILES));
            resolve.setVisibility(missing>0?View.VISIBLE:View.GONE);
            replace.setVisibility(LibraryTransfer.has(mask,LibraryTransfer.READING)?View.VISIBLE:View.GONE);
            boolean ready=mask!=0&&(mask==LibraryTransfer.SETTINGS||
                preview.items.stream().noneMatch(item->!item.matches.isEmpty()&&item.target==null));
            applyButton.setEnabled(ready);
            applyButton.setAlpha(ready?1f:.45f);
        };
        for(CheckBox check:sections)if(check!=null)check.setOnCheckedChangeListener((v,value)->update.run());
        update.run();
    }

    private int previewSummary(TextView summary,boolean includeFiles){
        int matched=0,added=0,missing=0;
        for(LibraryTransfer.Item item:preview.items) {
            if(item.target!=null)matched++;
            else if(item.matches.isEmpty()&&includeFiles)added++;
            else missing++;
        }
        summary.setText(getString(R.string.transfer_preview,added,matched,missing));
        return missing;
    }

    private void chooseItem() {
        List<LibraryTransfer.Item> unmatched=new ArrayList<>();
        for(LibraryTransfer.Item item:preview.items)
            if(item.target==null)unmatched.add(item);
        unmatched.sort(java.util.Comparator.comparing(item->item.matches.isEmpty()));
        CharSequence[] names=new CharSequence[unmatched.size()];
        for(int i=0;i<names.length;i++){
            LibraryTransfer.Item item=unmatched.get(i);
            names[i]=item.name+"  #"+item.copy.substring(0,6);
        }
        dialog().setTitle(R.string.transfer_resolve).setItems(names,(dialog,which)->{
            manual=unmatched.get(which);
            if(manual.matches.isEmpty()) {pick(PICK_MATCH);return;}
            CharSequence[] candidates=new CharSequence[manual.matches.size()];
            for(int i=0;i<candidates.length;i++) candidates[i]=manual.matches.get(i).label();
            dialog().setTitle(manual.name).setItems(candidates,(list,selected)->{
                manual.target=manual.matches.get(selected);
                for(LibraryTransfer.Item other:preview.items)if(other.target==null&&other.hash.equals(manual.hash)){
                    other.matches.removeIf(candidate->candidate.label().equals(manual.target.label()));
                }
                showPreview();
            }).setNegativeButton(android.R.string.cancel,null).show();
        }).setNegativeButton(android.R.string.cancel,null).show();
    }

    private void matchFile(Uri uri) {
        LibraryTransfer.Item item=manual;
        busy(R.string.transfer_working,true);
        work(()->{
            ContentResolver resolver=getContentResolver();
            Book picked=Book.selected(this,uri,resolver.getType(uri));
            if(picked==null)return null;
            Book book=LibraryTransfer.library(this).getOrDefault(picked.identity,picked);
            return new LibraryTransfer.Match(book,"",BookContent.hash(this,book,""));
        },match->{
            showPreview();
            if(match==null){alert(R.string.transfer_failed);return;}
            if(item.changedEdition(match)){
                dialog().setTitle(R.string.transfer_changed_edition)
                    .setMessage(R.string.transfer_different_file).setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(R.string.transfer_use_edition,(dialog,which)->setManualMatch(uri,item,match)).show();
                return;
            }
            setManualMatch(uri,item,match);
        });
    }

    private void setManualMatch(Uri uri,LibraryTransfer.Item item,LibraryTransfer.Match match){
        try {getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}
        catch(SecurityException ignored){}
        item.target=match;
        showPreview();
    }

    private void apply(int sections,boolean preferLocal) {
        if(sections==0 || applying)return;
        LibraryTransfer.Preview backup=preview;
        applying=true;
        busy(R.string.transfer_working,false);
        int request=generation;
        ReadingBackup.transferSnapshot(getApplicationContext(),json->{
            if(!live(request))return;
            work(()->{
                JSONObject snapshot=new JSONObject(json);
                ReadingProfile profile=backup.legacy || LibraryTransfer.has(sections,LibraryTransfer.SETTINGS)?
                    backup.settings(this,snapshot,false):null;
                JSONObject records=backup.legacy?(profile.readerRecords==null?new JSONObject():profile.readerRecords):backup.validation();
                return new Object[]{snapshot,records};
            },validated->ReadingBackup.validateState(getApplicationContext(),(JSONObject)validated[1],result->{
                if(!live(request))return;
                if(!"true".equals(result)){fail();return;}
                prepareImport(backup,sections,preferLocal,(JSONObject)validated[0]);
            }));
        });
    }

    private void prepareImport(LibraryTransfer.Preview backup,int sections,boolean preferLocal,JSONObject snapshot) {
        int request=generation;
        work(()->{
            if(!backup.legacy)backup.prepare(this,sections);
            return backup.legacy || LibraryTransfer.has(sections,LibraryTransfer.SETTINGS)?backup.settings(this,snapshot,true):null;
        },profile->{
            JSONObject records=backup.legacy?profile.readerRecords:backup.reading;
            if(records==null || records.length()==0) {
                finishImport(backup,sections,preferLocal,profile);
                return;
            }
            ReadingBackup.importState(getApplicationContext(),records,backup.verified,preferLocal,count->{
                if(!live(request))return;
                if(count==null){fail();return;}
                backup.notes=count;
                finishImport(backup,sections,preferLocal,profile);
            });
        });
    }

    private void finishImport(LibraryTransfer.Preview backup,int sections,boolean preferLocal,ReadingProfile profile) {
        try {
            if(backup.legacy) {
                if(profile.bookStatuses!=null)new ReadingStatus(this).restoreBackup(profile.bookStatuses);
            } else backup.commit(this,sections,preferLocal);
            if(profile!=null) {
                String saved=ReadingSettingsActivity.savedOptions(this);
                JSONObject old=new JSONObject(saved.isEmpty()?"{}":saved);
                for(String key:new String[]{ReadingButtons.FORWARD_KEY,ReadingButtons.BACK_KEY})
                    if(old.has(key))profile.options.put(key,old.get(key));
                ReadingThemeSchedule.clearOverride(this);
                ReadingThemeSchedule.resolve(this,profile.options);
                ReadingSettingsActivity.storeOptions(this,profile.options);
                ReaderActivity.storeOrientation(this,profile.orientation);
            }
        } catch(Exception failure) {fail();return;}
        applying=false;
        refreshAppearance();
        setResult(RESULT_OK);
        heading(R.string.reading_profile_imported);
        if(!backup.legacy) {
            text(getString(R.string.transfer_result,backup.added,backup.matched,backup.notes,backup.missing));
            if(backup.conflicts>0)text(getString(R.string.transfer_conflicts,backup.conflicts));
            for(LibraryTransfer.Item item:backup.items)if(item.target==null)text(item.name);
        }
        clearPreview();
        button(R.string.done,this::finish);
    }

    private CheckBox[] sectionChoices(int available,int selected) {
        CheckBox[] choices=new CheckBox[SECTIONS.length];
        for(int i=0;i<choices.length;i++) {
            if(!LibraryTransfer.has(available,SECTIONS[i]))continue;
            CheckBox check=choice();
            check.setText(LABELS[i]);
            check.setChecked(LibraryTransfer.has(selected,SECTIONS[i]));
            pane.addView(check);
            choices[i]=check;
        }
        return choices;
    }

    private int chosen(CheckBox[] checks) {
        int chosen=0;
        for(int i=0;i<checks.length;i++)if(checks[i]!=null && checks[i].isChecked())chosen|=SECTIONS[i];
        return chosen;
    }

    private CheckBox choice(){
        CheckBox box=new CheckBox(this);
        box.setMinHeight(dp(48));
        box.setTextSize(16);
        box.setPaddingRelative(dp(8),dp(8),0,dp(8));
        themedText(box,INK,Typeface.NORMAL);
        bindAppearance(box,a->box.setButtonTintList(new ColorStateList(
            new int[][]{{android.R.attr.state_checked},{}},new int[]{a.accent,a.muted})));
        return box;
    }

    private void heading(int title) {
        page=title;
        pane.removeAllViews();
        scroll.scrollTo(0,0);
        LinearLayout bar=new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0,0,0,dp(14));
        ImageButton back=new ImageButton(this);
        back.setImageResource(R.drawable.library_back);
        back.setContentDescription(getString(R.string.back_to_library_settings));
        back.setOnClickListener(v->onBackPressed());
        back.setVisibility(applying||title==R.string.transfer_working?View.GONE:View.VISIBLE);
        bindAppearance(back,a->{
            back.setImageTintList(ColorStateList.valueOf(a.ink));
            back.setBackground(new RippleDrawable(ColorStateList.valueOf(a.pressed),null,null));
        });
        bar.addView(back,new LinearLayout.LayoutParams(dp(44),dp(48)));
        TextView heading=new TextView(this);
        heading.setText(title);heading.setTextSize(22);
        themedText(heading,INK,Typeface.BOLD);
        if(Build.VERSION.SDK_INT>=28)heading.setAccessibilityHeading(true);
        bar.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        pane.addView(bar,new LinearLayout.LayoutParams(-1,-2));
    }

    private TextView text(String value) {
        TextView text=new TextView(this);
        text.setTextSize(16);
        text.setPadding(dp(4),dp(6),dp(4),dp(12));
        text.setText(value);
        themedText(text,MUTED,Typeface.NORMAL);
        pane.addView(text);
        return text;
    }

    private Button button(int label,Runnable action) {
        Button button=new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setMinHeight(dp(52));
        button.setTextSize(16);
        button.setBackgroundTintList(null);
        button.setStateListAnimator(null);
        boolean primary=label==R.string.auto_backup_enable||label==R.string.transfer_prepare||label==R.string.transfer_save||
            label==R.string.transfer_apply||label==R.string.transfer_create||label==R.string.done;
        bindAppearance(button,a->{
            GradientDrawable shape=new GradientDrawable();
            shape.setCornerRadius(dp(12));
            shape.setColor(primary?a.accent:a.control);
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(a.pressed),shape,null));
            button.setTextColor(primary?a.paper:a.ink);
            button.setTypeface(a.typeface,primary?Typeface.BOLD:Typeface.NORMAL);
            button.setPadding(dp(14),dp(12),dp(14),dp(12));
        });
        if(action!=null)button.setOnClickListener(view->action.run());
        LinearLayout.LayoutParams box=new LinearLayout.LayoutParams(-1,-2);
        box.topMargin=dp(10);
        pane.addView(button,box);
        return button;
    }

    private void busy(int title,boolean cancelable) {
        heading(title);
        ProgressBar progress=new ProgressBar(this);
        bindAppearance(progress,a->progress.setIndeterminateTintList(ColorStateList.valueOf(a.accent)));
        pane.addView(progress,new LinearLayout.LayoutParams(-1,dp(52)));
        if(cancelable)button(android.R.string.cancel,()->{cancel();home();});
    }

    private <T> void work(Callable<T> action,Consumer<T> success) {
        int request=generation;
        job=worker.submit(()->{
            try {
                T result=action.call();
                runOnUiThread(()->{
                    if(!live(request)) {
                        if(result instanceof File)((File)result).delete();
                        if(result instanceof LibraryTransfer.Preview)((LibraryTransfer.Preview)result).close();
                        return;
                    }
                    success.accept(result);
                });
            } catch(Exception failure) {
                android.util.Log.w("pochitay","Book transfer failed",failure);
                runOnUiThread(()->{if(live(request))fail();});
            }
        });
    }

    private boolean live(int request) {return generation==request && !isDestroyed() && !isFinishing();}

    private void alert(int message) {
        dialog().setMessage(message).setPositiveButton(android.R.string.ok,null).show();
    }

    private void fail() {
        applying=false;
        home();
        alert(R.string.transfer_failed);
    }

    private void clearPreview() {
        if(preview!=null)preview.close();
        preview=null;
        manual=null;
    }

    private void cancel() {
        generation++;
        if(job!=null)job.cancel(true);
    }

    @Override public void onBackPressed() {
        if(applying)return;
        if(initialSelection!=null&&page==R.string.transfer_create)finish();
        else if(page==R.string.auto_backup||page==R.string.transfer_create||page==R.string.transfer_restore||page==R.string.transfer_ready)home();
        else super.onBackPressed();
    }

    @Override public void onDestroy() {
        cancel();
        worker.shutdownNow();
        clearPreview();
        if(exported!=null)exported.delete();
        super.onDestroy();
    }
}
