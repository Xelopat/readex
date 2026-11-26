package ru.readex.reader;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.OpenableColumns;
import org.json.JSONArray;
import org.json.JSONException;
import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

class Book {
    static final Set<String> FORMATS = new HashSet<>(Arrays.asList(
        "epub fb2 fbz fb3 mobi prc azw azw3 pdf djvu djv cbz cbr txt md html htm xhtml doc docx odt rtf chm zip rar".split(" ")));
    final String name, location, title, author, series;
    final double volume;
    final String identity, fingerprint, seriesKeyOverride;
    final long modified, size, addedAt;
    Book(String name, String location) { this(name, location, "", "", -1, -1); }
    Book(String name, String location, String title, String author, long modified, long size) {
        this(name,location,title,author,modified,size,"","",0);
    }
    Book(String name, String location, String title, String author, long modified, long size, String fingerprint,String series,double volume) {
        this(name,location,title,author,modified,size,fingerprint,series,volume,"");
    }
    Book(String name,String location,String title,String author,long modified,long size,String fingerprint,
         String series,double volume,String seriesKeyOverride){
        this(name,location,title,author,modified,size,fingerprint,series,volume,seriesKeyOverride,-1);
    }
    Book(String name,String location,String title,String author,long modified,long size,String fingerprint,
         String series,double volume,String seriesKeyOverride,long addedAt){
        this.name=name; this.location=location; this.title=title; this.author=author;
        this.modified=modified; this.size=size;this.addedAt=addedAt;
        this.fingerprint=fingerprint;
        this.series=series;this.volume=volume;this.seriesKeyOverride=seriesKeyOverride;
        this.identity=physicalIdentity(location);
    }
    String displayTitle() {
        if (!title.isEmpty()) return title;
        String ext=extension(name);
        int suffix=name.toLowerCase(Locale.ROOT).endsWith(".fb2.zip")?8:ext.length()+1;
        return !ext.isEmpty() && name.length()>suffix?name.substring(0,name.length()-suffix):name;
    }
    String searchText() { return CatalogRules.normalize(displayTitle()+" "+author+" "+series+" "+name+" "+subtitle()+" "+location); }
    String seriesKey() {
        return seriesKeyOverride.isEmpty()?seriesKey(series,author):seriesKeyOverride;
    }
    static String seriesKey(String series,String author){
        String[] authors=CatalogRules.normalize(author).split("\\s*,\\s*");
        Arrays.sort(authors);
        return CatalogRules.normalize(series)+"\u0000"+String.join(", ",authors);
    }
    String type() { return extension(name).toUpperCase(Locale.ROOT); }
    static String extension(String name) {
        String lower=name.toLowerCase(Locale.ROOT);
        if(lower.endsWith(".fb2.zip")) return "fbz";
        int dot=lower.lastIndexOf('.');
        return dot<0 ? "" : lower.substring(dot+1);
    }
    static Book selected(Context ctx, Uri uri) {
        String name=null;
        try(Cursor c=ctx.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if(c!=null && c.moveToFirst()) name=c.getString(0);
        } catch(RuntimeException ignored) {}
        return new Book(name!=null?name:String.valueOf(uri.getLastPathSegment()),uri.toString());
    }
    boolean isDocument() { return location.startsWith("content://"); }
    Book withIndexMetadata(Book indexed) {
        if(indexed==null)return withFingerprint("");
        return new Book(name,location,indexed.title.isEmpty()?title:indexed.title,
            indexed.author.isEmpty()?author:indexed.author,indexed.modified,indexed.size,indexed.fingerprint,indexed.series,
            indexed.volume,indexed.seriesKeyOverride,indexed.addedAt>0?indexed.addedAt:addedAt);
    }
    Book withFingerprint(String value) {
        if(fingerprint.equals(value))return this;
        return new Book(name,location,title,author,modified,size,value,series,volume,seriesKeyOverride,addedAt);
    }
    Book withAddedAt(long value){
        return value==addedAt?this:new Book(name,location,title,author,modified,size,fingerprint,series,volume,seriesKeyOverride,value);
    }
    long recentDate(){return addedAt>0?addedAt:modified;}
    private static String physicalIdentity(String location) {
        String root=Environment.getExternalStorageDirectory().getAbsolutePath();
        String path=location;
        if(location.startsWith("content://")){
            Uri uri=Uri.parse(location);
            String id=uri.getLastPathSegment();
            if(id==null)return location;
            String authority=uri.getAuthority();
            if("com.android.externalstorage.documents".equals(authority)){
                int separator=id.indexOf(':');
                if(separator<=0)return location;
                String volume=id.substring(0,separator);
                if(!volume.matches("[A-Za-z0-9-]+"))return location;
                String bucket=volume.equalsIgnoreCase("primary")?root:"/storage/"+volume;
                path=bucket+"/"+id.substring(separator+1);
            }else if("com.android.providers.downloads.documents".equals(authority)&&id.startsWith("raw:/")){
                path=id.substring(4);
            }else return location;
        }
        for(String alias:new String[]{"/sdcard","/storage/self/primary","/storage/emulated/legacy","/mnt/sdcard"}){
            if(path.startsWith(alias+"/")){path=root+path.substring(alias.length());break;}
        }
        if(location.startsWith("content://")&&Arrays.asList(path.split("/")).contains(".."))return location;
        try{return new File(path).toPath().normalize().toString();}
        catch(java.nio.file.InvalidPathException e){return location;}
    }
    String subtitle() { return isDocument() ? "Из файлового менеджера" : new File(location).getParent(); }
    JSONArray json() { return new JSONArray().put(name).put(location).put(title).put(author).put(modified).put(size).put(fingerprint).put(series).put((Object)volume).put(addedAt); }
    static Book read(JSONArray a) throws JSONException {
        return new Book(a.getString(0),a.getString(1),a.optString(2),a.optString(3),a.optLong(4,-1),a.optLong(5,-1),
            a.optString(6,""),a.optString(7,""),a.optDouble(8,0),"",a.optLong(9,-1));
    }
}
