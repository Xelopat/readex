package ru.readex.reader;

import java.time.LocalDate;

final class LibrarySeason {
    static boolean festive(LocalDate date){
        return date.getMonthValue()==12&&date.getDayOfMonth()>=15;
    }
    static boolean snow(LocalDate date){
        return festive(date)||date.getMonthValue()<=2;
    }
    static int giftYear(LocalDate date){
        if(festive(date))return date.getYear();
        if(date.getMonthValue()==1&&date.getDayOfMonth()<=7)return date.getYear()-1;
        return -1;
    }
}
