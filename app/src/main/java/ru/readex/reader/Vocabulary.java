package ru.readex.reader;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import android.graphics.Typeface;
import android.text.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.text.Normalizer;
import java.util.*;

/** Personal vocabulary. No dictionary provider or network access is required. */
final class Vocabulary {
    private static final ExecutorService worker=Executors.newSingleThreadExecutor();
    private static final Handler main=new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;

    Vocabulary(SharedPreferences prefs){this.prefs=prefs;}
    private Vocabulary(Surface host){this(host.getSharedPreferences("vocabulary",0));}

    static final class Word {
        final String key,text,meaning,definition;
        final long time;
        final JSONArray examples;
        final JSONObject data;

        Word(String key,JSONObject data) throws JSONException{
            this.key=key;
            this.data=data;
            text=data.getString("word");
            meaning=data.optString("meaning");
            definition=data.optString("definition");
            time=data.getLong("time");
            examples=data.getJSONArray("examples");
        }
        String book(int i){return examples.optJSONObject(i).optString("book");}
        String example(int i){return examples.optJSONObject(i).optString("example");}
        String search(){
            StringBuilder result=new StringBuilder(text).append(' ').append(meaning).append(' ').append(definition);
            for(int i=0;i<examples.length();i++)result.append(' ').append(book(i)).append(' ').append(example(i));
            return CatalogRules.normalize(result.toString());
        }
    }

    private static String key(String word,String language){
        return Locale.forLanguageTag(language).getLanguage()+"|"+word.toLowerCase(Locale.ROOT);
    }

    private Word get(String key) throws JSONException{
        String value=prefs.getString(key,null);
        return value==null?null:new Word(key,new JSONObject(value));
    }

    int save(String text,String language,String example,String book) throws JSONException{
        String word=Normalizer.normalize(text,Normalizer.Form.NFC).trim().replaceAll("\\s+"," ");
        if(word.isEmpty()||word.length()>100||!word.codePoints().anyMatch(Character::isLetterOrDigit))
            return R.string.dictionary_short;
        String key=key(word,language);
        String saved=prefs.getString(key,null);
        JSONObject data=saved==null?new JSONObject().put("word",word).put("id",UUID.randomUUID().toString()).put("examples",new JSONArray()):new JSONObject(saved);
        JSONArray examples=data.getJSONArray("examples");
        for(int i=0;i<examples.length();i++){
            JSONObject old=examples.getJSONObject(i);
            if(old.optString("book").equals(book)&&old.optString("example").equals(example))
                return R.string.dictionary_exists;
        }
        examples.put(new JSONObject().put("book",book).put("example",example));
        data.put("time",System.currentTimeMillis());
        prefs.edit().putString(key,data.toString()).apply();
        return saved==null?R.string.dictionary_saved:R.string.dictionary_example;
    }

    static void add(Surface host,JSONObject passage,Runnable done){
        try{
            Vocabulary store=new Vocabulary(host);
            String text=Normalizer.normalize(passage.getString("text"),Normalizer.Form.NFC).trim().replaceAll("\\s+"," ");
            String language=passage.optString("language");
            int result=store.save(text,language,passage.optString("example"),passage.optString("book"));
            if(result==R.string.dictionary_short){Toast.makeText(host,result,Toast.LENGTH_SHORT).show();return;}
            done.run();
            Word word=store.get(key(text,language));
            if(word!=null)store.card(host,word,true);
        }catch(JSONException invalid){Toast.makeText(host,R.string.save_file_failed,Toast.LENGTH_SHORT).show();}
    }

    List<Word> all(){
        List<Word> result=new ArrayList<>();
        for(Map.Entry<String,?> entry:prefs.getAll().entrySet()){
            try{result.add(new Word(entry.getKey(),new JSONObject(entry.getValue().toString())));}
            catch(JSONException ignored){}
        }
        result.sort(Comparator.comparingLong((Word word)->word.time).reversed());
        return result;
    }

    void meaning(Word word,String meaning) throws JSONException{
        Word current=get(word.key);
        if(current==null||!same(word,current))return;
        current.data.put("meaning",meaning.trim());
        prefs.edit().putString(word.key,current.data.toString()).apply();
    }

    private static boolean same(Word first,Word second){
        return first.data.optString("id").equals(second.data.optString("id"));
    }

    boolean cache(Word word,WordDefinitions result) throws JSONException{
        Word current=get(word.key);
        if(current==null||!same(word,current))return false;
        current.data.put("definition",result.definition).put("lemma",result.title).put("suggested",result.suggested);
        prefs.edit().putString(word.key,current.data.toString()).apply();
        return true;
    }

    void delete(Word word){prefs.edit().remove(word.key).apply();}

    private static LinearLayout column(Surface host){
        LinearLayout form=new LinearLayout(host);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setFocusableInTouchMode(true);
        form.setPadding(host.dp(18),0,host.dp(18),0);
        return form;
    }

    private static TextView label(Surface host,String text,boolean important){
        TextView view=new TextView(host);
        host.themedText(view,important?Surface.INK:Surface.MUTED,important?Typeface.BOLD:Typeface.NORMAL);
        view.setTextSize(important?17:14);
        view.setText(text);
        return view;
    }

    private static CharSequence marked(String text,String word){
        SpannableString result=new SpannableString(text);
        if(word.isEmpty())return result;
        for(int i=0;i<=text.length()-word.length();i++){
            int end=i+word.length();
            if(!text.regionMatches(true,i,word,0,word.length())||
                i>0&&Character.isLetterOrDigit(text.codePointBefore(i))||
                end<text.length()&&Character.isLetterOrDigit(text.codePointAt(end)))continue;
            result.setSpan(new android.text.style.StyleSpan(Typeface.BOLD),i,end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            i=end-1;
        }
        return result;
    }

    static View list(Surface host){
        Vocabulary store=new Vocabulary(host);
        LinearLayout form=column(host);
        EditText search=new EditText(host);
        host.themedText(search,Surface.INK,Typeface.NORMAL);
        search.setHint(R.string.dictionary_search);
        search.setSingleLine();
        LinearLayout tools=new LinearLayout(host);
        tools.addView(search,new LinearLayout.LayoutParams(0,-2,1));
        ImageButton setup=new ImageButton(host,null,android.R.attr.borderlessButtonStyle);
        setup.setImageResource(R.drawable.library_settings);
        setup.setColorFilter(host.appearance.accent);
        setup.setContentDescription(host.getString(R.string.definition_auto));
        setup.setOnClickListener(v->permission(host));
        tools.addView(setup,new LinearLayout.LayoutParams(host.dp(44),host.dp(48)));
        form.addView(tools);
        TextView empty=label(host,"",false);
        empty.setPadding(0,host.dp(16),0,host.dp(16));
        FrameLayout results=new FrameLayout(host);
        form.addView(results,new LinearLayout.LayoutParams(-1,host.dp(Math.max(100,Math.min(380,
            host.getResources().getConfiguration().screenHeightDp/2)))));
        ListView list=new ListView(host);
        results.addView(list,-1,-1);
        results.addView(empty,-1,-2);
        list.setEmptyView(empty);
        class Words extends BaseAdapter {
            List<Word> words;
            final List<Word> visible=new ArrayList<>();
            void reload(){words=store.all();filter();}
            void filter(){
                String query=CatalogRules.normalize(search.getText().toString().trim());
                visible.clear();
                for(Word word:words)if(query.isEmpty()||word.search().contains(query))visible.add(word);
                empty.setText(words.isEmpty()?R.string.dictionary_empty:R.string.dictionary_none);
                notifyDataSetChanged();
            }
            public int getCount(){return visible.size();}
            public Word getItem(int i){return visible.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View recycled,ViewGroup parent){
                Word word=getItem(i);
                LinearLayout row=(LinearLayout)recycled;
                if(row==null){
                    row=new LinearLayout(host);
                    row.setOrientation(LinearLayout.VERTICAL);
                    row.setPadding(0,host.dp(9),0,host.dp(9));
                    row.addView(label(host,"",true));
                    TextView sub=label(host,"",false);
                    sub.setMaxLines(2);
                    sub.setEllipsize(TextUtils.TruncateAt.END);
                    row.addView(sub);
                }
                ((TextView)row.getChildAt(0)).setText(word.text);
                int last=word.examples.length()-1;
                ((TextView)row.getChildAt(1)).setText(!word.meaning.isEmpty()?word.meaning:
                    !word.definition.isEmpty()&&!word.data.optBoolean("suggested")?word.definition.split("\n",2)[0]:
                    word.example(last).isEmpty()?word.book(last):marked(word.example(last),word.text));
                return row;
            }
        }
        Words adapter=new Words();
        adapter.reload();
        list.setAdapter(adapter);
        // A lookup started in the book can finish after the user opens the list.
        form.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            final SharedPreferences.OnSharedPreferenceChangeListener changes=(prefs,key)->adapter.reload();
            public void onViewAttachedToWindow(View view){store.prefs.registerOnSharedPreferenceChangeListener(changes);}
            public void onViewDetachedFromWindow(View view){store.prefs.unregisterOnSharedPreferenceChangeListener(changes);}
        });
        list.setOnItemClickListener((parent,row,index,id)->store.card(host,adapter.getItem(index),false));
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence value,int start,int count,int after){}
            public void onTextChanged(CharSequence value,int start,int before,int count){adapter.filter();}
            public void afterTextChanged(Editable value){}
        });
        form.requestFocus();
        return form;
    }

    private static SharedPreferences settings(Surface host){
        return host.getSharedPreferences("word-lookup",0);
    }

    private static void permission(Surface host){
        SharedPreferences options=settings(host);
        boolean enabled=options.getBoolean("auto",false);
        host.dialog().setTitle(R.string.definition_auto).setMessage(R.string.definition_explain)
            .setNegativeButton(R.string.cancel,null)
            .setPositiveButton(enabled?R.string.definition_off:R.string.definition_on,
                (dialog,i)->options.edit().putBoolean("auto",!enabled).apply()).show();
    }

    private void card(Surface host,Word word,boolean quick){
        LinearLayout form=column(host);
        ScrollView scroll=new ScrollView(host);
        scroll.addView(form);
        LinearLayout info=new LinearLayout(host);
        info.setOrientation(LinearLayout.VERTICAL);
        form.addView(info);
        EditText note=new EditText(host);
        note.setHint(R.string.dictionary_meaning);
        note.setText(word.meaning);
        host.themedText(note,Surface.INK,Typeface.NORMAL);
        form.addView(note);
        if(!quick)for(int i=word.examples.length()-1;i>=0;i--){
            TextView example=label(host,"",false);
            example.setText(marked(word.example(i),word.text));
            host.themedText(example,Surface.INK,Typeface.NORMAL);
            example.setTextSize(16);
            example.setPadding(0,host.dp(12),0,host.dp(4));
            form.addView(example);
            form.addView(label(host,word.book(i),false));
        }
        Runnable save=()->{
            String value=note.getText().toString().trim();
            if(value.equals(word.meaning))return;
            try{meaning(word,value);}
            catch(JSONException error){Toast.makeText(host,R.string.save_file_failed,Toast.LENGTH_SHORT).show();}
        };
        AlertDialog.Builder builder=host.dialog().setTitle(word.text).setView(scroll);
        if(quick){
            builder.setPositiveButton(R.string.done,(d,i)->save.run()).setNeutralButton(R.string.dictionary,(d,i)->{
                save.run();
                host.dialog().setTitle(R.string.dictionary).setView(list(host)).setPositiveButton(R.string.done,null).show();
            });
        }else{
            builder.setPositiveButton(R.string.save,(d,i)->save.run()).setNegativeButton(R.string.cancel,null)
                .setNeutralButton(R.string.delete,null);
        }
        AlertDialog dialog=builder.create();
        if(quick)dialog.setOnCancelListener(d->save.run());
        DefinitionPanel panel=new DefinitionPanel(host,word,info,dialog);
        panel.start(quick);
        form.requestFocus();
        dialog.show();
        if(!quick)dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->
            host.dialog().setMessage(host.getString(R.string.delete_custom_item,word.text))
                .setNegativeButton(R.string.cancel,null)
                .setPositiveButton(R.string.delete,(d,i)->{delete(word);dialog.dismiss();}).show());
    }

    private final class DefinitionPanel {
        final Surface host;
        final Word word;
        final LinearLayout info;
        final AlertDialog dialog;

        DefinitionPanel(Surface host,Word word,LinearLayout info,AlertDialog dialog){
            this.host=host;
            this.word=word;
            this.info=info;
            this.dialog=dialog;
        }

        TextView action(int title,View.OnClickListener onClick){
            TextView button=label(host,host.getString(title),false);
            host.themedText(button,Surface.GREEN,Typeface.BOLD);
            button.setGravity(Gravity.CENTER_VERTICAL);
            button.setMinHeight(host.dp(48));
            button.setOnClickListener(onClick);
            return button;
        }

        void start(boolean quick){
            if(!word.definition.isEmpty()){
                show(new WordDefinitions(word.data.optString("lemma",word.text),word.definition,word.data.optBoolean("suggested")));
                return;
            }
            String term=WordDefinitions.term(word.text);
            if(term.isEmpty()||!(word.key.startsWith("ru|")||word.key.startsWith("|"))){
                info.addView(label(host,host.getString(R.string.definition_russian),false));
                return;
            }
            SharedPreferences options=settings(host);
            if(quick&&options.getBoolean("auto",false)){
                find(term);
            }else if(!options.contains("auto")){
                info.addView(label(host,host.getString(R.string.definition_explain),false));
                info.addView(action(R.string.definition_on,v->{
                    options.edit().putBoolean("auto",true).apply();
                    find(term);
                }));
            }else info.addView(action(R.string.definition_find,v->find(term)));
        }

        void show(WordDefinitions result){
            info.removeAllViews();
            if(result.suggested||!result.title.equalsIgnoreCase(word.text)){
                String title=result.suggested?host.getString(R.string.definition_guess,result.title):result.title;
                info.addView(label(host,title,false));
            }
            String[] senses=result.definition.split("\n\n",2);
            TextView value=label(host,senses[0],false);
            host.themedText(value,Surface.INK,Typeface.NORMAL);
            value.setTextSize(16);
            info.addView(value);
            if(senses.length>1){
                info.addView(action(R.string.definition_more,v->{
                    value.setText(result.definition);
                    v.setVisibility(View.GONE);
                }));
            }
            TextView source=label(host,"",false);
            source.setTextSize(12);
            source.setPadding(0,host.dp(6),0,host.dp(10));
            source.setText(Html.fromHtml("<a href=\""+result.article()+"\">"+host.getString(R.string.definition_source)
                +"</a>  <a href=\"https://creativecommons.org/licenses/by-sa/4.0/\">CC BY-SA 4.0</a>",Html.FROM_HTML_MODE_LEGACY));
            source.setLinkTextColor(host.appearance.accent);
            source.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
            info.addView(source);
            if(result.suggested)info.addView(action(R.string.definition_adjust,v->manual(result.title,false)));
        }

        void manual(String query,boolean offline){
            info.removeAllViews();
            info.addView(label(host,host.getString(offline?R.string.definition_offline:R.string.definition_missing),false));
            LinearLayout row=new LinearLayout(host);
            EditText field=new EditText(host);
            host.themedText(field,Surface.INK,Typeface.NORMAL);
            field.setSingleLine();
            field.setText(query);
            field.setSelectAllOnFocus(true);
            row.addView(field,new LinearLayout.LayoutParams(0,-2,1));
            Runnable search=()->{
                String term=WordDefinitions.term(field.getText().toString());
                if(term.isEmpty())field.setError(host.getString(R.string.definition_russian));
                else find(term);
            };
            row.addView(action(R.string.definition_retry,v->search.run()));
            field.setOnEditorActionListener((v,id,event)->{search.run();return true;});
            info.addView(row);
        }

        void find(String query){
            info.removeAllViews();
            info.addView(label(host,host.getString(R.string.definition_loading),false));
            worker.execute(()->{
                try{
                    WordDefinitions result=WordDefinitions.lookup(query);
                    main.post(()->{
                        try{
                            if(result!=null&&!cache(word,result))return;
                        }catch(JSONException invalid){return;}
                        if(!dialog.isShowing()||host.isDestroyed())return;
                        if(result==null)manual(query,false);
                        else show(result);
                    });
                }catch(java.io.IOException|JSONException|RuntimeException error){
                    main.post(()->{if(dialog.isShowing()&&!host.isDestroyed())manual(query,true);});
                }
            });
        }
    }
}
