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
    private static final int PICK_IMPORT=1, PICK_EXPORT=2, PICK_MATCH=3, GOOGLE_AUTH=4;
    private static final int[] SECTIONS={LibraryTransfer.FILES,LibraryTransfer.METADATA,LibraryTransfer.READING,LibraryTransfer.SETTINGS,LibraryTransfer.VOCABULARY};
    private static final int[] LABELS={R.string.transfer_files,R.string.transfer_metadata,R.string.transfer_reading,R.string.transfer_settings,R.string.transfer_vocabulary};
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
        heading(current==null?R.string.transfer_sync_title:R.string.transfer_title);
        if(current==null)button(R.string.sync_title,this::cloud);
        text(getString(R.string.transfer_intro));
        button(R.string.transfer_create,this::chooseExport);
        button(R.string.transfer_restore,()->pick(PICK_IMPORT));
    }

    private void cloud(){
        heading(R.string.sync_title);
        text(getString(R.string.sync_intro));
        android.content.SharedPreferences prefs=CloudSync.prefs(this);
        if(CloudSync.active()){
            text(getString(R.string.sync_running));
            pane.postDelayed(()->{if(live(generation)&&page==R.string.sync_title)cloud();},750);
            return;
        }
        String type=prefs.getString(CloudSync.TYPE,null);
        if(type==null){
            button(R.string.sync_google,()->connect(false));
            button(R.string.sync_yandex,()->connect(true));
            return;
        }
        TextView provider=text(getString(CloudSync.GOOGLE.equals(type)?R.string.sync_google:R.string.sync_yandex));
        themedText(provider,INK,Typeface.BOLD);
        long time=prefs.getLong(CloudSync.LAST,0);
        if(time!=0)text(getString(R.string.sync_status,
            java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT)
                .format(new java.util.Date(time)),prefs.getInt(CloudSync.COUNT,0)));
        String error=prefs.getString(CloudSync.ERROR,"");
        if(error.startsWith("sync_")){
            int label=getResources().getIdentifier(error,"string",getPackageName());
            if(label!=0)text(getString(label));
        }
        android.widget.Switch auto=new android.widget.Switch(this);
        auto.setText(R.string.sync_auto);
        auto.setMinHeight(dp(54));
        auto.setTextSize(16);
        themedSwitch(auto);
        auto.setChecked(prefs.getBoolean(CloudSync.AUTO,true));
        auto.setOnCheckedChangeListener((v,enabled)->prefs.edit().putBoolean(CloudSync.AUTO,enabled).apply());
        pane.addView(auto,new LinearLayout.LayoutParams(-1,-2));
        button("sync_conflict".equals(error)?R.string.sync_review:R.string.sync_now,()->syncNow(null,null,null));
        button(R.string.sync_disconnect,()->dialog().setMessage(R.string.sync_confirm)
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(R.string.sync_disconnect,(d,w)->{
                busy(R.string.sync_running,false);
                CloudSync.disconnect(this,ok->{
                    if(!isFinishing()&&!isDestroyed()){cloud();if(!ok)alert(R.string.sync_invalid);}
                });
            }).show());
    }

    private android.widget.EditText field(int hint,boolean secret){
        android.widget.EditText input=new android.widget.EditText(this);
        input.setSingleLine(true);
        input.setSaveEnabled(false);
        input.setHint(hint);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|(secret?
            android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD:android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS));
        input.setMinHeight(dp(52));
        input.setTextSize(16);
        themedText(input,INK,Typeface.NORMAL);
        bindAppearance(input,a->{
            input.setHintTextColor(a.muted);
            input.setBackgroundTintList(ColorStateList.valueOf(a.accent));
        });
        pane.addView(input,new LinearLayout.LayoutParams(-1,-2));
        return input;
    }

    private void connect(boolean yandex){
        heading(yandex?R.string.sync_yandex:R.string.sync_google);
        text(getString(yandex?R.string.sync_yandex_info:R.string.sync_google_info));
        text(getString(R.string.sync_privacy));
        if(!yandex){
            button(R.string.sync_connect,()->syncNow(CloudSync.GOOGLE,null,null));
            return;
        }
        android.widget.EditText login=field(R.string.sync_login,false);
        android.widget.EditText password=field(R.string.sync_password,true);
        button(R.string.sync_connect,()->{
            String name=login.getText().toString().trim();
            String secret=password.getText().toString().trim();
            if(name.isEmpty()||name.contains(":")){login.requestFocus();return;}
            if(secret.isEmpty()){password.requestFocus();return;}
            password.setText("");
            syncNow(CloudSync.YANDEX,name,secret);
        });
        button(R.string.sync_create_password,()->{
            try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://id.yandex.ru/security/app-passwords")));}
            catch(android.content.ActivityNotFoundException e){alert(R.string.sync_network);}
        });
    }

    private boolean syncing(){return !isDestroyed()&&!isFinishing()&&page==R.string.sync_running;}
    private final CloudSync.Listener syncListener=new CloudSync.Listener(){
        public void finished(int error){
            if(!syncing())return;
            cloud();
            if(error!=0&&error!=R.string.sync_conflict&&!CloudSync.prefs(LibraryTransferActivity.this).contains(CloudSync.TYPE))
                alert(error);
        }
        public void authorize(android.app.PendingIntent intent){
            try{startIntentSenderForResult(intent.getIntentSender(),GOOGLE_AUTH,null,0,0,0);}
            catch(android.content.IntentSender.SendIntentException e){finished(R.string.sync_google_denied);}
        }
        public void conflict(JSONArray conflicts,Consumer<String> resolve){
            if(!isFinishing()&&!isDestroyed()&&page==R.string.sync_title)
                compare(conflicts,0,new JSONObject(),resolve);
        }
    };

    private void syncNow(String provider,String login,String password){
        busy(R.string.sync_running,false);
        CloudSync.start(this,provider,login,password,this::syncing,syncListener);
    }

    private void compare(JSONArray conflicts,int index,JSONObject answers,Consumer<String> resolve){
        if(index==conflicts.length()){
            busy(R.string.sync_running,false);
            resolve.accept(answers.toString());
            return;
        }
        JSONObject conflict=conflicts.optJSONObject(index);
        JSONArray values=conflict.optJSONArray("values");
        String[] options=new String[values.length()];
        String title=conflict.optString("digest").substring(0,8);
        for(int i=0;i<options.length;i++){
            JSONObject value=values.optJSONObject(i);
            String summary=getString(R.string.sync_deleted);
            if(value!=null){
                if(!value.optString("bookTitle").isEmpty())title=value.optString("bookTitle");
                if(conflict.optBoolean("position"))summary=getString(R.string.sync_place)+"  "+
                    (value.isNull("progress")?getString(R.string.sync_section,value.optInt("index")+1):value.optInt("progress")+"%");
                else {
                    summary=(value.optString("note","")+" "+value.optString("quote","")).trim();
                    if(summary.length()>120)summary=summary.substring(0,120)+"…";
                    if(value.has("tags"))summary+=" "+value.optString("tags");
                    if(value.has("color"))summary+=" "+value.optString("color");
                    if(summary.trim().isEmpty())summary=getString(R.string.sync_section,value.optJSONObject("position").optInt("index")+1);
                }
            }
            options[i]=getString(i==conflict.optInt("local")?R.string.sync_local:R.string.sync_remote)+"\n"+summary;
        }
        dialog().setTitle(title+"  ("+(index+1)+"/"+conflicts.length()+")")
            .setItems(options,(dialog,which)->{
                try{answers.put(conflict.optString("token"),which);}
                catch(org.json.JSONException e){alert(R.string.sync_invalid);return;}
                compare(conflicts,index+1,answers,resolve);
            }).setNegativeButton(android.R.string.cancel,null).show();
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
        int defaults=current!=null?LibraryTransfer.BOOK_SECTIONS:LibraryTransfer.BOOK_SECTIONS|LibraryTransfer.SETTINGS;
        CheckBox[] sections=sectionChoices(LibraryTransfer.ALL,defaults);
        TextView privacy=text(getString(R.string.transfer_private_notes));
        Button prepare=button(R.string.transfer_prepare,()->beginExport(chosen(sections)));
        Runnable update=()->{
            int mask=chosen(sections);
            boolean words=LibraryTransfer.has(mask,LibraryTransfer.VOCABULARY);
            boolean books=LibraryTransfer.has(mask,LibraryTransfer.BOOK_SECTIONS);
            privacy.setText(words?R.string.transfer_words_privacy:R.string.transfer_private_notes);
            privacy.setVisibility(words||LibraryTransfer.has(mask,LibraryTransfer.READING)?View.VISIBLE:View.GONE);
            boolean ready=mask!=0&&(current!=null||!books||exportScope!=null);
            prepare.setEnabled(ready);
            prepare.setAlpha(ready?1f:.45f);
            if(selected!=null)selected.setVisibility(books?View.VISIBLE:View.GONE);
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
            if(!LibraryTransfer.has(sections,LibraryTransfer.BOOK_SECTIONS))return new ArrayList<Book>();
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
        Consumer<String> write=json->{
            if(!live(request))return;
            work(()->LibraryTransfer.export(this,books,entry,sections,new JSONObject(json)),file->{
                if(exported!=null)exported.delete();
                exported=file;
                exportReady(books.size(),sections);
            });
        };
        if(sections==LibraryTransfer.VOCABULARY)write.accept("{}");
        else ReadingBackup.transferSnapshot(getApplicationContext(),write::accept);
    }

    private void exportReady(int books,int sections) {
        heading(R.string.transfer_ready);
        String size=android.text.format.Formatter.formatFileSize(this,exported.length());
        text(LibraryTransfer.has(sections,LibraryTransfer.BOOK_SECTIONS)?getString(R.string.transfer_ready_detail,books,size):size);
        if(LibraryTransfer.has(sections,LibraryTransfer.VOCABULARY))text(getString(R.string.transfer_words_privacy));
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
        if(request==GOOGLE_AUTH){
            if(result!=RESULT_OK||data==null){cloud();return;}
            busy(R.string.sync_running,false);
            CloudSync.googleResult(this,data,this::syncing,syncListener);
            return;
        }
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
            return;
        }
        TextView summary=text("");
        CheckBox[] sections=sectionChoices(backup.sections,backup.sections);
        TextView words=backup.words==null?null:text(getString(R.string.transfer_words_summary,backup.words.count,
            backup.words.added,backup.words.updated));
        Button differences=backup.words==null||backup.words.conflicts.isEmpty()?null:
            button(R.string.transfer_word_differences,()->reviewWords(backup.words));
        if(differences!=null)differences.setText(getString(R.string.transfer_word_differences,backup.words.conflicts.size()));
        CheckBox replace=choice();
        replace.setText(R.string.transfer_replace_position);
        pane.addView(replace);
        Button resolve=button(R.string.transfer_resolve,this::chooseItem);
        Button applyButton=button(R.string.transfer_apply,()->apply(chosen(sections),!replace.isChecked()));
        Runnable update=()->{
            int mask=chosen(sections);
            boolean books=LibraryTransfer.has(mask,LibraryTransfer.BOOK_SECTIONS);
            int visible=LibraryTransfer.has(mask,LibraryTransfer.VOCABULARY)?View.VISIBLE:View.GONE;
            if(words!=null)words.setVisibility(visible);
            if(differences!=null)differences.setVisibility(visible);
            summary.setVisibility(books?View.VISIBLE:View.GONE);
            int missing=books?previewSummary(summary,LibraryTransfer.has(mask,LibraryTransfer.FILES)):0;
            resolve.setVisibility(missing>0?View.VISIBLE:View.GONE);
            replace.setVisibility(LibraryTransfer.has(mask,LibraryTransfer.READING)?View.VISIBLE:View.GONE);
            boolean ready=mask!=0&&(!books||
                preview.items.stream().noneMatch(item->!item.matches.isEmpty()&&item.target==null));
            applyButton.setEnabled(ready);
            applyButton.setAlpha(ready?1f:.45f);
        };
        for(CheckBox check:sections)if(check!=null)check.setOnCheckedChangeListener((v,value)->update.run());
        update.run();
    }

    private void reviewWords(VocabularyTransfer words){
        CharSequence[] cards=new CharSequence[words.conflicts.size()];
        for(int i=0;i<cards.length;i++){
            VocabularyTransfer.Conflict conflict=words.conflicts.get(i);
            cards[i]=conflict.local.text;
        }
        dialog().setTitle(R.string.transfer_word_review).setItems(cards,(d,index)->{
            VocabularyTransfer.Conflict pair=words.conflicts.get(index);
            dialog().setTitle(pair.local.text).setMessage(getString(R.string.transfer_word_compare,
                pair.local.text,pair.local.meaning,pair.incoming.text,pair.incoming.meaning))
                .setPositiveButton(R.string.done,null).show();
        }).setPositiveButton(R.string.done,null).show();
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
        if(LibraryTransfer.has(sections,LibraryTransfer.VOCABULARY)&&backup.words!=null&&!backup.words.conflicts.isEmpty()){
            dialog().setTitle(R.string.transfer_word_review).setMessage(getString(R.string.transfer_word_merge,backup.words.conflicts.size()))
                .setNeutralButton(R.string.transfer_word_review,(d,i)->reviewWords(backup.words))
                .setNegativeButton(R.string.cancel,null)
                .setPositiveButton(R.string.transfer_word_join,(d,i)->startImport(backup,sections,preferLocal)).show();
        }else startImport(backup,sections,preferLocal);
    }

    private void startImport(LibraryTransfer.Preview backup,int sections,boolean preferLocal){
        applying=true;
        busy(R.string.transfer_working,false);
        if(sections==LibraryTransfer.VOCABULARY){
            finishImport(backup,sections,preferLocal,null);
            return;
        }
        int request=generation;
        ReadingBackup.transferSnapshot(getApplicationContext(),json->{
            if(!live(request))return;
            work(()->{
                JSONObject snapshot=new JSONObject(json);
                ReadingProfile profile=backup.legacy || LibraryTransfer.has(sections,LibraryTransfer.SETTINGS)?
                    backup.settings(this,snapshot,false):null;
                JSONObject records=backup.legacy?(profile.readerRecords==null?new JSONObject():profile.readerRecords):
                    LibraryTransfer.has(sections,LibraryTransfer.READING)?backup.validation():new JSONObject();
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
        if(!backup.legacy&&LibraryTransfer.has(sections,LibraryTransfer.VOCABULARY))
            text(getString(R.string.transfer_words_summary,backup.words.count,backup.words.added,backup.words.updated));
        if(!backup.legacy&&LibraryTransfer.has(sections,LibraryTransfer.BOOK_SECTIONS)) {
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
        boolean primary=label==R.string.sync_connect||label==R.string.sync_now||label==R.string.sync_review||
            label==R.string.transfer_prepare||label==R.string.transfer_save||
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
        if(page==R.string.sync_google||page==R.string.sync_yandex){cloud();return;}
        if(page==R.string.sync_title||page==R.string.sync_running){home();return;}
        if(initialSelection!=null&&page==R.string.transfer_create)finish();
        else if(page==R.string.transfer_create||page==R.string.transfer_restore||page==R.string.transfer_ready)home();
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
