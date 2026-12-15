package ru.readex.reader;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

// One pair per reading. "?" means a legacy date is unknown, an empty end
// means this reading is still in progress. Dates use the local day of the event.
final class ReadingDates {
    static final class Period {
        final LocalDate start,end;
        final boolean finished;

        Period(String pair){
            String[] fields=pair.split("/",-1);
            if(fields.length!=2)throw new IllegalArgumentException();
            start=parse(fields[0]);
            finished=!fields[1].isEmpty();
            end=finished?parse(fields[1]):null;
        }
        private static LocalDate parse(String value){
            if("?".equals(value))return null;
            if(value.length()!=10)throw new IllegalArgumentException();
            return LocalDate.parse(value);
        }
        int days(){
            return start==null||end==null||end.isBefore(start)?0:(int)ChronoUnit.DAYS.between(start,end)+1;
        }
    }

    static List<Period> periods(String history){
        List<Period> result=new ArrayList<>();
        if(!history.isEmpty())for(String pair:history.split(";",-1)){
            if(!result.isEmpty()&&!result.get(result.size()-1).finished)throw new IllegalArgumentException();
            result.add(new Period(pair));
        }
        return result;
    }

    static boolean valid(String history){
        if(history.isEmpty()||history.length()>65536)return false;
        try{periods(history);return true;}catch(RuntimeException invalid){return false;}
    }
    static String open(String history,boolean known,boolean read,LocalDate today){
        if(!history.isEmpty())return history;
        return read?"?/?":known?"?/":today+"/";
    }
    static boolean complete(String history){
        return !history.isEmpty()&&!history.endsWith("/");
    }
    static String finish(String history,LocalDate today){
        if(complete(history))return history;
        return (history.isEmpty()?"?/":history)+today;
    }
    static String reread(String history,LocalDate today){
        return complete(history)?history+";"+today+"/":history;
    }
}
