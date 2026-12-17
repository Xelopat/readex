package ru.readex.reader;

import android.graphics.Bitmap;
import android.util.Base64;
import org.w3c.dom.*;
import org.xml.sax.InputSource;
import javax.xml.parsers.*;
import javax.xml.transform.*;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.*;
import java.nio.charset.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.*;

/** Edit only the FB2 description or the EPUB package. Never load a whole novel into a DOM. */
final class BookXml {
    private static final String DC="http://purl.org/dc/elements/1.1/";
    private static final String LINK="http://www.w3.org/1999/xlink";
    private static final int HEADER=2*1024*1024;
    private static final String ART="tapex-editor-cover.jpg";
    final String title,author,series,volume;
    final Bitmap cover;

    BookXml(String title,String author,String series,double volume,Bitmap cover){
        this.title=title;this.author=author;this.series=series;this.cover=cover;
        this.volume=volume>0?java.math.BigDecimal.valueOf(volume).stripTrailingZeros().toPlainString():"";
    }
    static void require(boolean ok) throws IOException {
        if(!ok)throw new IOException("Cannot safely rewrite this book");
    }
    private static Document parse(String xml) throws Exception {
        require(!xml.contains("<!DOCTYPE")&&!xml.contains("<!ENTITY")&&!xml.contains("\u0000"));
        DocumentBuilderFactory factory=DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);factory.setExpandEntityReferences(false);
        DocumentBuilder builder=factory.newDocumentBuilder();
        builder.setEntityResolver((pub,sys)->{throw new org.xml.sax.SAXException("External entity");});
        return builder.parse(new InputSource(new StringReader(xml)));
    }
    private static byte[] encode(Document doc,Charset charset) throws Exception {
        Transformer t=TransformerFactory.newInstance().newTransformer();
        t.setOutputProperty(OutputKeys.ENCODING,charset.name());
        t.setOutputProperty(OutputKeys.INDENT,"no");
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        t.transform(new DOMSource(doc),new StreamResult(bytes));
        return bytes.toByteArray();
    }
    private static List<Element> children(Element parent,String tag){
        List<Element> result=new ArrayList<>();
        for(Node n=parent.getFirstChild();n!=null;n=n.getNextSibling())
            if(n instanceof Element&&tag.equals(n.getLocalName()))result.add((Element)n);
        return result;
    }
    private static Element child(Element parent,String tag){
        List<Element> list=children(parent,tag);
        return list.isEmpty()?null:list.get(0);
    }
    private static Element add(Element parent,String tag,Node before){
        String prefix=parent.getPrefix();
        Element e=parent.getOwnerDocument().createElementNS(parent.getNamespaceURI(),prefix==null?tag:prefix+":"+tag);
        parent.insertBefore(e,before);
        return e;
    }
    private static Element field(Element parent,String name,String value){
        Element e=child(parent,name);
        if(e==null)e=add(parent,name,null);
        e.setTextContent(value);return e;
    }
    private static void remove(Element parent,String tag){
        for(Element e:children(parent,tag))parent.removeChild(e);
    }
    private static Node before(Element parent,String... names){
        for(String name:names){
            Element element=child(parent,name);
            if(element!=null)return element;
        }
        return null;
    }
    byte[] image(boolean png) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        require(cover.compress(png?Bitmap.CompressFormat.PNG:Bitmap.CompressFormat.JPEG,94,out)&&out.size()<=8*1024*1024);
        return out.toByteArray();
    }

    private void description(Element info){
        if(title!=null)field(info,"book-title",title);
        if(author!=null){
            remove(info,"author");
            for(String name:author.split("\\s*;\\s*")){
                if(!name.isEmpty())field(add(info,"author",child(info,"book-title")),"nickname",name);
            }
        }
        if(series!=null){
            Element sequence=child(info,"sequence");
            if(series.isEmpty())remove(info,"sequence");
            else{
                if(sequence==null)sequence=add(info,"sequence",null);
                sequence.setAttribute("name",series);
                if(volume.isEmpty())sequence.removeAttribute("number");else sequence.setAttribute("number",volume);
            }
        }
        if(cover!=null){
            remove(info,"coverpage");
            Element page=add(info,"coverpage",before(info,"lang","src-lang","translator","sequence"));
            Element img=add(page,"image",null);
            img.setAttributeNS("http://www.w3.org/2000/xmlns/","xmlns:xlink",LINK);
            img.setAttributeNS(LINK,"xlink:href","#"+ART);
        }
    }
    private static Charset encoding(byte[] prefix) throws IOException {
        Matcher m=Pattern.compile("(?is)^.{0,3}<\\?xml[^>]+encoding\\s*=\\s*['\"]([^'\"]+)").matcher(
            new String(prefix,0,Math.min(256,prefix.length),ISO_8859_1));
        Charset cs=m.find()?Charset.forName(m.group(1)):UTF_8;
        require(cs.equals(UTF_8)||cs.equals(Charset.forName("windows-1251"))||cs.equals(ISO_8859_1));
        return cs;
    }
    private static String decode(byte[] bytes,int length,Charset cs) throws IOException {
        String xml=cs.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes,0,length)).toString();
        return xml.startsWith("\ufeff")?xml.substring(1):xml;
    }

    void fb2(File source,OutputStream output) throws Exception {
        try(RandomAccessFile file=new RandomAccessFile(source,"r")){
            byte[] head=new byte[(int)Math.min(HEADER,file.length())];file.readFully(head);
            String ascii=new String(head,ISO_8859_1);
            Matcher root=Pattern.compile("<([\\w.-]+:)?FictionBook(?=\\s|>)").matcher(ascii);
            Matcher end=Pattern.compile("</(?:[\\w.-]+:)?description\\s*>").matcher(ascii);
            require(root.find()&&end.find());
            String prefix=root.group(1)==null?"":root.group(1);
            String closing="</"+prefix+"FictionBook>";
            Charset charset=encoding(head);
            Document doc=parse(decode(head,end.end(),charset)+closing);
            Element fiction=doc.getDocumentElement();
            require("FictionBook".equals(fiction.getLocalName())&&child(fiction,"description")!=null);
            Element info=child(child(fiction,"description"),"title-info");
            require(info!=null);
            description(info);
            byte[] changed=encode(doc,charset);
            int headerEnd=new String(changed,ISO_8859_1).lastIndexOf(closing);
            require(headerEnd>0&&headerEnd<HEADER);
            output.write(changed,0,headerEnd);
            // Body, notes, inline images and original binaries are copied byte for byte.
            long stop=file.length();
            if(cover!=null){
                int len=(int)Math.min(file.length(),8192);
                byte[] tail=new byte[len];file.seek(stop-len);file.readFully(tail);
                String text=new String(tail,ISO_8859_1);
                int at=text.lastIndexOf(closing);
                require(at>=0&&text.substring(at+closing.length()).trim().isEmpty());
                stop=stop-len+at;
                // Only replace an earlier block written by this editor.
                Matcher marker=Pattern.compile("<!--tapex-cover:(\\d{1,8})-->$").matcher(text.substring(0,at));
                if(marker.find()){
                    int size=Integer.parseInt(marker.group(1));
                    long from=stop-(at-marker.start())-size;
                    require(from>end.end()&&size<12*1024*1024);
                    file.seek(from);
                    byte[] previous=new byte[size];file.readFully(previous);
                    String block=new String(previous,US_ASCII);
                    require(block.startsWith("<"+prefix+"binary id=\""+ART+"\" content-type=\"image/jpeg\">")&&
                            block.endsWith("</"+prefix+"binary>")&&block.indexOf('<',1)==block.lastIndexOf('<'));
                    stop=from;
                }
            }
            require(stop>end.end());file.seek(end.end());
            byte[] buffer=new byte[65536];
            while(file.getFilePointer()<stop){
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                int n=(int)Math.min(buffer.length,stop-file.getFilePointer());
                file.readFully(buffer,0,n);output.write(buffer,0,n);
            }
            if(cover!=null){
                byte[] start=("<"+prefix+"binary id=\""+ART+"\" content-type=\"image/jpeg\">").getBytes(US_ASCII);
                byte[] data=Base64.encode(image(false),Base64.NO_WRAP);
                byte[] finish=("</"+prefix+"binary>").getBytes(US_ASCII);
                output.write(start);output.write(data);output.write(finish);
                output.write(("<!--tapex-cover:"+(start.length+data.length+finish.length)+"-->"+closing).getBytes(US_ASCII));
            }
        }
    }

    static final class Package {
        final String path;
        final byte[] xml;
        String artwork;
        boolean png;
        Package(String path,byte[] xml){this.path=path;this.xml=xml;}
    }
    private static Document part(ZipFile zip,ZipEntry entry) throws Exception {
        require(entry!=null&&entry.getSize()<=HEADER);
        try(InputStream in=zip.getInputStream(entry)){
            byte[] data=BookMetadata.readBytes(in,HEADER+1);
            require(data.length<=HEADER);
            return parse(decode(data,data.length,encoding(data)));
        }
    }
    private static Element meta(Element parent,String name,String value){
        Element e=add(parent,"meta",null);
        e.setAttribute("name",name);e.setAttribute("content",value);
        return e;
    }
    private static void dc(Element parent,String tag,String value){
        List<Element> values=children(parent,tag);
        Element first=values.isEmpty()?null:values.get(0);
        if(first==null){
            first=parent.getOwnerDocument().createElementNS(DC,"dc:"+tag);
            first.setAttributeNS("http://www.w3.org/2000/xmlns/","xmlns:dc",DC);
            parent.appendChild(first);
        }
        first.setTextContent(value);
        first.removeAttributeNS(parent.getNamespaceURI(),"file-as");
        for(Element e:values)if(e!=first&&tag.equals("creator"))parent.removeChild(e);
        for(Element e:children(parent,"meta")){
            String ref=e.getAttribute("refines");
            if(ref.isEmpty())continue;
            for(Element old:values)if(ref.equals("#"+old.getAttribute("id"))&&
                    (old!=first||"file-as".equals(e.getAttribute("property")))){parent.removeChild(e);break;}
        }
        if(value.isEmpty())parent.removeChild(first);
    }
    private static String unusedId(Document doc,String base){
        Set<String> used=new HashSet<>();
        NodeList elements=doc.getElementsByTagName("*");
        for(int i=0;i<elements.getLength();i++)used.add(((Element)elements.item(i)).getAttribute("id"));
        String id=base;
        for(int i=1;used.contains(id);i++)id=base+"-"+i;
        return id;
    }
    private void epubSeries(Element metadata,boolean modern){
        Set<String> ids=new HashSet<>();
        for(Element e:children(metadata,"meta")){
            String ref=e.getAttribute("refines");
            if(ref.startsWith("#")&&ref.length()>1&&"series".equals(e.getTextContent().trim())&&
                    "collection-type".equals(e.getAttribute("property")))ids.add(ref);
        }
        for(Element e:children(metadata,"meta")){
            String name=e.getAttribute("name");
            if(name.equals("calibre:series")||name.equals("calibre:series_index")||
                ids.contains("#"+e.getAttribute("id"))||ids.contains(e.getAttribute("refines")))
                metadata.removeChild(e);
        }
        if(series.isEmpty())return;
        meta(metadata,"calibre:series",series);
        if(!volume.isEmpty())meta(metadata,"calibre:series_index",volume);
        if(modern){
            String id=unusedId(metadata.getOwnerDocument(),"tapex-series");
            Element name=add(metadata,"meta",null);
            name.setAttribute("property","belongs-to-collection");name.setAttribute("id",id);name.setTextContent(series);
            Element type=add(metadata,"meta",null);
            type.setAttribute("property","collection-type");type.setAttribute("refines","#"+id);type.setTextContent("series");
            if(!volume.isEmpty()){
                Element position=add(metadata,"meta",null);
                position.setAttribute("property","group-position");position.setAttribute("refines","#"+id);
                position.setTextContent(volume);
            }
        }
    }

    Package epub(ZipFile zip) throws Exception {
        String path;
        ZipEntry container=zip.getEntry("META-INF/container.xml");
        require(container!=null);
        try(InputStream in=zip.getInputStream(container)){path=BookMetadata.epubRoot(in);}
        require(path!=null);
        Document doc=part(zip,zip.getEntry(path));
        Element root=doc.getDocumentElement(),metadata=child(root,"metadata"),manifest=child(root,"manifest");
        require(metadata!=null&&manifest!=null&&child(root,"spine")!=null);
        boolean modern=root.getAttribute("version").startsWith("3");
        if(title!=null)dc(metadata,"title",title);
        if(author!=null)dc(metadata,"creator",author);
        if(series!=null)epubSeries(metadata,modern);
        String art=null;
        if(cover!=null){
            String id="";
            for(Element e:children(metadata,"meta"))if("cover".equalsIgnoreCase(e.getAttribute("name"))){
                id=e.getAttribute("content");metadata.removeChild(e);
            }
            Element target=null;
            for(Element item:children(manifest,"item")){
                List<String> props=new ArrayList<>(Arrays.asList(item.getAttribute("properties").split("\\s+")));
                if(props.remove("cover-image")){
                    target=item;
                    if(props.isEmpty())item.removeAttribute("properties");else item.setAttribute("properties",String.join(" ",props));
                }else if(target==null&&!id.isEmpty()&&id.equals(item.getAttribute("id")))target=item;
            }
            if(target!=null){
                ZipEntry stored=BookCovers.entry(zip,path,target.getAttribute("href"));
                if(stored!=null&&stored.getName().matches("(?i).*\\.(jpe?g|png)"))art=stored.getName();
            }
            if(art==null){
                String folder=path.substring(0,path.lastIndexOf('/')+1);
                String file="tapex-cover.jpg";
                for(int i=1;zip.getEntry(folder+file)!=null;i++)file="tapex-cover-"+i+".jpg";
                art=folder+file;
                target=add(manifest,"item",null);
                target.setAttribute("id",unusedId(doc,"tapex-cover"));
                target.setAttribute("href",file);
            }
            boolean png=art.toLowerCase(Locale.ROOT).endsWith(".png");
            target.setAttribute("media-type",png?"image/png":"image/jpeg");
            if(modern)target.setAttribute("properties",(target.getAttribute("properties")+" cover-image").trim());
            meta(metadata,"cover",target.getAttribute("id"));
        }
        Package result=new Package(path,encode(doc,UTF_8));
        result.artwork=art;result.png=art!=null&&art.toLowerCase(Locale.ROOT).endsWith(".png");
        return result;
    }

    Package comic(ZipFile zip) throws Exception {
        ZipEntry entry=zip.stream().filter(e->e.getName().matches("(?i)(?:.*/)?ComicInfo\\.xml")).findFirst().orElse(null);
        Document doc=entry==null?parse("<ComicInfo/>"):part(zip,entry);
        Element info=doc.getDocumentElement();
        require("ComicInfo".equals(info.getNodeName()));
        if(title!=null)field(info,"Title",title);
        if(author!=null)field(info,"Writer",author);
        if(series!=null){field(info,"Series",series);field(info,"Number",volume);}
        Package result=new Package(entry==null?"ComicInfo.xml":entry.getName(),encode(doc,UTF_8));
        if(cover!=null){
            ZipEntry first=zip.stream().filter(BookCovers::isImage)
                .min(Comparator.comparing(ZipEntry::getName,String.CASE_INSENSITIVE_ORDER)).orElseThrow(IOException::new);
            // Never replace a comic page unless the publisher explicitly marks it as the cover.
            Element pages=child(info,"Pages");
            boolean front=pages!=null&&children(pages,"Page").stream().anyMatch(e->
                "0".equals(e.getAttribute("Image"))&&"FrontCover".equals(e.getAttribute("Type")));
            require(front||first.getName().matches("(?i)(?:.*/)?(?:cover|front[-_ ]?cover)\\.(?:png|jpe?g)"));
            require(first.getName().matches("(?i).*\\.(?:png|jpe?g)"));
            result.artwork=first.getName();result.png=result.artwork.toLowerCase(Locale.ROOT).endsWith(".png");
        }
        return result;
    }
}
