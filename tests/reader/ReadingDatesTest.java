package ru.readex.reader;

import java.time.LocalDate;
import java.util.List;

public class ReadingDatesTest {
    private static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args){
        LocalDate first=LocalDate.of(2024,2,28),last=first.plusDays(2);
        String opened=ReadingDates.open("",false,false,first);
        check(ReadingDates.open(opened,true,false,last).equals(opened));
        String completed=ReadingDates.finish(opened,last);
        check(ReadingDates.finish(completed,last.plusDays(1)).equals(completed));
        check(ReadingDates.open(completed,true,true,last.plusDays(2)).equals(completed));
        String next=ReadingDates.reread(completed,last);
        check(ReadingDates.reread(next,last.plusDays(1)).equals(next));
        String history=ReadingDates.finish(next,last);
        check(ReadingDates.valid(history));
        List<ReadingDates.Period> periods=ReadingDates.periods(history);
        check(periods.size()==2&&periods.get(0).days()==3&&periods.get(1).days()==1);
        check(ReadingDates.periods(ReadingDates.finish("",last)).get(0).start==null);
        check(ReadingDates.open("",true,false,first).equals("?/"));
        check(ReadingDates.finish(ReadingDates.open("",true,true,first),last).equals("?/?"));
        check(ReadingDates.periods("2024-12-01/2024-11-30").get(0).days()==0);
        for(String invalid:new String[]{"","bad","2024-02-31/","?/;?/","?/?;","/2024-01-01","?/?/?"})
            check(!ReadingDates.valid(invalid));
        System.out.println("Reading dates passed");
    }
}
