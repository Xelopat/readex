package ru.readex.reader;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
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
    static SharedPreferences storage(android.content.Context context){return context.getSharedPreferences("vocabulary",0);}
    private Vocabulary(Surface host){this(storage(host));}

    static final class Word {
        final String key,text,meaning,definition,normalizedText;
        final long time;
        final JSONArray examples;
        final JSONObject data;

        Word(String key,JSONObject data) throws JSONException{
            this.key=key;
            this.data=data;
            text=data.getString("word");
            normalizedText=CatalogRules.normalize(text);
            definition=data.optString("definition");
            String note=data.optString("meaning");
            // Older cards stored the editable note and the read-only definition separately.
            meaning=data.optBoolean("unified")?note:withResult(note,definition);
            time=data.getLong("time");
            examples=data.getJSONArray("examples");
        }
        String book(int i){return examples.optJSONObject(i).optString("book");}
        String example(int i){return examples.optJSONObject(i).optString("example");}
        String search(){
            StringBuilder result=new StringBuilder(text).append(' ').append(meaning);
            for(int i=0;i<examples.length();i++)result.append(' ').append(book(i)).append(' ').append(example(i));
            return CatalogRules.normalize(result.toString());
        }
    }

    static String key(String word,String language){
        return Locale.forLanguageTag(language).getLanguage()+"|"+word.toLowerCase(Locale.ROOT);
    }

    private Word get(String key) throws JSONException{
        String value=prefs.getString(key,null);
        return value==null?null:new Word(key,new JSONObject(value));
    }

    static String clean(String text){
        return Normalizer.normalize(text,Normalizer.Form.NFC).trim().replaceAll("\\s+"," ");
    }

    static boolean valid(String text){
        return text.length()<=100&&text.codePoints().anyMatch(Character::isLetterOrDigit);
    }

    int save(String text,String language,String example,String book) throws JSONException{
        String word=clean(text);
        if(!valid(word))return R.string.dictionary_short;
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
            String text=clean(passage.getString("text"));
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

    static String withResult(String text,String result){
        result=result.trim();
        if(result.isEmpty()||("\n"+text.trim()+"\n").contains("\n"+result+"\n"))return text;
        return text.trim().isEmpty()?result:text+"\n"+result;
    }

    private static boolean same(Word first,Word second){
        return first.data.optString("id").equals(second.data.optString("id"));
    }

    int saveCard(Word word,String title,String meaning,WordDefinitions result) throws JSONException{
        title=clean(title);
        if(!valid(title))return R.string.dictionary_short;
        String newKey=key(title,word.key.substring(0,word.key.indexOf('|')));
        Word current=get(word.key);
        if(current==null||!same(word,current))return R.string.save_file_failed;
        if(!newKey.equals(word.key)&&prefs.contains(newKey))return R.string.dictionary_conflict;
        current.data.put("word",title).put("meaning",meaning.trim()).put("unified",true);
        if(result!=null)current.data.put("definition",result.definition).put("lemma",result.title).put("suggested",result.suggested);
        else if(!newKey.equals(word.key)){
            current.data.remove("definition");
            current.data.remove("lemma");
            current.data.remove("suggested");
        }
        SharedPreferences.Editor edit=prefs.edit();
        if(!newKey.equals(word.key))edit.remove(word.key);
        edit.putString(newKey,current.data.toString()).apply();
        return 0;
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

    private static GradientDrawable background(Surface host,int color,int radius){
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(host.dp(radius));
        return bg;
    }

    private static TextView section(Surface host,int title){
        TextView view=label(host,host.getString(title),false);
        host.themedText(view,Surface.GREEN,Typeface.BOLD);
        view.setTextSize(13);
        view.setPadding(0,host.dp(16),0,host.dp(6));
        return view;
    }

    static View list(Surface host){
        Vocabulary store=new Vocabulary(host);
        LinearLayout form=column(host);
        EditText search=new EditText(host);
        host.themedText(search,Surface.INK,Typeface.NORMAL);
        search.setHint(R.string.dictionary_search);
        search.setSingleLine();
        search.setTextSize(16);
        search.setBackground(null);
        search.setPadding(host.dp(12),0,0,0);
        android.graphics.drawable.Drawable lens=host.getDrawable(R.drawable.selection_search).mutate();
        lens.setTint(host.appearance.muted);
        search.setCompoundDrawablesRelativeWithIntrinsicBounds(lens,null,null,null);
        search.setCompoundDrawablePadding(host.dp(9));
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        LinearLayout tools=new LinearLayout(host);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setBackground(background(host,host.appearance.control,12));
        tools.addView(search,new LinearLayout.LayoutParams(0,host.dp(48),1));
        ImageButton clear=new ImageButton(host,null,android.R.attr.borderlessButtonStyle);
        clear.setImageResource(R.drawable.library_close);
        clear.setColorFilter(host.appearance.muted);
        clear.setContentDescription(host.getString(R.string.clear_search));
        clear.setOnClickListener(v->search.setText(""));
        tools.addView(clear,new LinearLayout.LayoutParams(host.dp(48),host.dp(48)));
        LinearLayout.LayoutParams searchParams=new LinearLayout.LayoutParams(-1,-2);
        searchParams.setMargins(0,host.dp(6),0,host.dp(4));
        form.addView(tools,searchParams);
        TextView empty=label(host,"",false);
        empty.setGravity(Gravity.CENTER);
        empty.setLineSpacing(0,1.2f);
        empty.setPadding(host.dp(16),host.dp(24),host.dp(16),host.dp(16));
        FrameLayout results=new FrameLayout(host);
        form.addView(results,new LinearLayout.LayoutParams(-1,host.dp(Math.max(100,Math.min(380,
            host.getResources().getConfiguration().screenHeightDp/2)))));
        ListView list=new ListView(host);
        results.addView(list,-1,-1);
        results.addView(empty,-1,-2);
        list.setDivider(new android.graphics.drawable.ColorDrawable(host.appearance.line));
        list.setDividerHeight(1);
        list.setEmptyView(empty);
        class Words extends BaseAdapter {
            List<Word> words;
            final List<Word> visible=new ArrayList<>();
            void reload(){words=store.all();filter();}
            void filter(){
                String query=CatalogRules.normalize(search.getText().toString().trim());
                clear.setVisibility(search.length()==0?View.GONE:View.VISIBLE);
                visible.clear();
                for(Word word:words)if(query.isEmpty()||word.search().contains(query))visible.add(word);
                empty.setText(words.isEmpty()?R.string.dictionary_empty:R.string.dictionary_none);
                if(!query.isEmpty())visible.sort(Comparator.comparingInt(w->{
                    String term=w.normalizedText;
                    return term.equals(query)?0:term.startsWith(query)?1:term.contains(query)?2:3;
                }));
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
                    row.setPadding(host.dp(3),host.dp(12),host.dp(3),host.dp(12));
                    TextView heading=label(host,"",true);
                    heading.setTextSize(18);
                    row.addView(heading);
                    TextView sub=label(host,"",false);
                    sub.setMaxLines(2);
                    sub.setEllipsize(TextUtils.TruncateAt.END);
                    sub.setPadding(0,host.dp(3),0,host.dp(3));
                    row.addView(sub);
                    TextView book=label(host,"",false);
                    host.themedText(book,Surface.GREEN,Typeface.NORMAL);
                    book.setTextSize(12);
                    book.setSingleLine();
                    book.setEllipsize(TextUtils.TruncateAt.END);
                    row.addView(book);
                }
                ((TextView)row.getChildAt(0)).setText(word.text);
                int last=word.examples.length()-1;
                TextView sub=(TextView)row.getChildAt(1),source=(TextView)row.getChildAt(2);
                sub.setText(!word.meaning.isEmpty()?word.meaning:last<0?"":marked(word.example(last),word.text));
                sub.setVisibility(sub.length()==0?View.GONE:View.VISIBLE);
                source.setText(last<0?"":word.book(last));
                source.setVisibility(source.length()==0?View.GONE:View.VISIBLE);
                return row;
            }
        }
        Words adapter=new Words();
        adapter.reload();
        list.setAdapter(adapter);
        // Refresh the list when a card is saved or deleted.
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

    private static void example(Surface host,LinearLayout parent,Word word,int i){
        LinearLayout block=new LinearLayout(host);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setBackground(background(host,host.appearance.control,12));
        block.setPadding(host.dp(14),host.dp(12),host.dp(14),host.dp(12));
        if(!word.example(i).isEmpty()){
            TextView excerpt=label(host,"",false);
            excerpt.setText(marked(word.example(i),word.text));
            host.themedText(excerpt,Surface.INK,Typeface.NORMAL);
            excerpt.setTextSize(16);
            excerpt.setLineSpacing(0,1.14f);
            excerpt.setTextIsSelectable(true);
            block.addView(excerpt);
        }
        if(!word.book(i).isEmpty()){
            TextView source=label(host,word.book(i),false);
            source.setTextSize(13);
            if(block.getChildCount()>0)source.setPadding(0,host.dp(8),0,0);
            block.addView(source);
        }
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
        params.bottomMargin=host.dp(6);
        if(block.getChildCount()>0)parent.addView(block,params);
    }

    private void card(Surface host,Word word,boolean quick){
        LinearLayout form=column(host);
        ScrollView scroll=new ScrollView(host);
        scroll.addView(form);
        LinearLayout header=new LinearLayout(host);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0,host.dp(10),0,host.dp(8));
        EditText heading=new EditText(host);
        host.themedText(heading,Surface.INK,Typeface.BOLD);
        heading.setText(word.text);
        heading.setHint(R.string.dictionary_word);
        heading.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        heading.setHorizontallyScrolling(false);
        heading.setMaxLines(Integer.MAX_VALUE);
        heading.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NEXT);
        heading.setMinHeight(host.dp(48));
        heading.setPadding(0,host.dp(6),0,host.dp(6));
        heading.setBackgroundTintList(new android.content.res.ColorStateList(
            new int[][]{{android.R.attr.state_focused},{}},new int[]{host.appearance.accent,host.appearance.muted}));
        heading.setTextSize(24);
        header.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        form.addView(header);
        EditText note=new EditText(host);
        note.setHint(R.string.dictionary_note_hint);
        note.setText(word.meaning);
        note.setTextSize(16);
        note.setMinLines(2);
        note.setGravity(Gravity.TOP|Gravity.START);
        note.setPadding(host.dp(12),host.dp(10),host.dp(12),host.dp(10));
        GradientDrawable border=background(host,0,10);
        border.setStroke(host.dp(1),host.appearance.line);
        note.setBackground(border);
        host.themedText(note,Surface.INK,Typeface.NORMAL);
        form.addView(note);
        LinearLayout info=new LinearLayout(host);
        info.setOrientation(LinearLayout.VERTICAL);
        form.addView(info);
        DefinitionPanel panel=new DefinitionPanel(host,word,info,heading,note);
        panel.setup(header);
        int last=word.examples.length()-1;
        if(last>=0&&(last>0||!word.example(last).isEmpty()||!word.book(last).isEmpty())){
            form.addView(section(host,R.string.dictionary_context));
            example(host,form,word,last);
            if(last>0){
                TextView more=label(host,host.getString(R.string.dictionary_examples_more,last),false);
                host.themedText(more,Surface.GREEN,Typeface.BOLD);
                more.setMinHeight(host.dp(44));
                more.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout earlier=new LinearLayout(host);
                earlier.setOrientation(LinearLayout.VERTICAL);
                earlier.setVisibility(View.GONE);
                more.setOnClickListener(v->{
                    boolean expand=earlier.getVisibility()!=View.VISIBLE;
                    if(expand&&earlier.getChildCount()==0)
                        for(int i=last-1;i>=0;i--)example(host,earlier,word,i);
                    earlier.setVisibility(expand?View.VISIBLE:View.GONE);
                    more.setText(expand?host.getString(R.string.dictionary_collapse):
                        host.getString(R.string.dictionary_examples_more,last));
                });
                form.addView(more);
                form.addView(earlier);
            }
        }
        AlertDialog.Builder builder=host.dialog().setView(scroll)
            .setPositiveButton(quick?R.string.done:R.string.save,null)
            .setNeutralButton(quick?R.string.dictionary:R.string.delete,null);
        if(!quick)builder.setNegativeButton(R.string.cancel,null);
        AlertDialog dialog=builder.create();
        form.requestFocus();
        dialog.show();
        View.OnClickListener save=v->{
            int error;
            try{error=saveCard(word,panel.title(),note.getText().toString(),panel.source);}
            catch(JSONException invalid){error=R.string.save_file_failed;}
            if(error!=0){
                heading.setError(host.getString(error));
                heading.requestFocus();
                return;
            }
            dialog.dismiss();
            if(v==dialog.getButton(AlertDialog.BUTTON_NEUTRAL))
                host.dialog().setTitle(R.string.dictionary).setView(list(host)).setPositiveButton(R.string.done,null).show();
        };
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(save);
        if(quick){
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(save);
            dialog.setOnCancelListener(d->{
                try{
                    int error=saveCard(word,panel.title(),note.getText().toString(),panel.source);
                    if(error!=0){
                        saveCard(word,word.text,note.getText().toString(),null);
                        Toast.makeText(host,error,Toast.LENGTH_SHORT).show();
                    }
                }catch(JSONException invalid){Toast.makeText(host,R.string.save_file_failed,Toast.LENGTH_SHORT).show();}
            });
        }
        if(!quick)dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->
            host.dialog().setMessage(host.getString(R.string.delete_custom_item,word.text))
                .setNegativeButton(R.string.cancel,null)
                .setPositiveButton(R.string.delete,(d,i)->{delete(word);dialog.dismiss();}).show());
    }

    private static final class DefinitionPanel {
        final Surface host;
        final Word word;
        final LinearLayout info;
        final EditText heading,note;
        WordDefinitions source;
        boolean loading;
        int revision;

        DefinitionPanel(Surface host,Word word,LinearLayout info,EditText heading,EditText note){
            this.host=host;
            this.word=word;
            this.info=info;
            this.heading=heading;
            this.note=note;
            if(!word.definition.isEmpty())
                source=new WordDefinitions(word.data.optString("lemma",word.text),word.definition,word.data.optBoolean("suggested"));
        }

        ImageButton icon(LinearLayout header,int drawable,int title,Runnable run){
            ImageButton button=new ImageButton(host);
            button.setImageResource(drawable);
            button.setColorFilter(host.appearance.accent);
            button.setContentDescription(host.getString(title));
            button.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(host.appearance.pressed),null,background(host,0xff000000,24)));
            button.setOnClickListener(v->run.run());
            header.addView(button,new LinearLayout.LayoutParams(host.dp(48),host.dp(48)));
            return button;
        }

        String title(){return clean(heading.getText().toString());}

        boolean validTitle(){
            if(valid(title()))return true;
            heading.setError(host.getString(R.string.dictionary_short));
            heading.requestFocus();
            return false;
        }

        void setup(LinearLayout header){
            ImageButton search=icon(header,R.drawable.selection_search,R.string.definition_find,()->{
                if(loading||!validTitle())return;
                String term=WordDefinitions.term(title());
                if(term.isEmpty())new TextActions(host).searchWord(title());
                else if(source==null)find(term);
                else insert(source.definition);
            });
            ImageButton translate=icon(header,R.drawable.selection_translate,R.string.text_selection_translate,()->translate(false));
            translate.setOnLongClickListener(v->{translate(true);return true;});
            Runnable refresh=()->{
                int action=WordDefinitions.term(title()).isEmpty()?R.string.text_selection_web:R.string.definition_find;
                search.setContentDescription(host.getString(action));
                search.setTooltipText(host.getString(action));
                showSource();
            };
            heading.addTextChangedListener(new TextWatcher(){
                public void beforeTextChanged(CharSequence value,int start,int count,int after){}
                public void onTextChanged(CharSequence value,int start,int before,int count){}
                public void afterTextChanged(Editable value){
                    revision++;
                    loading=false;
                    source=title().equalsIgnoreCase(word.text)&&!word.definition.isEmpty()
                        ?new WordDefinitions(word.data.optString("lemma",word.text),word.definition,word.data.optBoolean("suggested")):null;
                    refresh.run();
                }
            });
            refresh.run();
        }

        void translate(boolean choose){
            if(loading||!validTitle())return;
            String text=title();
            String pair=WordDefinitions.translationPair(text,word.key.substring(0,word.key.indexOf('|')));
            int request=revision;
            Runnable external=()->new TextActions(host).translateWord(text,result->{
                if(request==revision&&!text.equalsIgnoreCase(result.trim()))insert(result);
            });
            if(pair.isEmpty()){external.run();return;}
            SharedPreferences prefs=host.getSharedPreferences("dictionary-translation",0);
            if(!choose&&prefs.getBoolean("mymemory",false)){
                translateOnline(text,pair,external);
                return;
            }
            String direction=pair.replace("|"," → ").toUpperCase(Locale.ROOT);
            host.dialog().setTitle(host.getString(R.string.dictionary_translate,direction))
                .setMessage(R.string.dictionary_online_info)
                .setPositiveButton(R.string.text_selection_translate,(d,i)->{
                    prefs.edit().putBoolean("mymemory",true).apply();
                    translateOnline(text,pair,external);
                })
                .setNeutralButton(R.string.dictionary_external,(d,i)->{
                    prefs.edit().remove("mymemory").apply();
                    external.run();
                })
                .setNegativeButton(R.string.cancel,null).show();
        }

        void translateOnline(String text,String pair,Runnable external){
            int request=revision;
            loading=true;
            info.removeAllViews();
            info.addView(label(host,host.getString(R.string.dictionary_translating),false));
            worker.execute(()->{
                String value;
                try{value=WordDefinitions.translate(text,pair);}
                catch(java.io.IOException|JSONException|RuntimeException failure){value=null;}
                String translation=value;
                main.post(()->{
                    if(!active()||revision!=request)return;
                    loading=false;
                    showSource();
                    if(translation!=null)insert(translation);
                    else host.dialog().setMessage(R.string.dictionary_translation_failed)
                        .setPositiveButton(R.string.dictionary_external,(d,i)->external.run())
                        .setNegativeButton(R.string.cancel,null).show();
                });
            });
        }
        boolean active(){
            return note.isAttachedToWindow()&&!host.isFinishing()&&!host.isDestroyed();
        }

        void insert(String result){
            if(!active())return;
            String before=note.getText().toString();
            String after=withResult(before,result);
            if(!after.equals(before))note.getText().replace(0,before.length(),after);
        }

        void showSource(){
            info.removeAllViews();
            if(source==null)return;
            if(source.suggested||!source.title.equalsIgnoreCase(title())){
                String title=source.suggested?host.getString(R.string.definition_guess,source.title):source.title;
                info.addView(label(host,title,false));
            }
            TextView credit=label(host,"",false);
            credit.setTextSize(12);
            credit.setPadding(0,host.dp(6),0,0);
            credit.setText(Html.fromHtml("<a href=\""+source.article()+"\">"+host.getString(R.string.definition_source)
                +"</a>  <a href=\"https://creativecommons.org/licenses/by-sa/4.0/\">CC BY-SA 4.0</a>",Html.FROM_HTML_MODE_LEGACY));
            credit.setLinkTextColor(host.appearance.accent);
            credit.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
            info.addView(credit);
            if(source.suggested){
                TextView adjust=label(host,host.getString(R.string.definition_adjust),false);
                host.themedText(adjust,Surface.GREEN,Typeface.BOLD);
                adjust.setGravity(Gravity.CENTER_VERTICAL);
                adjust.setMinHeight(host.dp(48));
                adjust.setOnClickListener(v->{if(!loading)manual(source.title);});
                info.addView(adjust);
            }
        }

        void manual(String query){
            LinearLayout form=column(host);
            EditText field=new EditText(host);
            host.themedText(field,Surface.INK,Typeface.NORMAL);
            field.setSingleLine();
            field.setText(query);
            field.setSelectAllOnFocus(true);
            form.addView(field);
            AlertDialog dialog=host.dialog().setTitle(R.string.definition_adjust).setMessage(R.string.definition_missing)
                .setView(form).setPositiveButton(R.string.definition_retry,null).setNegativeButton(R.string.cancel,null).show();
            Runnable search=()->{
                String term=WordDefinitions.term(field.getText().toString());
                if(term.isEmpty())field.setError(host.getString(R.string.definition_russian));
                else{dialog.dismiss();find(term);}
            };
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->search.run());
            field.setOnEditorActionListener((v,id,event)->{search.run();return true;});
        }

        void find(String query){
            int request=revision;
            loading=true;
            info.removeAllViews();
            info.addView(label(host,host.getString(R.string.definition_loading),false));
            worker.execute(()->{
                try{
                    WordDefinitions result=WordDefinitions.lookup(query);
                    main.post(()->{
                        if(!active()||revision!=request)return;
                        loading=false;
                        if(result!=null){
                            if(source!=null&&source.suggested){
                                String current=note.getText().toString();
                                if(current.equals(source.definition)||current.endsWith("\n"+source.definition))
                                    note.getText().delete(current.length()-source.definition.length(),current.length());
                            }
                            source=result;
                            insert(result.definition);
                        }
                        showSource();
                        if(result==null)manual(query);
                    });
                }catch(java.io.IOException|JSONException|RuntimeException error){
                    main.post(()->{
                        if(!active()||revision!=request)return;
                        loading=false;
                        showSource();
                        Toast.makeText(host,R.string.definition_offline,Toast.LENGTH_SHORT).show();
                    });
                }
            });
        }
    }
}
