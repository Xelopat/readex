package ru.readex.reader;

import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;

final class ReadingDatesDialog {
    static void show(Surface host,String history){
        List<ReadingDates.Period> periods=ReadingDates.periods(history);
        android.app.AlertDialog.Builder dialog=host.dialog().setTitle(R.string.reading_dates)
            .setPositiveButton(R.string.close,null);
        if(periods.isEmpty()){
            dialog.setMessage(R.string.reading_dates_empty).show();
            return;
        }
        DateTimeFormatter format=DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(host.getResources().getConfiguration().getLocales().get(0));
        ScrollView scroll=new ScrollView(host);
        LinearLayout content=new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(host.dp(24),host.dp(8),host.dp(24),host.dp(4));
        scroll.addView(content);
        for(int i=periods.size()-1;i>=0;i--){
            ReadingDates.Period period=periods.get(i);
            if(periods.size()>1){
                TextView heading=new TextView(host);
                host.themedText(heading,Surface.GREEN,Typeface.BOLD);
                heading.setText(i==0?host.getString(R.string.reading_first):host.getString(R.string.reading_repeat,i));
                heading.setPadding(0,host.dp(12),0,host.dp(4));
                content.addView(heading);
            }
            row(host,content,R.string.reading_started,date(format,period.start));
            row(host,content,R.string.reading_ended,period.finished?date(format,period.end):
                    host.getString(R.string.reading_unfinished));
            if(period.days()>0)row(host,content,R.string.reading_days,String.valueOf(period.days()));
        }
        dialog.setView(scroll).show();
    }
    private static String date(DateTimeFormatter format,LocalDate day){
        return day==null?"—":format.format(day);
    }
    private static void row(Surface host,LinearLayout content,int key,String value){
        LinearLayout row=new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0,host.dp(7),0,host.dp(7));
        TextView label=new TextView(host),text=new TextView(host);
        host.themedText(label,Surface.MUTED,Typeface.NORMAL);
        host.themedText(text,Surface.INK,Typeface.BOLD);
        label.setText(key);
        text.setText(value);
        text.setGravity(Gravity.END);
        row.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        row.addView(text,new LinearLayout.LayoutParams(0,-2,1.35f));
        content.addView(row);
    }
}
