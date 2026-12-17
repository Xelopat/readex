package ru.readex.reader;

import android.content.Context;
import android.graphics.Bitmap;
import java.io.*;
import java.util.*;
import java.nio.file.Files;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;

final class BookFileEditTest {
    static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    static void add(ZipOutputStream zip,String path,String text)throws Exception{
        zip.putNextEntry(new ZipEntry(path));zip.write(text.getBytes(UTF_8));zip.closeEntry();
    }
    static void run(Context context)throws Exception{
        CatalogRules rules=new CatalogRules("","");
        File root=Files.createTempDirectory(context.getCacheDir().toPath(),"book-test").toFile();
        String body="<body><section><p id=\"keep\">Текст &amp; ещё текст.</p></section></body>";
        String fb="<?xml version=\"1.0\" encoding=\"UTF-8\"?><FictionBook xmlns=\"http://www.gribuser.ru/xml/fictionbook/2.0\" xmlns:l=\"http://www.w3.org/1999/xlink\"><description><title-info><author><nickname>A</nickname></author><book-title>Тест</book-title><lang>ru</lang></title-info></description>"+body+"</FictionBook>";
        Bitmap bitmap=Bitmap.createBitmap(96,144,Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(0xff457da1);
        BookXml edit=new BookXml("Новое & <имя>","Автор Книги","Серия",3.5,bitmap);
        try{
            for(String format:Arrays.asList("fb2","fb2.zip","fbz","zip","epub","cbz")){
                File file=new File(root,"test."+format);
                if(format.equals("fb2"))Files.write(file.toPath(),fb.getBytes(UTF_8));
                else try(ZipOutputStream zip=new ZipOutputStream(new FileOutputStream(file))){
                    if(format.equals("epub")){
                        add(zip,"mimetype","application/epub+zip");
                        add(zip,"META-INF/container.xml","<container><rootfiles><rootfile full-path='OPS/content.opf'/></rootfiles></container>");
                        add(zip,"OPS/content.opf","<package version='3.0' xmlns='http://www.idpf.org/2007/opf' xmlns:dc='http://purl.org/dc/elements/1.1/'><metadata><dc:title>Тест</dc:title><dc:creator>A</dc:creator></metadata><manifest><item id='text' href='book.xhtml' media-type='application/xhtml+xml'/></manifest><spine><itemref idref='text'/></spine></package>");
                        add(zip,"OPS/book.xhtml",body);
                    }else if(format.equals("cbz")){
                        add(zip,"000.jpg","cover");add(zip,"001.jpg","page");
                        add(zip,"ComicInfo.xml","<ComicInfo><Pages><Page Image='0' Type='FrontCover'/></Pages></ComicInfo>");
                    }else add(zip,"inner.fb2",fb);
                    add(zip,"extra.bin","untouched");
                }
                Book b=BookMetadata.read(context,new Book(file.getName(),file.getPath()),rules);
                byte[] original=Files.readAllBytes(file.toPath());
                try(BookFileEditor.Draft draft=BookFileEditor.prepare(context,b,edit,rules)){
                    check(Arrays.equals(original,Files.readAllBytes(file.toPath())),"no early write");
                    try(BookFileEditor.Draft copy=BookFileEditor.prepare(context,b,edit,rules)){
                        check(!draft.updated.fingerprint.isEmpty()&&draft.updated.fingerprint.equals(copy.updated.fingerprint),"same digest "+format);
                        check(Arrays.equals(Files.readAllBytes(draft.temp.toPath()),Files.readAllBytes(copy.temp.toPath())),"same output "+format);
                    }
                    draft.commit();b=draft.updated;
                }
                Book reread=BookMetadata.read(context,b,rules);
                check(reread.title.equals(edit.title)&&reread.author.equals(edit.author)&&reread.series.equals(edit.series)&&reread.volume==3.5,"read "+format);
                check(BookCovers.original(context,b,rules).getWidth()==96,"cover "+format);
                try(BookFileEditor.Draft second=BookFileEditor.prepare(context,b,new BookXml(null,null,"",0,bitmap),rules)){
                    second.commit();b=second.updated;
                }
                check(b.series.isEmpty()&&b.volume==0&&b.author.equals(edit.author),"clear "+format);
                if(format.equals("fb2"))check(new String(Files.readAllBytes(file.toPath()),UTF_8).contains(body),"fb2 body");
                else try(ZipFile zip=new ZipFile(file)){
                    check(zip.getEntry("extra.bin").getSize()==9,"preserve entries");
                    if(format.equals("epub")){
                        check(zip.entries().nextElement().getName().equals("mimetype")&&zip.getEntry("mimetype").getMethod()==0,"EPUB mimetype");
                        check(zip.getEntry("OPS/book.xhtml").getSize()==body.getBytes(UTF_8).length,"EPUB body");
                    }
                }
                android.util.Log.i("TapexEdit","PASS "+format);
            }
            File archive=new File(root,"test.zip");
            try(BookFileEditor.Draft draft=BookFileEditor.prepare(context,new Book(archive.getName(),archive.getPath()),edit,rules)){
                byte[] bytes=Files.readAllBytes(archive.toPath());
                bytes[4]^=1; // ZIP version field, same content, size and timestamp.
                Files.write(archive.toPath(),bytes);
                check(archive.setLastModified(draft.modified),"restore timestamp");
                try{draft.commit();throw new AssertionError("overwrote changed ZIP");}catch(IOException expected){}
                check(Arrays.equals(bytes,Files.readAllBytes(archive.toPath())),"preserve external archive change");
            }
            File comic=new File(root,"plain.cbz");
            try(ZipOutputStream zip=new ZipOutputStream(new FileOutputStream(comic))){
                add(zip,"000.jpg","first comic page");
            }
            try(BookFileEditor.Draft draft=BookFileEditor.prepare(context,new Book(comic.getName(),comic.getPath()),edit,rules)){
                throw new AssertionError("overwrote an unmarked comic page");
            }catch(IOException expected){}
            File legacy=new File(root,"legacy.fb2");
            java.nio.charset.Charset cp=java.nio.charset.Charset.forName("windows-1251");
            Files.write(legacy.toPath(),fb.replace("UTF-8","windows-1251").getBytes(cp));
            try(BookFileEditor.Draft draft=BookFileEditor.prepare(context,new Book(legacy.getName(),legacy.getPath()),edit,rules)){
                draft.commit();
                check(new String(Files.readAllBytes(legacy.toPath()),cp).contains(body),"legacy Cyrillic text");
            }
            File unsafe=new File(root,"unsafe.fb2");
            Files.write(unsafe.toPath(),fb.replace("</FictionBook>","").getBytes(UTF_8));
            try(BookFileEditor.Draft draft=BookFileEditor.prepare(context,new Book(unsafe.getName(),unsafe.getPath()),edit,rules)){
                throw new AssertionError("malformed file accepted");
            }catch(IOException expected){}
            check(new String(Files.readAllBytes(unsafe.toPath()),UTF_8).endsWith("</body>"),"corrupt file unchanged");
            Files.write(unsafe.toPath(),fb.getBytes(UTF_8));
            try(BookFileEditor.Draft draft=BookFileEditor.prepare(context,new Book(unsafe.getName(),unsafe.getPath()),edit,rules)){
                Files.write(unsafe.toPath(),"external".getBytes(UTF_8));
                try{draft.commit();throw new AssertionError("lost external update");}catch(IOException expected){}
                check(unsafe.length()==8,"external update preserved");
            }
        }finally{
            File[] files=root.listFiles();
            if(files!=null)for(File f:files)f.delete();
            root.delete();bitmap.recycle();
        }
    }
}
