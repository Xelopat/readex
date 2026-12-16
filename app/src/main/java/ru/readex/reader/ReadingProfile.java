package ru.readex.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class ReadingProfile {
    private static final String DOCUMENT="settings.json", READING="reading.json", FORMAT="readex-reading-settings";
    private static final int VERSION=2, MAX_SETTINGS_BYTES=64*1024, MAX_READING_BYTES=12*1024*1024;

    final JSONObject options;
    final String orientation;
    final JSONObject readerRecords, bookStatuses;

    static final class MissingMedia extends IOException {}

    private ReadingProfile(JSONObject options,String orientation,JSONObject readerRecords,JSONObject bookStatuses){
        this.options=options;
        this.orientation=orientation;
        this.readerRecords=readerRecords;
        this.bookStatuses=bookStatuses;
    }

    static void exportFile(Context context,Uri uri,JSONObject settings,JSONObject defaults,JSONObject catalog,String orientation,
                           JSONObject readerRecords)
            throws IOException,JSONException {
        File archive=File.createTempFile("reading-profile-",null,context.getCacheDir());
        try{
            try(OutputStream target=new FileOutputStream(archive)){
                write(context,target,settings,defaults,catalog,orientation,readerRecords);
            }
            try(InputStream source=new FileInputStream(archive);
                OutputStream target=context.getContentResolver().openOutputStream(uri,"wt")){
                if(target==null)throw new IOException();
                copy(source,target,archive.length());
            }
        }finally{archive.delete();}
    }

    static void write(Context context,OutputStream target,JSONObject settings,JSONObject defaults,JSONObject catalog,
                      String orientation,JSONObject readerRecords) throws IOException,JSONException {
        JSONObject options=portable(settings,defaults,catalog);
        Set<String> media=mediaKeys(options);
        JSONObject names=new JSONObject();
        SharedPreferences savedNames=ReadingMedia.mediaNames(context);
        for(String key:media){
            String name=catalogFont(key)?ReadingFonts.entry(context,key.substring(5)).optString("name"):
                savedNames.getString(key,null);
            if(name==null||!fileFor(context,key).isFile())throw new MissingMedia();
            names.put(key,name);
        }
        JSONObject manifest=new JSONObject().put("format",FORMAT).put("version",readerRecords==null?1:VERSION)
            .put("options",options).put("orientation",orientation).put("media",names);
        try(ZipOutputStream zip=new ZipOutputStream(target)){
            zip.putNextEntry(new ZipEntry(DOCUMENT));
            zip.write(manifest.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            if(readerRecords!=null){
                JSONObject reading=new JSONObject().put("reader",readerRecords).put("statuses",new ReadingStatus(context).backup());
                byte[] readingBytes=reading.toString().getBytes(StandardCharsets.UTF_8);
                if(readingBytes.length>MAX_READING_BYTES)throw new IOException();
                zip.putNextEntry(new ZipEntry(READING));
                zip.write(readingBytes);
                zip.closeEntry();
            }
            for(String key:media){
                zip.putNextEntry(new ZipEntry(key));
                try(InputStream source=catalogFont(key)?ReadingFonts.open(context,key.substring(5)):
                        new FileInputStream(fileFor(context,key))){copy(source,zip,ReadingMedia.MAX_BYTES);}
                zip.closeEntry();
            }
        }
    }

    static ReadingProfile importFile(Context context,Uri uri,JSONObject defaults,JSONObject catalog) throws IOException,JSONException {
        try(InputStream source=context.getContentResolver().openInputStream(uri)){
            if(source==null)throw new IOException();
            return read(context,source,defaults,catalog,true,false);
        }
    }

    static ReadingProfile read(Context context,InputStream source,JSONObject defaults,JSONObject catalog,
                               boolean applyMedia,boolean settingsOnly) throws IOException,JSONException {
        Map<String,File> staged=new LinkedHashMap<>();
        try{
            try(ZipInputStream zip=new ZipInputStream(source)){
                ZipEntry entry=zip.getNextEntry();
                if(entry==null||entry.isDirectory()||!DOCUMENT.equals(entry.getName()))throw new IOException();
                ByteArrayOutputStream content=new ByteArrayOutputStream();
                copy(zip,content,MAX_SETTINGS_BYTES);
                JSONObject manifest=new JSONObject(new String(content.toByteArray(),StandardCharsets.UTF_8));
                int version=manifest.optInt("version");
                if(!FORMAT.equals(manifest.optString("format"))||(version!=1&&version!=VERSION))throw new IOException();
                if(settingsOnly&&version!=1)throw new IOException();
                String orientation=manifest.optString("orientation","system");
                if(!oneOf(orientation,"system","portrait","landscape"))throw new IOException();
                JSONObject options=portable(manifest.getJSONObject("options"),defaults,catalog);
                JSONObject names=manifest.getJSONObject("media");
                Set<String> media=mediaKeys(options);
                if(names.length()!=media.size())throw new IOException();
                for(String key:media){
                    Object label=names.opt(key);
                    if(!(label instanceof String)||((String)label).isEmpty()||((String)label).length()>100||
                        ((String)label).matches("(?s).*\\p{Cntrl}.*"))throw new IOException();
                }
                JSONObject readerRecords=null, bookStatuses=null;
                entry=zip.getNextEntry();
                if(version==VERSION){
                    if(entry==null||entry.isDirectory()||!READING.equals(entry.getName()))throw new IOException();
                    content.reset();
                    copy(zip,content,MAX_READING_BYTES);
                    JSONObject reading=new JSONObject(new String(content.toByteArray(),StandardCharsets.UTF_8));
                    readerRecords=reading.getJSONObject("reader");
                    bookStatuses=ReadingStatus.validateBackup(reading.getJSONObject("statuses"));
                    entry=zip.getNextEntry();
                }
                for(;entry!=null;entry=zip.getNextEntry()){
                    String key=entry.getName();
                    if(entry.isDirectory()||!media.contains(key)||staged.containsKey(key))throw new IOException();
                    File file=File.createTempFile("profile-media-",null,ReadingMedia.directory(context));
                    staged.put(key,file);
                    try(OutputStream target=new FileOutputStream(file)){copy(zip,target,ReadingMedia.MAX_BYTES);}
                    validateMedia(context,key,file);
                }
                if(staged.size()!=media.size())throw new IOException();
                if(applyMedia)installMedia(context,staged,names);
                return new ReadingProfile(options,orientation,readerRecords,bookStatuses);
            }
        }finally{for(File file:staged.values())file.delete();}
    }

    private static JSONObject portable(JSONObject settings,JSONObject defaults,JSONObject catalog) throws IOException,JSONException {
        JSONObject options=new JSONObject();
        for(java.util.Iterator<String> keys=defaults.keys();keys.hasNext();){
            String key=keys.next();
            if(isDeviceBinding(key))continue;
            Object fallback=defaults.get(key);
            Object value=settings.has(key)?settings.get(key):fallback;
            if(!settings.has(key)&&settings.has("hideSystemBars")&&
                ("hideStatusBar".equals(key)||"hideNavigationBar".equals(key)))value=settings.get("hideSystemBars");
            if(!settings.has(key)){
                if("tapZoneNextWidth".equals(key))value=Math.round(settings.optDouble("tapZoneRightWidth",32)*.75);
                if("tapZonePreviousWidth".equals(key))value=Math.max(10,Math.round(settings.optDouble("tapZoneLeftWidth",32)*.5625));
            }
            boolean valid;
            if(fallback==JSONObject.NULL)valid=value==JSONObject.NULL||value instanceof String&&((String)value).matches("#[a-fA-F0-9]{6}");
            else if(fallback instanceof Number)valid=value instanceof Number&&validNumber(key,((Number)value).doubleValue());
            else if(fallback instanceof Boolean)valid=value instanceof Boolean;
            else valid=value instanceof String&&validChoice(key,(String)value,catalog);
            if(!valid)throw new IOException();
            options.put(key,value);
        }
        if(options.optDouble("tapZoneNextWidth")+options.optDouble("tapZonePreviousWidth")>TapZoneEditor.MAX_TOTAL)
            throw new IOException();
        if(options.optDouble("tapZoneLeftWidth")+options.optDouble("tapZoneRightWidth")>TapZoneEditor.MAX_TOTAL)
            throw new IOException();
        if(options.optBoolean(ReadingThemeSchedule.ENABLED)&&!ReadingThemeSchedule.enabled(options))throw new IOException();
        return options;
    }

    private static boolean isDeviceBinding(String key){
        return ReadingButtons.FORWARD_KEY.equals(key)||ReadingButtons.BACK_KEY.equals(key);
    }

    private static boolean validChoice(String key,String value,JSONObject catalog){
        switch(key){
            case "face":return value.matches("custom-[a-f0-9]{32}")||containsId(catalog.optJSONArray("fonts"),value,null);
            case "dayTheme":return validTheme(value,catalog,false);
            case "nightTheme":return validTheme(value,catalog,true);
            case "theme":return validTheme(value,catalog,null);
            case "align":return oneOf(value,"justify","start");
            case "volumeKeys":return oneOf(value,"system","up-next","down-next");
            case "tapZones":return oneOf(value,"standard","left","right");
            case "penScroll":return oneOf(value,"off","hold","motion");
            case "progressDisplay":return oneOf(value,"pages","percent","hidden");
            default:return false;
        }
    }

    private static boolean validTheme(String value,JSONObject catalog,Boolean dark){
        if(value.matches("custom-(?:dark-)?[a-f0-9]{32}|color-(?:day|night)-[a-f0-9]{6}"))
            return dark==null||dark==(value.startsWith("custom-dark-")||value.startsWith("color-night-"));
        return containsId(catalog.optJSONArray("themes"),value,dark);
    }

    private static boolean containsId(JSONArray entries,String id,Boolean dark){
        for(int i=0;entries!=null&&i<entries.length();i++){
            JSONObject item=entries.optJSONObject(i);
            if(item!=null&&(id.equals(item.optString("id"))||id.equals(item.optString("legacy",null)))&&
                (dark==null||dark==item.optBoolean("dark")))return true;
        }
        return false;
    }

    private static boolean validNumber(String key,double number){
        switch(key){
            case "font":return number>=14&&number<=40;
            case "leading":return number>=1.2&&number<=2;
            case "indent":return number>=0&&number<=2;
            case "inline":return number>=0&&number<=36;
            case "block":return number>=0&&number<=32;
            case "tapZoneNextWidth":case "tapZonePreviousWidth":
                return number>=TapZoneEditor.MIN_HAND&&number<=TapZoneEditor.MAX_TOTAL-TapZoneEditor.MIN_HAND&&number==Math.rint(number);
            case "tapZoneLeftWidth":case "tapZoneRightWidth":
                return number>=TapZoneEditor.MIN_WIDTH&&number<=TapZoneEditor.MAX_WIDTH;
            case "returnSeconds":return number>=0&&number<=300;
            case "returnScrollScreens":return number>=1&&number<=3;
            case "penHoldSpeed":return number>=ReadingPen.MIN_HOLD_SPEED&&number<=ReadingPen.MAX_HOLD_SPEED;
            case "penMotionSensitivity":return number>=ReadingPen.MIN_MOTION_SENSITIVITY&&number<=ReadingPen.MAX_MOTION_SENSITIVITY;
            case ReadingThemeSchedule.DARK_AT:case ReadingThemeSchedule.LIGHT_AT:
                return number>=0&&number<1440&&number==Math.rint(number);
            default:return false;
        }
    }

    private static boolean oneOf(String value,String... choices){
        for(String choice:choices)if(choice.equals(value))return true;
        return false;
    }

    private static Set<String> mediaKeys(JSONObject options){
        Set<String> keys=new LinkedHashSet<>();
        String face=options.optString("face");
        if(face.startsWith("custom-")||ReadingFonts.isCatalogId(face))keys.add(ReadingMedia.FONT+"-"+face);
        for(String property:new String[]{"theme","dayTheme","nightTheme"}){
            String theme=options.optString(property);
            if(theme.startsWith("custom-"))keys.add(ReadingMedia.BACKGROUND+"-"+theme);
        }
        return keys;
    }

    private static File fileFor(Context context,String key){
        int separator=key.indexOf('-');
        return ReadingMedia.file(context,key.substring(0,separator),key.substring(separator+1));
    }

    private static void validateMedia(Context context,String key,File file) throws IOException {
        if(key.startsWith(ReadingMedia.FONT+"-")){
            if(catalogFont(key))ReadingFonts.validate(context,key.substring(5),file);
            ReadingMedia.validateFont(context,file);
            return;
        }
        BitmapFactory.Options image=new BitmapFactory.Options();
        image.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(file.getPath(),image);
        if(!"image/jpeg".equals(image.outMimeType)||image.outWidth<1||image.outHeight<1||
            image.outWidth>4096||image.outHeight>4096)throw new IOException();
        image.inJustDecodeBounds=false;
        image.inSampleSize=8;
        Bitmap sample=BitmapFactory.decodeFile(file.getPath(),image);
        if(sample==null)throw new IOException();
        sample.recycle();
    }

    private static boolean catalogFont(String key){
        return key.startsWith(ReadingMedia.FONT+"-")&&ReadingFonts.isCatalogId(key.substring(5));
    }

    private static synchronized void installMedia(Context context,Map<String,File> staged,JSONObject names) throws IOException {
        if(staged.isEmpty())return;
        SharedPreferences existing=ReadingMedia.mediaNames(context);
        SharedPreferences.Editor labels=existing.edit();
        List<File> created=new ArrayList<>();
        boolean installed=false;
        try{
            for(Map.Entry<String,File> entry:staged.entrySet()){
                String key=entry.getKey();
                File source=entry.getValue(), target=fileFor(context,key);
                if(target.exists()){
                    if(source.length()!=target.length()||
                        !ReadingMedia.sha256(source).equals(ReadingMedia.sha256(target)))throw new IOException();
                }else{
                    if(!source.renameTo(target))throw new IOException();
                    created.add(target);
                }
                if(!catalogFont(key)&&!existing.contains(key))labels.putString(key,names.optString(key));
            }
            installed=labels.commit();
            if(!installed)throw new IOException();
        }finally{if(!installed)for(File file:created)file.delete();}
    }

    private static void copy(InputStream input,OutputStream output,long limit) throws IOException {
        byte[] buffer=new byte[32*1024];
        long remaining=limit;
        for(int count;(count=input.read(buffer))!=-1;){
            if(count>remaining)throw new IOException();
            output.write(buffer,0,count);
            remaining-=count;
        }
    }
}
