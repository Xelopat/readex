package ru.readex.reader;

import android.app.Activity;
import android.app.AlertDialog;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

public final class LibraryTransferActivity extends Activity {
    static final String BOOK = "transfer-book", ENTRY = "transfer-entry", BOOKS = "transfer-selection";
    static final int RESULT_TRANSFER=61;
    private static final int PICK_IMPORT=1, PICK_EXPORT=2, PICK_MATCH=3;
    private static final int[] SECTIONS={LibraryTransfer.FILES,LibraryTransfer.METADATA,LibraryTransfer.READING,LibraryTransfer.SETTINGS};
    private static final int[] LABELS={R.string.transfer_files,R.string.transfer_metadata,R.string.transfer_reading,R.string.transfer_settings};
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private LinearLayout pane;
    private Book current;
    private String entry;
    private boolean rarContainer;
    private ArrayList<String> selection;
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
        selection=getIntent().getStringArrayListExtra(BOOKS);
        ScrollView scroll=new ScrollView(this);
        pane=new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);
        int padding=(int)(20*getResources().getDisplayMetrics().density);
        pane.setPadding(padding,padding,padding,padding);
        scroll.addView(pane);
        setContentView(scroll);
        home();
    }

    private void home() {
        clearPreview();
        heading(R.string.transfer_title);
        button(R.string.transfer_create,this::chooseExport);
        button(R.string.transfer_restore,()->pick(PICK_IMPORT));
    }

    private void chooseExport() {
        heading(R.string.transfer_create);
        if(current!=null) text(entry.isEmpty()?current.displayTitle():entry);
        else text(getString(selection==null?R.string.transfer_whole_library:R.string.files_selected_count,
            selection==null?0:selection.size()));
        if(rarContainer)text(getString(R.string.transfer_rar_archive));
        CheckBox[] sections=sectionChoices(LibraryTransfer.ALL,current!=null?7:LibraryTransfer.ALL);
        text(getString(R.string.transfer_private_notes));
        button(R.string.transfer_prepare,()->beginExport(chosen(sections)));
        button(R.string.transfer_settings_only,()->beginExport(LibraryTransfer.SETTINGS));
        button(R.string.back_to_library,this::home);
    }

    private void beginExport(int sections) {
        if(sections==0) return;
        busy(R.string.transfer_working,true);
        work(()->{
            if(sections==LibraryTransfer.SETTINGS)return new ArrayList<Book>();
            List<Book> books=new ArrayList<>();
            if(current!=null) books.add(current);
            else {
                Map<String,Book> library=LibraryTransfer.library(this);
                if(selection==null)books.addAll(library.values());
                else for(String id:selection)if(library.containsKey(id))books.add(library.get(id));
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
        new AlertDialog.Builder(this).setTitle(R.string.transfer_unavailable)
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
        button(R.string.back_to_library,this::home);
    }

    private void pick(int request) {
        boolean save=request==PICK_EXPORT;
        Intent intent=new Intent(save?Intent.ACTION_CREATE_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType(request==PICK_MATCH?"*/*":"application/zip");
        if(save) intent.putExtra(Intent.EXTRA_TITLE,"pochitay-transfer.zip");
        try {startActivityForResult(intent,request);}
        catch(android.content.ActivityNotFoundException failure){fail();}
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK || data==null || data.getData()==null)return;
        Uri uri=data.getData();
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
            button(R.string.back_to_library,this::home);
            return;
        }
        TextView summary=text("");
        CheckBox[] sections=sectionChoices(backup.sections,backup.sections);
        int missing=previewSummary(summary,LibraryTransfer.has(chosen(sections),LibraryTransfer.FILES));
        if(sections[0]!=null)sections[0].setOnCheckedChangeListener((check,include)->previewSummary(summary,include));
        CheckBox replace=new CheckBox(this);
        replace.setText(R.string.transfer_replace_position);
        replace.setVisibility(LibraryTransfer.has(backup.sections,LibraryTransfer.READING)?View.VISIBLE:View.GONE);
        pane.addView(replace);
        if(missing>0 || sections[0]!=null)button(R.string.transfer_resolve,this::chooseItem);
        button(R.string.transfer_apply,()->apply(chosen(sections),!replace.isChecked()));
        button(R.string.back_to_library,this::home);
    }

    private int previewSummary(TextView summary,boolean includeFiles){
        int matched=0,added=0,missing=0;
        Set<String> newBooks=new java.util.HashSet<>();
        for(LibraryTransfer.Item item:preview.items) {
            if(item.target!=null || item.matches.size()==1) matched++;
            else if(item.matches.isEmpty() && includeFiles) {
                if(newBooks.add(item.hash))added++;else matched++;
            }
            else missing++;
        }
        summary.setText(getString(R.string.transfer_preview,added,matched,missing));
        return missing;
    }

    private void chooseItem() {
        List<LibraryTransfer.Item> unmatched=new ArrayList<>();
        for(LibraryTransfer.Item item:preview.items)
            if(item.target==null && item.matches.size()!=1) unmatched.add(item);
        CharSequence[] names=new CharSequence[unmatched.size()];
        for(int i=0;i<names.length;i++) names[i]=unmatched.get(i).name;
        new AlertDialog.Builder(this).setTitle(R.string.transfer_resolve).setItems(names,(dialog,which)->{
            manual=unmatched.get(which);
            if(manual.matches.isEmpty()) {pick(PICK_MATCH);return;}
            CharSequence[] candidates=new CharSequence[manual.matches.size()];
            for(int i=0;i<candidates.length;i++) candidates[i]=manual.matches.get(i).label();
            new AlertDialog.Builder(this).setTitle(manual.name).setItems(candidates,(list,selected)->{
                manual.target=manual.matches.get(selected);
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
                new AlertDialog.Builder(this).setTitle(R.string.transfer_changed_edition)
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
            ReadingBackup.importState(getApplicationContext(),records,preferLocal,result->{
                if(!live(request))return;
                if(!"true".equals(result)){fail();return;}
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
            CheckBox check=new CheckBox(this);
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

    private void heading(int title) {
        pane.removeAllViews();
        TextView heading=text(getString(title));
        heading.setTextSize(25);
        if(Build.VERSION.SDK_INT>=28)heading.setAccessibilityHeading(true);
    }

    private TextView text(String value) {
        TextView text=new TextView(this);
        text.setTextSize(16);
        text.setPadding(0,12,0,12);
        text.setText(value);
        pane.addView(text);
        return text;
    }

    private void button(int label,Runnable action) {
        Button button=new Button(this);
        button.setText(label);
        button.setOnClickListener(view->action.run());
        pane.addView(button);
    }

    private void busy(int title,boolean cancelable) {
        heading(title);
        ProgressBar progress=new ProgressBar(this);
        pane.addView(progress);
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
        new AlertDialog.Builder(this).setMessage(message).setPositiveButton(android.R.string.ok,null).show();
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
        if(!applying)super.onBackPressed();
    }

    @Override public void onDestroy() {
        cancel();
        worker.shutdownNow();
        clearPreview();
        if(exported!=null)exported.delete();
        super.onDestroy();
    }
}
