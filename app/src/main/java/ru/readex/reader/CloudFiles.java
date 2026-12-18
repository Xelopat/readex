package ru.readex.reader;

import org.xmlpull.v1.XmlPullParserFactory;
import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.Credentials;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** One file per installation, never a shared last-writer-wins archive. */
final class CloudFiles {
    private static final String DAV="https://webdav.yandex.ru/Tapex/";
    private static final String API="https://www.googleapis.com/drive/v3/";
    private static final String UPLOAD="https://www.googleapis.com/upload/drive/v3/files";
    private static final Pattern NAME=Pattern.compile("tapex-v1-([a-f0-9]{32})\\.json");
    private static final MediaType JSON=MediaType.get("application/json; charset=utf-8");
    private static final int LIMIT=4*1024*1024;
    private static final OkHttpClient HTTP=new OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(10,TimeUnit.SECONDS).callTimeout(35,TimeUnit.SECONDS).build();

    static final class Problem extends IOException {
        final int label;
        Problem(int label){this.label=label;}
    }
    private final OkHttpClient client;
    private final String auth,device;
    private final boolean google;
    private final Map<String,String> files=new LinkedHashMap<>();
    private int remaining=LIMIT*3;
    private String account;

    static CloudFiles google(String token,String device){
        return new CloudFiles(true,"Bearer "+token,device,HTTP);
    }
    static CloudFiles yandex(String login,String password,String device){
        return new CloudFiles(false,Credentials.basic(login,password,StandardCharsets.UTF_8),device,HTTP);
    }
    CloudFiles(boolean google,String auth,String device,OkHttpClient client){
        this.client=client;
        if(!device.matches("[a-f0-9]{32}"))throw new IllegalArgumentException();
        this.google=google;
        this.auth=auth;
        this.device=device;
    }
    String account(){return account;}

    private Request.Builder request(String url){
        return new Request.Builder().url(url).header("Authorization",auth).header("Cache-Control","no-cache");
    }
    private Response execute(Request.Builder b,int... accepted) throws IOException {
        Response response=client.newCall(b.build()).execute();
        int code=response.code();
        for(int status:accepted)if(code==status)return response;
        response.close();
        if(code==401||code==403)throw new Problem(google?R.string.sync_google_denied:R.string.sync_yandex_denied);
        if(code==507)throw new Problem(R.string.sync_full);
        if(code==429||code>=500)throw new Problem(R.string.sync_busy);
        throw new Problem(R.string.sync_response);
    }
    private byte[] read(Response response,int limit) throws IOException {
        try(Response r=response; InputStream stream=r.body().byteStream()){
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            byte[] buf=new byte[16384];
            for(int n;(n=stream.read(buf))!=-1;){
                if(n>limit-out.size())throw new Problem(R.string.sync_large);
                out.write(buf,0,n);
            }
            return out.toByteArray();
        }
    }
    private JSONObject json(Response response) throws Exception {
        return new JSONObject(new String(read(response,512*1024),StandardCharsets.UTF_8));
    }
    private void add(String name,String value) throws IOException {
        Matcher match=NAME.matcher(name);
        if(!match.matches())return;
        if(files.put(match.group(1),value)!=null||files.size()>32)
            throw new Problem(R.string.sync_invalid);
    }
    private void listGoogle(String expected) throws Exception {
        JSONObject user=json(execute(request(API+"about?fields=user(permissionId)"),200)).getJSONObject("user");
        account=user.getString("permissionId");
        if(account.isEmpty()||expected!=null&&!account.equals(expected))throw new Problem(R.string.sync_account);
        String next="";
        for(int page=0;page<10;page++){
            HttpUrl.Builder url=HttpUrl.get(API+"files").newBuilder()
                .addQueryParameter("spaces","appDataFolder")
                .addQueryParameter("q","trashed = false and name contains 'tapex-v1-'")
                .addQueryParameter("fields","nextPageToken,incompleteSearch,files(id,name)");
            if(!next.isEmpty())url.addQueryParameter("pageToken",next);
            JSONObject result=json(execute(request(url.build().toString()),200));
            if(result.optBoolean("incompleteSearch"))throw new Problem(R.string.sync_response);
            JSONArray entries=result.getJSONArray("files");
            for(int i=0;i<entries.length();i++){
                JSONObject file=entries.getJSONObject(i);
                add(file.getString("name"),fileId(file));
            }
            next=result.optString("nextPageToken");
            if(next.isEmpty())return;
        }
        throw new Problem(R.string.sync_large);
    }
    private static String fileId(JSONObject file) throws Exception {
        String id=file.getString("id");
        if(!id.matches("[A-Za-z0-9_-]+"))throw new Problem(R.string.sync_invalid);
        return id;
    }
    private Response propfind() throws IOException {
        String xml="<propfind xmlns=\"DAV:\"><prop><resourcetype/></prop></propfind>";
        return execute(request(DAV).header("Depth","1").method("PROPFIND",
            RequestBody.create(xml,MediaType.get("application/xml; charset=utf-8"))),207,404);
    }
    private void listYandex() throws Exception {
        Response list=propfind();
        if(list.code()==404){
            list.close();
            execute(request(DAV).method("MKCOL",RequestBody.create(new byte[0],null)),201,405).close();
            list=propfind();
            if(list.code()!=207){list.close();throw new Problem(R.string.sync_response);}
        }
        parseDav(new String(read(list,512*1024),StandardCharsets.UTF_8));
    }
    void parseDav(String xml) throws Exception {
        XmlPullParser parser=XmlPullParserFactory.newInstance().newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,true);
        if(xml.contains("<!DOCTYPE"))throw new Problem(R.string.sync_invalid);
        if(parser.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL))
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false);
        parser.setInput(new StringReader(xml));
        boolean root=false;
        for(int event=parser.next();event!=XmlPullParser.END_DOCUMENT;event=parser.next()){
            if(event!=XmlPullParser.START_TAG)continue;
            if(parser.getDepth()==1)root="multistatus".equals(parser.getName())&&"DAV:".equals(parser.getNamespace());
            if(!"href".equals(parser.getName())||!"DAV:".equals(parser.getNamespace())||parser.getDepth()!=3)continue;
            // Do not follow server-supplied links with the app password.
            String path=new java.net.URI(parser.nextText()).getPath();
            if(path!=null&&path.startsWith("/Tapex/")){
                String name=path.substring(7);
                add(name,name);
            }
        }
        if(!root)throw new Problem(R.string.sync_invalid);
    }
    private byte[] download(String file) throws Exception {
        String url=google?API+"files/"+file+"?alt=media":DAV+file;
        return read(execute(request(url),200),LIMIT);
    }
    JSONArray fetch(String expected) throws Exception {
        if(google)listGoogle(expected);else listYandex();
        JSONArray docs=new JSONArray();
        for(Map.Entry<String,String> entry:files.entrySet()){
            byte[] data=download(entry.getValue());
            remaining-=data.length;
            if(remaining<0)throw new Problem(R.string.sync_large);
            JSONObject doc=new JSONObject(new String(data,StandardCharsets.UTF_8));
            if(!entry.getKey().equals(doc.getString("id")))throw new Problem(R.string.sync_invalid);
            docs.put(doc);
        }
        return docs;
    }
    void upload(JSONObject doc) throws Exception {
        if(!device.equals(doc.getString("id")))throw new Problem(R.string.sync_invalid);
        byte[] bytes=doc.toString().getBytes(StandardCharsets.UTF_8);
        if(bytes.length>LIMIT)throw new Problem(R.string.sync_large);
        String name="tapex-v1-"+device+".json";
        String file=files.get(device);
        RequestBody content=RequestBody.create(bytes,JSON);
        if(!google){
            file=name;
            Request.Builder put=request(DAV+name).put(content);
            if(!files.containsKey(device))put.header("If-None-Match","*");
            execute(put,200,201,204).close();
        }else if(file!=null){
            execute(request(UPLOAD+"/"+file+"?uploadType=media").patch(content),200).close();
        }else{
            JSONObject meta=new JSONObject().put("name",name).put("parents",new JSONArray().put("appDataFolder"));
            RequestBody body=new MultipartBody.Builder().setType(MediaType.get("multipart/related"))
                .addPart(RequestBody.create(meta.toString(),JSON)).addPart(content).build();
            file=fileId(json(execute(request(UPLOAD+"?uploadType=multipart&fields=id").post(body),200,201)));
        }
        MessageDigest sha=MessageDigest.getInstance("SHA-256");
        if(!MessageDigest.isEqual(sha.digest(bytes),sha.digest(download(file))))
            throw new Problem(R.string.sync_verify);
    }
}
