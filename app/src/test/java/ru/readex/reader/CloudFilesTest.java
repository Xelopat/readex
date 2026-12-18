package ru.readex.reader;

import java.util.ArrayDeque;
import java.util.Arrays;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

/** Synthetic server replies. No traffic, personal credentials or book files. */
public class CloudFilesTest {
    private static final String ID="0123456789abcdef0123456789abcdef";
    private static final String NAME="tapex-v1-"+ID+".json";
    private static final String DATA;
    static {
        try{DATA=new JSONObject().put("id",ID).put("version",1).put("books",new JSONObject()).toString();}
        catch(org.json.JSONException e){throw new AssertionError(e);}
    }
    private static final String USER="{\"user\":{\"permissionId\":\"123\"}}";
    private static final String DAV="<d:multistatus xmlns:d='DAV:'><d:response><d:href>/Tapex/</d:href></d:response>"+
        "<d:response><d:href>https://unrelated.example/test.json</d:href></d:response></d:multistatus>";
    private final ArrayDeque<String> script=new ArrayDeque<>();

    private CloudFiles client(boolean google,String... replies){
        script.addAll(Arrays.asList(replies));
        String auth=google?"Bearer demo":"Basic mock";
        OkHttpClient http=new OkHttpClient.Builder().addInterceptor(chain->{
            Request r=chain.request();
            assertTrue(r.isHttps());
            assertEquals(google?"www.googleapis.com":"webdav.yandex.ru",r.url().host());
            assertEquals(auth,r.header("Authorization"));
            String[] step=script.remove().split(" ",4);
            assertEquals(step[0],r.method());
            assertEquals(step[1],r.url().encodedPath());
            if("PROPFIND".equals(step[0]))assertEquals("1",r.header("Depth"));
            if(step[1].equals("/drive/v3/files"))assertEquals("appDataFolder",r.url().queryParameter("spaces"));
            if(step[0].equals("POST")||step[0].equals("PUT")||step[0].equals("PATCH")){
                Buffer body=new Buffer();
                r.body().writeTo(body);
                String payload=body.readUtf8();
                assertTrue(payload.contains(DATA));
                if("POST".equals(step[0])){
                    assertTrue(payload.contains("appDataFolder")&&payload.contains(NAME));
                    assertEquals("multipart",r.url().queryParameter("uploadType"));
                }
            }
            return new Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(Integer.parseInt(step[2]))
                .message("test").body(ResponseBody.create(step.length>3?step[3]:"",null)).build();
        }).build();
        return new CloudFiles(google,auth,ID,http);
    }

    @Test public void yandexCreatesFolderWritesOwnFileAndReadsBack()throws Exception{
        CloudFiles store=client(false,"PROPFIND /Tapex/ 404","MKCOL /Tapex/ 201","PROPFIND /Tapex/ 207 "+DAV,
            "PUT /Tapex/"+NAME+" 201","GET /Tapex/"+NAME+" 200 "+DATA);
        assertEquals(0,store.fetch(null).length());
        store.upload(new JSONObject(DATA));
        assertTrue(script.isEmpty());
    }
    @Test public void yandexRejectsCorruptReadback()throws Exception{
        String list=DAV.replace("</d:multistatus>","<d:response><d:href>/Tapex/"+NAME+"</d:href></d:response></d:multistatus>");
        CloudFiles store=client(false,"PROPFIND /Tapex/ 207 "+list,"GET /Tapex/"+NAME+" 200 "+DATA,
            "PUT /Tapex/"+NAME+" 204","GET /Tapex/"+NAME+" 200 corrupted");
        assertEquals(1,store.fetch(null).length());
        assertEquals(R.string.sync_verify,assertThrows(CloudFiles.Problem.class,
            ()->store.upload(new JSONObject(DATA))).label);
        assertTrue(script.isEmpty());
    }
    @Test public void googleCreatesPrivateFile()throws Exception{
        CloudFiles store=client(true,"GET /drive/v3/about 200 "+USER,"GET /drive/v3/files 200 {\"files\":[]}",
            "POST /upload/drive/v3/files 200 {\"id\":\"item\"}","GET /drive/v3/files/item 200 "+DATA);
        store.fetch(null);
        assertEquals("123",store.account());
        store.upload(new JSONObject(DATA));
        assertTrue(script.isEmpty());
    }
    @Test public void googlePaginationAndUpdate()throws Exception{
        CloudFiles store=client(true,"GET /drive/v3/about 200 "+USER,
            "GET /drive/v3/files 200 {\"files\":[],\"nextPageToken\":\"more\"}",
            "GET /drive/v3/files 200 {\"files\":[{\"id\":\"orig\",\"name\":\""+NAME+"\"}]}",
            "GET /drive/v3/files/orig 200 "+DATA,"PATCH /upload/drive/v3/files/orig 200 {}",
            "GET /drive/v3/files/orig 200 "+DATA);
        assertEquals(1,store.fetch("123").length());
        store.upload(new JSONObject(DATA));
        assertTrue(script.isEmpty());
    }
    @Test public void neverUploadsToDifferentAccount()throws Exception{
        CloudFiles store=client(true,"GET /drive/v3/about 200 "+USER);
        assertEquals(R.string.sync_account,assertThrows(CloudFiles.Problem.class,()->store.fetch("other")).label);
        assertTrue(script.isEmpty());
    }
    @Test public void rejectedPasswordDoesNotCreateAnything()throws Exception{
        CloudFiles store=client(false,"PROPFIND /Tapex/ 401");
        assertEquals(R.string.sync_yandex_denied,assertThrows(CloudFiles.Problem.class,()->store.fetch(null)).label);
        assertTrue(script.isEmpty());
    }
}
