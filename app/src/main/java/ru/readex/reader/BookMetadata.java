package ru.readex.reader;

import android.content.Context;
import android.net.Uri;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class BookMetadata {
    private static final int HEADER_LIMIT = 2 * 1024 * 1024;
    static final int CONTAINER_LIMIT = 64 * 1024 * 1024;
    private static final Set<String> MOBI = new HashSet<>(Arrays.asList("mobi", "prc", "azw", "azw3"));
    private static final Set<String> CONTAINERS = new HashSet<>(Arrays.asList("epub", "fbz", "fb3", "cbz", "zip", "docx", "odt"));

    private String title = "";
    private String series = "";
    private double volume;
    private final Set<String> authors = new LinkedHashSet<>();

    static Book read(Context context, Book book, CatalogRules rules) {
        String format = Book.extension(book.name);
        BookMetadata metadata = new BookMetadata();
        File local = book.isDocument() ? null : new File(book.location);
        try {
            if (CONTAINERS.contains(format)) {
                if (local != null) metadata.readZip(context, local, format, rules);
                else try (InputStream in = open(context, book)) {
                    metadata.readPacked(context, in, format, rules);
                }
            } else if (format.equals("fb2") || MOBI.contains(format)) {
                try (InputStream in = open(context, book)) {
                    metadata.readStream(in, format);
                }
            }
        } catch (Exception ignored) { /* A damaged metadata block must not remove a book from the library. */ }
        return new Book(book.name, book.location, metadata.title, String.join(", ", metadata.authors),
                        local == null ? -1 : local.lastModified(), local == null ? -1 : local.length(),"",metadata.series,metadata.volume);
    }

    static InputStream open(Context context, Book book) throws IOException {
        if (!book.isDocument()) return new FileInputStream(book.location);
        InputStream in;
        try {
            in = context.getContentResolver().openInputStream(Uri.parse(book.location));
        } catch (IllegalArgumentException missing) {
            // A DocumentsProvider can reject the tree membership check after a rename.
            throw new IOException("Document no longer available", missing);
        }
        if (in == null) throw new FileNotFoundException();
        return in;
    }

    private void readStream(InputStream in, String format) throws Exception {
        if (MOBI.contains(format)) {
            readMobi(readBytes(in, HEADER_LIMIT));
            return;
        }
        if (format.equals("fb2")) readXml(in, "title-info", "book-title", "author");
    }

    private void readPacked(Context context, InputStream in, String format, CatalogRules rules) throws Exception {
        File temp = copyPackage(context,in);
        if (temp == null) return;
        try { readZip(context,temp,format,rules); }
        finally { temp.delete(); }
    }

    static File copyPackage(Context context, InputStream in) throws IOException {
        File temp = File.createTempFile("readex-meta-", ".zip", context.getCacheDir());
        boolean copied = false;
        try {
            try (OutputStream out = new FileOutputStream(temp)) {
                byte[] chunk = new byte[8192];
                int read, total = 0;
                while ((read = in.read(chunk)) != -1) {
                    if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                    if ((total += read) > CONTAINER_LIMIT) return null;
                    out.write(chunk, 0, read);
                }
            }
            copied = true;
            return temp;
        } finally {
            if (!copied) temp.delete();
        }
    }

    private void readZip(Context context, File path, String format, CatalogRules rules) throws Exception {
        try (ZipFile zip = new ZipFile(path)) {
            if (format.equals("zip")) {
                Iterator<? extends ZipEntry> entries = zip.stream().filter(e -> archiveBook(e,rules)).iterator();
                if (!entries.hasNext()) return;
                ZipEntry book = entries.next();
                if (entries.hasNext()) return;
                String inner = Book.extension(book.getName());
                try (InputStream in = zip.getInputStream(book)) {
                    if (CONTAINERS.contains(inner)) readPacked(context, in, inner, rules);
                    else readStream(in, inner);
                }
                return;
            }
            ZipEntry entry;
            switch (format) {
                case "epub":
                    ZipEntry manifest = zip.getEntry("META-INF/container.xml");
                    if (manifest == null) return;
                    String root;
                    try (InputStream in = zip.getInputStream(manifest)) { root = epubRoot(in); }
                    entry = root == null ? null : zip.getEntry(root);
                    break;
                case "fbz":
                    entry = zip.stream().filter(e -> !e.isDirectory() && Book.extension(e.getName()).equals("fb2")).findFirst().orElse(null);
                    break;
                case "fb3":
                    entry = fb3Description(zip);
                    break;
                case "cbz":
                    entry = zip.stream().filter(e -> !e.isDirectory() && e.getName().matches("(?i)(?:.*/)?ComicInfo\\.xml")).findFirst().orElse(null);
                    break;
                case "docx":
                    entry = zip.getEntry("docProps/core.xml");
                    break;
                case "odt":
                    entry = zip.getEntry("meta.xml");
                    break;
                default:
                    return;
            }
            if (entry == null) return;
            try (InputStream in = zip.getInputStream(entry)) {
                switch (format) {
                    case "epub": readXml(in, "metadata", "title", "creator"); break;
                    case "fbz": readStream(in, "fb2"); break;
                    case "fb3": readXml(in, "fb3-description", "title", "subject"); break;
                    case "cbz": readXml(in, "ComicInfo", "Title", "Writer"); break;
                    case "docx": readXml(in, "coreProperties", "title", "creator"); break;
                    case "odt": readXml(in, "meta", "title", "initial-creator"); break;
                }
            }
        }
    }

    static boolean archiveBook(ZipEntry entry, CatalogRules rules) {
        String name = entry.getName();
        String ext = Book.extension(name);
        return !entry.isDirectory() && !name.startsWith("__MACOSX/") && rules.allowsExtension(name)
            && !ext.equals("chm") && !ext.equals("zip") && !ext.equals("rar");
    }

    static String epubRoot(InputStream in) throws Exception {
        XmlPullParser xml = xml(in);
        String first = null;
        for (int type = xml.next(); type != XmlPullParser.END_DOCUMENT; type = xml.next()) {
            if (type != XmlPullParser.START_TAG || !xml.getName().equals("rootfile")) continue;
            String path = xml.getAttributeValue(null, "full-path");
            if (path != null && first == null) first = path;
            String media = xml.getAttributeValue(null, "media-type");
            if (path != null && "application/oebps-package+xml".equals(media)) return path;
        }
        return first;
    }

    private static ZipEntry fb3Description(ZipFile zip) throws Exception {
        ZipEntry types = zip.getEntry("[Content_Types].xml");
        if (types != null) {
            try (InputStream in = zip.getInputStream(types)) {
                XmlPullParser xml = xml(in);
                for (int type = xml.next(); type != XmlPullParser.END_DOCUMENT; type = xml.next()) {
                    if (type != XmlPullParser.START_TAG || !xml.getName().equals("Override")) continue;
                    String media = xml.getAttributeValue(null,"ContentType");
                    String path = xml.getAttributeValue(null,"PartName");
                    if (path == null || media == null || !media.contains("fb3-description")) continue;
                    ZipEntry entry = zip.getEntry(Uri.decode(path.replaceFirst("^/","")));
                    if (entry != null && !entry.isDirectory()) return entry;
                }
            }
        }
        return zip.stream().filter(e -> !e.isDirectory() && e.getName().matches("(?i)(?:.*/)?description\\.xml")).findFirst().orElse(null);
    }

    private void readXml(InputStream in, String section, String titleTag, String authorTag) throws Exception {
        XmlPullParser xml = xml(in);
        boolean fb3 = section.equals("fb3-description");
        int depth = -1;
        for (int type = xml.next(); type != XmlPullParser.END_DOCUMENT; type = xml.next()) {
            if (type == XmlPullParser.START_TAG && depth < 0 && xml.getName().equals(section)) depth = xml.getDepth();
            else if (type == XmlPullParser.START_TAG && depth >= 0) {
                String tag = xml.getName();
                if (tag.equals(titleTag) && title.isEmpty() && (!fb3 || xml.getDepth()==depth+1)) title = elementText(xml);
                else if(tag.equals("sequence")&&xml.getDepth()==depth+1&&section.equals("title-info")&&series.isEmpty()){
                    series=attribute(xml,"name");volume=number(attribute(xml,"number"));
                }else if(section.equals("ComicInfo")&&tag.equals("Series"))series=elementText(xml);
                else if(section.equals("ComicInfo")&&tag.equals("Number"))volume=number(elementText(xml));
                else if(section.equals("metadata")&&tag.equals("meta"))readSeriesMeta(xml);
                else if (tag.equals(authorTag) && section.equals("title-info")) addAuthor(person(xml));
                else if (tag.equals(authorTag) && fb3) {
                    String link = xml.getAttributeValue(null, "link");
                    if ("author".equals(link) || "co_author".equals(link)) addAuthor(person(xml));
                } else if (tag.equals(authorTag)) addAuthor(elementText(xml));
            } else if(type==XmlPullParser.END_TAG&&depth==xml.getDepth()){
                if(section.equals("metadata")&&series.isEmpty())
                    for(Map.Entry<String,String> candidate:collections.entrySet()){
                        if(!"series".equals(collectionTypes.get(candidate.getKey())))continue;
                        series=candidate.getValue();volume=positions.getOrDefault(candidate.getKey(),0d);break;
                    }
                return;
            }
        }
    }

    private final Map<String,String> collections=new LinkedHashMap<>(),collectionTypes=new HashMap<>();
    private final Map<String,Double> positions=new HashMap<>();
    private void readSeriesMeta(XmlPullParser xml) throws Exception {
        String name=attribute(xml,"name"),property=attribute(xml,"property"),ref=attribute(xml,"refines");
        switch(name){
            case "calibre:series": series=attribute(xml,"content");return;
            case "calibre:series_index": volume=number(attribute(xml,"content"));return;
            default: break;
        }
        switch(property){
            case "belongs-to-collection":
                String id=attribute(xml,"id");
                if(!id.isEmpty())collections.put("#"+id,elementText(xml));
                break;
            case "collection-type": collectionTypes.put(ref,elementText(xml));break;
            case "group-position": positions.put(ref,number(elementText(xml)));break;
            default: break;
        }
    }
    private static String attribute(XmlPullParser xml,String name){
        String value=xml.getAttributeValue(null,name);
        return value==null?"":clean(value);
    }
    private static double number(String value){
        try{double result=Double.parseDouble(value.replace(',','.'));return Double.isFinite(result)&&result>0?result:0;}
        catch(NumberFormatException e){return 0;}
    }

    private static String person(XmlPullParser xml) throws Exception {
        Map<String,String> fields = new HashMap<>();
        int depth = xml.getDepth();
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.getEventType() == XmlPullParser.END_TAG && xml.getDepth() == depth) break;
            if (xml.getEventType() != XmlPullParser.START_TAG) continue;
            String key = xml.getName().replace("-", "").replace("_", "").toLowerCase(Locale.ROOT);
            if (key.equals("firstname") || key.equals("middlename") || key.equals("lastname") || key.equals("nickname") || key.equals("title"))
                fields.put(key,elementText(xml));
        }
        List<String> names = new ArrayList<>();
        for (String key : Arrays.asList("firstname","middlename","lastname")) {
            String name = fields.get(key);
            if (name != null && !name.isEmpty()) names.add(name);
        }
        return names.isEmpty() ? fields.getOrDefault("title",fields.getOrDefault("nickname","")) : String.join(" ",names);
    }

    private static String elementText(XmlPullParser xml) throws Exception {
        StringBuilder text = new StringBuilder();
        int depth = xml.getDepth();
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.getEventType() == XmlPullParser.END_TAG && xml.getDepth() == depth) break;
            if (xml.getEventType() == XmlPullParser.TEXT && text.length() < 2048) text.append(xml.getText()).append(' ');
        }
        return clean(text.toString());
    }

    private static XmlPullParser xml(InputStream in) throws Exception {
        return xml(in,HEADER_LIMIT);
    }

    static XmlPullParser xml(InputStream in,int limit) throws Exception {
        XmlPullParser xml = Xml.newPullParser();
        xml.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
        xml.setInput(new FilterInputStream(in) {
            private int remaining = limit;
            @Override public int read() throws IOException {
                int value = remaining > 0 ? in.read() : -1;
                if (value >= 0) remaining--;
                return value;
            }
            @Override public int read(byte[] buffer, int offset, int count) throws IOException {
                if (count == 0) return 0;
                int read = remaining > 0 ? in.read(buffer, offset, Math.min(count, remaining)) : -1;
                if (read > 0) remaining -= read;
                return read;
            }
        }, null);
        return xml;
    }

    static byte[] readBytes(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int count;
        while (out.size() < limit && (count = in.read(chunk, 0, Math.min(chunk.length, limit - out.size()))) != -1)
            out.write(chunk,0,count);
        return out.toByteArray();
    }

    private void readMobi(byte[] bytes) {
        if (bytes.length < 86) return;
        ByteBuffer data = ByteBuffer.wrap(bytes);
        int record = data.getInt(78);
        if (record < 86 || record > bytes.length - 132 || data.getInt(record + 16) != 0x4d4f4249) return;
        Charset encoding = data.getInt(record+28) == 1252 ? Charset.forName("windows-1252") : StandardCharsets.UTF_8;
        int header = data.getInt(record+20);
        if (header >= 116 && header <= bytes.length-record-28 && (data.getInt(record+128) & 64) != 0) {
            int exth = record+16+header;
            int length = data.getInt(exth+4);
            if (data.getInt(exth) == 0x45585448 && length >= 12 && length <= bytes.length-exth) {
                int cursor = exth+12;
                for (int remaining=data.getInt(exth+8); remaining>0 && cursor<=exth+length-8; remaining--) {
                    int type=data.getInt(cursor), size=data.getInt(cursor+4);
                    if (size<8 || size>exth+length-cursor) break;
                    if (type==100) addAuthor(field(bytes,cursor+8,size-8,encoding));
                    if (type==503 && title.isEmpty()) title=field(bytes,cursor+8,size-8,encoding);
                    cursor+=size;
                }
            }
        }
        int offset = data.getInt(record+84);
        if (title.isEmpty() && offset >= 0 && offset < bytes.length-record)
            title=field(bytes,record+offset,data.getInt(record+88),encoding);
    }

    private static String field(byte[] bytes, int offset, int size, Charset encoding) {
        return size>0 && size <= bytes.length-offset ? clean(new String(bytes,offset,Math.min(size,2048),encoding).replace(String.valueOf((char)0),"")) : "";
    }

    private void addAuthor(String author) { if (!author.isEmpty() && authors.size() < 20) authors.add(author); }
    private static String clean(String value) {
        String text=value.trim().replaceAll("\\s+", " ");
        return text.length()>2048 ? text.substring(0,2048) : text;
    }
}
