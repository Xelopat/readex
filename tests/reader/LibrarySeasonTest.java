package ru.readex.reader;

import java.time.LocalDate;
public final class LibrarySeasonTest {
    private static void check(String iso,boolean snow,boolean lights,int giftYear){
        LocalDate day=LocalDate.parse(iso);
        if(LibrarySeason.snow(day)!=snow||LibrarySeason.festive(day)!=lights||
            LibrarySeason.giftYear(day)!=giftYear)throw new AssertionError(iso);
    }
    public static void main(String[] args){
        check("2027-12-14",false,false,-1);
        check("2027-12-15",true,true,2027);
        check("2027-12-31",true,true,2027);
        check("2028-01-01",true,false,2027);
        check("2028-01-07",true,false,2027);
        check("2028-01-08",true,false,-1);
        check("2028-02-29",true,false,-1);
        check("2028-03-01",false,false,-1);
        check("2029-02-28",true,false,-1);
        check("2029-07-12",false,false,-1);
        System.out.println("Season boundaries passed");
    }
}
