package ru.readex.reader;

import android.app.AlertDialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.CheckedTextView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Button;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class LibraryNotes {
    private static final Pattern KEY=Pattern.compile("bookmarks:position:([a-f0-9-]{36})(?::([\\s\\S]+))?");

    static final class Entry {
        final Book book;
        final String group,title,author,entry,note,quote,color,search;
        final Map<String,String> tags=new LinkedHashMap<>();
        final String labels;
        final JSONObject position;
        final int page;
        final boolean unlocated;

        Entry(Book book,String group,String entry,JSONObject value,String unknownTitle) throws JSONException {
            this.book=book;
            this.group=group;
            this.entry=entry;
            this.title=book!=null?book.displayTitle():value.optString("bookTitle",unknownTitle);
            this.author=book!=null?book.author:value.optString("bookAuthor","");
            this.note=value.optString("note","").trim();
            this.quote=value.optString("quote","").trim();
            this.color=value.optString("color","yellow");
            this.page=value.optInt("page",0);
            this.position=value.getJSONObject("position");
            this.unlocated=value.has("unlocated");
            JSONArray raw=value.optJSONArray("tags");
            if(raw!=null)for(int i=0;i<raw.length();i++){
                if(!(raw.opt(i) instanceof String))continue;
                String name=raw.optString(i).trim().replaceFirst("^#+","").trim().replaceAll("\\s+"," ");
                if(!name.isEmpty())tags.putIfAbsent(CatalogRules.normalize(name),name);
            }
            labels=tags.isEmpty()?"":"#"+String.join("  #",tags.values());
            this.search=CatalogRules.normalize(title+" "+author+" "+entry+" "+note+" "+quote+" "+labels);
        }

        String excerpt(){
            return note.isEmpty()?quote:quote.isEmpty()?note:note+"\n"+quote;
        }

        String bookLabel(){
            String label=author.isEmpty()?title:title+" — "+author;
            return entry.isEmpty()?label:label+" — "+entry;
        }

        String target() throws JSONException {
            JSONObject target=new JSONObject().put("entry",entry);
            if(!unlocated)target.put("position",position);
            return target.toString();
        }
    }

    static List<Entry> read(JSONObject records,Map<String,Book> books,String unknownTitle) throws JSONException {
        List<Entry> result=new ArrayList<>();
        for(Iterator<String> keys=records.keys();keys.hasNext();){
            String key=keys.next();
            Matcher parsed=KEY.matcher(key);
            if(!parsed.matches())continue;
            Book book=books.get(parsed.group(1));
            String entry=parsed.group(2)==null?"":parsed.group(2);
            JSONArray notes=records.getJSONArray(key);
            for(int i=0;i<notes.length();i++)result.add(new Entry(book,key,entry,notes.getJSONObject(i),unknownTitle));
        }
        result.sort(Comparator.comparing((Entry note)->CatalogRules.normalize(note.bookLabel())).thenComparing(note->note.group));
        return result;
    }

    static void show(Surface host,Consumer<Consumer<List<Entry>>> load,Consumer<Entry> opener,BiConsumer<List<Entry>,Boolean> export){
        LinearLayout content=new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        LinearLayout tabs=new LinearLayout(host);
        tabs.setPadding(host.dp(14),host.dp(10),host.dp(14),host.dp(4));
        content.addView(tabs);
        List<Entry> entries=new ArrayList<>();
        LinearLayout form=new LinearLayout(host);
        content.addView(form);
        View words=Vocabulary.list(host);
        content.addView(words);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(host.dp(18),0,host.dp(18),0);
        EditText search=new EditText(host);
        search.setSingleLine(true);
        search.setHint(R.string.notes_search);
        host.themedText(search,Surface.INK,Typeface.NORMAL);
        LinearLayout searchRow=new LinearLayout(host);
        searchRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        form.addView(searchRow);
        searchRow.addView(search,new LinearLayout.LayoutParams(0,-2,1));
        TextView tagButton=new TextView(host);
        tagButton.setVisibility(View.GONE);
        tagButton.setGravity(android.view.Gravity.CENTER);
        tagButton.setMaxLines(1);
        tagButton.setEllipsize(TextUtils.TruncateAt.END);
        tagButton.setMaxWidth(host.dp(118));
        tagButton.setMinHeight(host.dp(46));
        tagButton.setPadding(host.dp(8),0,host.dp(4),0);
        host.themedText(tagButton,Surface.GREEN,Typeface.BOLD);
        tagButton.setText(R.string.note_tags_button);
        searchRow.addView(tagButton,new LinearLayout.LayoutParams(-2,-2));
        FrameLayout results=new FrameLayout(host);
        int height=Math.max(100,Math.min(380,host.getResources().getConfiguration().screenHeightDp/2));
        form.addView(results,new LinearLayout.LayoutParams(-1,host.dp(height)));
        ListView list=new ListView(host);
        results.addView(list,new FrameLayout.LayoutParams(-1,-1));
        TextView empty=new TextView(host);
        empty.setPadding(host.dp(8),host.dp(20),host.dp(8),0);
        host.themedText(empty,Surface.MUTED,Typeface.NORMAL);
        results.addView(empty,new FrameLayout.LayoutParams(-1,-2));
        list.setEmptyView(empty);
        NotesAdapter adapter=new NotesAdapter(host,entries,empty);
        list.setAdapter(adapter);
        Map<String,String> tags=new LinkedHashMap<>();
        tagButton.setOnClickListener(v->{
            if(!adapter.tag.isEmpty()){
                adapter.tag="";
                tagButton.setText(R.string.note_tags_button);
                adapter.filter(search.getText().toString());
                list.setSelection(0);
                return;
            }
            List<String> keys=new ArrayList<>(tags.keySet());
            keys.sort(String::compareTo);
            String[] labels=new String[keys.size()];
            for(int i=0;i<labels.length;i++)labels[i]=tags.get(keys.get(i));
            host.dialog().setTitle(R.string.note_tags)
                .setItems(labels,(d,i)->{
                    adapter.tag=keys.get(i);
                    tagButton.setText("#"+labels[i]+"  ×");
                    adapter.filter(search.getText().toString());
                    list.setSelection(0);
                }).setNegativeButton(R.string.cancel,null).show();
        });
        search.addTextChangedListener(new android.text.TextWatcher(){
            @Override public void beforeTextChanged(CharSequence value,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence value,int start,int before,int count){adapter.filter(value.toString());}
            @Override public void afterTextChanged(android.text.Editable value){}
        });
        form.setFocusableInTouchMode(true);
        form.requestFocus();
        AlertDialog dialog=host.dialog().setView(content).setPositiveButton(R.string.done,null)
            .setNeutralButton(R.string.notes_export,null).create();
        list.setOnItemClickListener((parent,row,index,id)->{
            Entry note=adapter.getItem(index);
            if(note.book!=null){dialog.dismiss();opener.accept(note);}
        });
        dialog.show();
        Button send=dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        send.setEnabled(false);
        int[] titles={R.string.library_notes,R.string.dictionary};
        android.content.SharedPreferences prefs=host.getSharedPreferences("collection-view",0);
        boolean[] requested={false};
        Consumer<Boolean> select=dictionary->{
            form.setVisibility(dictionary?View.GONE:View.VISIBLE);
            words.setVisibility(dictionary?View.VISIBLE:View.GONE);
            send.setVisibility(dictionary?View.GONE:View.VISIBLE);
            (dictionary?words:form).requestFocus();
            for(int i=0;i<tabs.getChildCount();i++){
                TextView tab=(TextView)tabs.getChildAt(i);
                boolean active=dictionary==(i==1);
                tab.setSelected(active);
                GradientDrawable bg=new GradientDrawable();
                bg.setCornerRadius(host.dp(12));
                bg.setColor(active?host.appearance.control:0);
                tab.setBackground(bg);
                tab.setTextColor(active?host.appearance.accent:host.appearance.ink);
            }
            if(!dictionary&&!requested[0]){
                requested[0]=true;
                empty.setText("");
                load.accept(notes->{
                    if(!dialog.isShowing())return;
                    entries.addAll(notes);
                    for(Entry item:notes)item.tags.forEach(tags::putIfAbsent);
                    tagButton.setVisibility(tags.isEmpty()?View.GONE:View.VISIBLE);
                    adapter.filter(search.getText().toString());
                });
            }
        };
        for(int title:titles){
            TextView tab=new TextView(host);
            tab.setGravity(android.view.Gravity.CENTER);
            tab.setText(title);
            tab.setMinHeight(host.dp(48));
            tab.setTextSize(15);
            tab.setTypeface(host.appearance.typeface,Typeface.BOLD);
            boolean dictionary=title==R.string.dictionary;
            tab.setOnClickListener(v->{
                prefs.edit().putBoolean("words",dictionary).apply();
                select.accept(dictionary);
            });
            tabs.addView(tab,new LinearLayout.LayoutParams(0,-2,dictionary?1f:1.4f));
        }
        adapter.registerDataSetObserver(new android.database.DataSetObserver(){
            @Override public void onChanged(){dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(adapter.getCount()>0);}
        });
        select.accept(prefs.getBoolean("words",false));
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{
            chooseExport(host,new ArrayList<>(adapter.visible),export);
        });
    }

    private static void chooseExport(Surface host,List<Entry> entries,BiConsumer<List<Entry>,Boolean> export){
        LinearLayout form=new LinearLayout(host);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(host.dp(16),0,host.dp(16),0);
        RadioGroup formats=new RadioGroup(host);
        formats.setOrientation(LinearLayout.HORIZONTAL);
        RadioButton markdown=new RadioButton(host),plain=new RadioButton(host);
        markdown.setId(View.generateViewId());
        plain.setId(View.generateViewId());
        markdown.setText("Markdown");
        plain.setText("TXT");
        formats.addView(markdown);
        formats.addView(plain);
        for(RadioButton option:new RadioButton[]{markdown,plain}){
            option.setMinHeight(host.dp(48));
            option.setPaddingRelative(host.dp(6),0,host.dp(14),0);
            option.setButtonTintList(android.content.res.ColorStateList.valueOf(host.appearance.accent));
        }
        formats.check(markdown.getId());
        form.addView(formats);
        LinearLayout bar=new LinearLayout(host);
        bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView count=new TextView(host);
        host.themedText(count,Surface.INK,Typeface.NORMAL);
        bar.addView(count,new LinearLayout.LayoutParams(0,-2,1));
        Button all=new Button(host,null,android.R.attr.borderlessButtonStyle);
        all.setAllCaps(false);
        bar.addView(all);
        form.addView(bar);
        ListView list=new ListView(host);
        int height=Math.max(100,Math.min(380,host.getResources().getConfiguration().screenHeightDp-340));
        form.addView(list,new LinearLayout.LayoutParams(-1,host.dp(height)));
        ExportAdapter adapter=new ExportAdapter(host,entries);
        list.setAdapter(adapter);
        AlertDialog dialog=host.dialog().setTitle(R.string.notes_export_title).setView(form)
            .setNegativeButton(R.string.cancel,null)
            .setPositiveButton(R.string.save,(d,w)->{
                List<Entry> selected=new ArrayList<>(entries);
                selected.retainAll(adapter.selected);
                if(!selected.isEmpty())export.accept(selected,markdown.isChecked());
            }).create();
        dialog.show();
        Runnable refresh=()->{
            int n=adapter.selected.size();
            count.setText(host.getString(R.string.notes_selected,n,entries.size()));
            all.setText(n==entries.size()?R.string.unselect_all:R.string.select_all);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(n>0);
            adapter.notifyDataSetChanged();
        };
        all.setOnClickListener(v->{adapter.toggle(entries);refresh.run();});
        list.setOnItemClickListener((parent,view,index,id)->{adapter.toggle(adapter.getItem(index));refresh.run();});
        refresh.run();
    }

    private static final class ExportAdapter extends BaseAdapter {
        final Set<Entry> selected=new HashSet<>();
        final List<List<Entry>> rows=new ArrayList<>();
        final Set<Integer> headers=new HashSet<>();
        final Surface host;

        ExportAdapter(Surface host,List<Entry> entries){
            this.host=host;
            selected.addAll(entries);
            Map<String,List<Entry>> groups=new LinkedHashMap<>();
            for(Entry entry:entries)groups.computeIfAbsent(entry.group,k->new ArrayList<>()).add(entry);
            for(List<Entry> group:groups.values()){
                headers.add(rows.size());
                rows.add(group);
                for(Entry note:group)rows.add(java.util.Collections.singletonList(note));
            }
        }
        void toggle(List<Entry> items){
            if(selected.containsAll(items))selected.removeAll(items);else selected.addAll(items);
        }
        @Override public int getCount(){return rows.size();}
        @Override public List<Entry> getItem(int position){return rows.get(position);}
        @Override public long getItemId(int position){return position;}
        @Override public View getView(int index,View converted,ViewGroup parent){
            boolean header=headers.contains(index);
            List<Entry> group=getItem(index);
            Entry entry=group.get(0);
            CheckedTextView row=converted instanceof CheckedTextView?(CheckedTextView)converted:new CheckedTextView(host);
            boolean checked=selected.containsAll(group);
            row.setCheckMarkDrawable(checked?R.drawable.library_checked:R.drawable.library_unchecked);
            row.setCheckMarkTintList(android.content.res.ColorStateList.valueOf(host.appearance.accent));
            row.setChecked(checked);
            row.setMaxLines(header?2:4);
            row.setEllipsize(TextUtils.TruncateAt.END);
            row.setMinHeight(host.dp(48));
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPaddingRelative(host.dp(header?0:18),host.dp(8),host.dp(6),host.dp(8));
            row.setTextSize(header?16:15);
            host.themedText(row,header?Surface.GREEN:Surface.INK,header?Typeface.BOLD:Typeface.NORMAL);
            if(header){
                int n=0;
                for(Entry note:group)if(selected.contains(note))n++;
                row.setText(entry.bookLabel()+"  —  "+n+"/"+group.size());
            }else row.setText((entry.excerpt()+(entry.tags.isEmpty()?"":"\n"+entry.labels)).trim());
            return row;
        }
    }

    private static final class NotesAdapter extends BaseAdapter {
        private final Surface host;
        private final List<Entry> all,visible=new ArrayList<>();
        private final TextView empty;
        private String tag="";

        NotesAdapter(Surface host,List<Entry> all,TextView empty){
            this.host=host;this.all=all;this.empty=empty;
            filter("");
        }
        void filter(String query){
            String[] words=CatalogRules.normalize(query).split("\\s+");
            visible.clear();
            for(Entry entry:all){
                if(!tag.isEmpty()&&!entry.tags.containsKey(tag))continue;
                boolean matches=true;
                for(String word:words)if(!entry.search.contains(word)){matches=false;break;}
                if(matches)visible.add(entry);
            }
            empty.setText(all.isEmpty()?R.string.notes_empty:R.string.notes_no_results);
            notifyDataSetChanged();
        }
        @Override public int getCount(){return visible.size();}
        @Override public Entry getItem(int position){return visible.get(position);}
        @Override public long getItemId(int position){return position;}
        @Override public boolean areAllItemsEnabled(){return false;}
        @Override public boolean isEnabled(int position){return getItem(position).book!=null;}
        @Override public View getView(int index,View converted,ViewGroup parent){
            Row row=converted instanceof Row?(Row)converted:new Row(host);
            row.bind(getItem(index));
            return row;
        }
    }

    private static final class Row extends LinearLayout {
        private final TextView content,book,labels;
        private final GradientDrawable marker=new GradientDrawable();

        Row(Surface host){
            super(host);
            setPadding(0,host.dp(8),0,host.dp(8));
            View stripe=new View(host);
            marker.setCornerRadius(host.dp(2));
            stripe.setBackground(marker);
            LinearLayout.LayoutParams bar=new LinearLayout.LayoutParams(host.dp(4),-1);
            bar.setMarginEnd(host.dp(10));
            addView(stripe,bar);
            LinearLayout lines=new LinearLayout(host);
            lines.setOrientation(VERTICAL);
            addView(lines,new LinearLayout.LayoutParams(0,-2,1));
            content=new TextView(host);
            content.setMaxLines(5);
            content.setEllipsize(TextUtils.TruncateAt.END);
            content.setTextSize(15);
            host.themedText(content,Surface.INK,Typeface.NORMAL);
            lines.addView(content);
            labels=new TextView(host);
            labels.setSingleLine(true);
            labels.setEllipsize(TextUtils.TruncateAt.END);
            labels.setTextSize(13);
            host.themedText(labels,Surface.GREEN,Typeface.NORMAL);
            lines.addView(labels);
            book=new TextView(host);
            book.setMaxLines(2);
            book.setEllipsize(TextUtils.TruncateAt.END);
            book.setTextSize(13);
            host.themedText(book,Surface.MUTED,Typeface.NORMAL);
            lines.addView(book);
        }

        void bind(Entry value){
            marker.setColor(noteColor(value.color));
            String text=value.excerpt();
            content.setVisibility(text.isEmpty()?GONE:VISIBLE);
            content.setText(text);
            labels.setText(value.labels);
            labels.setVisibility(value.tags.isEmpty()?GONE:VISIBLE);
            String detail=value.bookLabel();
            if(value.unlocated)detail+=" — "+getContext().getString(R.string.transfer_note_unlocated);
            if(value.book==null)detail+=" — "+getContext().getString(R.string.notes_book_unavailable);
            book.setText(detail);
        }
    }

    private static int noteColor(String color){
        switch(color){
            case "green":return 0xff56a65d;
            case "blue":return 0xff49a6d3;
            case "pink":return 0xffdc7195;
            case "purple":return 0xffa584de;
            default:return 0xffe8a226;
        }
    }

    static String plainText(List<Entry> notes,String title){
        StringBuilder text=new StringBuilder(title).append("\n\n");
        String group=null;
        for(Entry note:notes){
            if(!note.group.equals(group)){
                text.append(note.bookLabel().replace('\n',' ').replace('\r',' ')).append("\n\n");
                group=note.group;
            }
            if(!note.quote.isEmpty())text.append('“').append(note.quote).append("”\n");
            if(!note.note.isEmpty())text.append(note.note).append('\n');
            if(!note.tags.isEmpty())text.append(note.labels).append('\n');
            text.append('\n');
        }
        return text.toString();
    }

    static String markdown(List<Entry> notes,String title){
        StringBuilder text=new StringBuilder("# ").append(escape(title)).append("\n\n");
        String group=null;
        for(Entry note:notes){
            if(!note.group.equals(group)){
                text.append("## ").append(escape(note.bookLabel().replace('\n',' ').replace('\r',' '))).append("\n\n");
                group=note.group;
            }
            if(!note.quote.isEmpty())text.append("> ").append(escape(note.quote).replace("\n","\n> ")).append("\n\n");
            if(!note.note.isEmpty())text.append(escape(note.note)).append("\n\n");
            if(!note.tags.isEmpty())text.append(escape(note.labels)).append("\n\n");
        }
        return text.toString();
    }

    private static String escape(String text){
        String input=text.replace("\r\n","\n").replace('\r','\n');
        StringBuilder plain=new StringBuilder(input.length());
        for(int i=0;i<input.length();i++){
            char character=input.charAt(i);
            switch(character){
                case '&':plain.append("&amp;");break;
                case '<':plain.append("&lt;");break;
                case '>':plain.append("&gt;");break;
                default:
                    if("\\`*_{}[]#!|+-".indexOf(character)>=0)plain.append('\\');
                    plain.append(character);
            }
        }
        return plain.toString();
    }
}
