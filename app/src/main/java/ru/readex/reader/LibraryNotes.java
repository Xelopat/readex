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

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class LibraryNotes {
    private static final Pattern KEY=Pattern.compile("bookmarks:position:([a-f0-9-]{36})(?::([\\s\\S]+))?");

    static final class Entry {
        final Book book;
        final String group,title,author,entry,note,quote,color,search;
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
            this.search=CatalogRules.normalize(title+" "+author+" "+entry+" "+note+" "+quote);
        }

        String bookLabel(){
            String label=author.isEmpty()?title:title+" — "+author;
            return entry.isEmpty()?label:label+" · "+entry;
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

    static void show(Surface host,List<Entry> entries,Consumer<Entry> opener,Runnable export){
        LinearLayout form=new LinearLayout(host);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(host.dp(18),0,host.dp(18),0);
        EditText search=new EditText(host);
        search.setSingleLine(true);
        search.setHint(R.string.notes_search);
        host.themedText(search,Surface.INK,Typeface.NORMAL);
        form.addView(search,new LinearLayout.LayoutParams(-1,-2));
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
        search.addTextChangedListener(new android.text.TextWatcher(){
            @Override public void beforeTextChanged(CharSequence value,int start,int count,int after){}
            @Override public void onTextChanged(CharSequence value,int start,int before,int count){adapter.filter(value.toString());}
            @Override public void afterTextChanged(android.text.Editable value){}
        });
        form.setFocusableInTouchMode(true);
        form.requestFocus();
        AlertDialog dialog=host.dialog().setTitle(R.string.library_notes).setView(form).setPositiveButton(R.string.done,null)
            .setNeutralButton(R.string.notes_export_markdown,null).create();
        list.setOnItemClickListener((parent,row,index,id)->{
            Entry note=adapter.getItem(index);
            if(note.book!=null){dialog.dismiss();opener.accept(note);}
        });
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(!entries.isEmpty());
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->export.run());
    }

    private static final class NotesAdapter extends BaseAdapter {
        private final Surface host;
        private final List<Entry> all,visible=new ArrayList<>();
        private final TextView empty;

        NotesAdapter(Surface host,List<Entry> all,TextView empty){
            this.host=host;this.all=all;this.empty=empty;
            filter("");
        }
        void filter(String query){
            String[] words=CatalogRules.normalize(query).split("\\s+");
            visible.clear();
            for(Entry entry:all){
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
        private final TextView content,book;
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
            book=new TextView(host);
            book.setMaxLines(2);
            book.setEllipsize(TextUtils.TruncateAt.END);
            book.setTextSize(13);
            host.themedText(book,Surface.MUTED,Typeface.NORMAL);
            lines.addView(book);
        }

        void bind(Entry value){
            marker.setColor(noteColor(value.color));
            String text=value.note.isEmpty()?value.quote:value.quote.isEmpty()?value.note:value.note+"\n"+value.quote;
            content.setText(text);
            String detail=value.bookLabel();
            if(value.unlocated)detail+=" · "+getContext().getString(R.string.transfer_note_unlocated);
            if(value.page>0)detail+=" · "+getContext().getString(R.string.notes_page,value.page);
            if(value.book==null)detail+=" · "+getContext().getString(R.string.notes_book_unavailable);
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
