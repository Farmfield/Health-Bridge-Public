package se.farmfield.healthbridge;

import fi.iki.elonen.NanoHTTPD;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

public class JsonRequestTest {
    private String send(boolean fixed,String type,String payload) throws Exception {
        NanoHTTPD server=new NanoHTTPD("127.0.0.1",0){
            @Override public Response serve(IHTTPSession request){
                try{
                    JSONObject body;
                    if(fixed)body=JsonRequest.read(request);
                    else{Map<String,String> files=new HashMap<>();request.parseBody(files);body=new JSONObject(files.get("postData"));}
                    return newFixedLengthResponse(Response.Status.OK,"application/json; charset=UTF-8",body.toString());
                }catch(Exception error){return newFixedLengthResponse(Response.Status.INTERNAL_ERROR,"text/plain",error.toString());}
            }
        };
        server.start();
        try{
            HttpURLConnection connection=(HttpURLConnection)new URL("http://127.0.0.1:"+server.getListeningPort()+"/meal").openConnection();
            connection.setConnectTimeout(3000);connection.setReadTimeout(3000);connection.setRequestMethod("POST");connection.setRequestProperty("Content-Type",type);connection.setDoOutput(true);
            try(var out=connection.getOutputStream()){out.write(payload.getBytes(StandardCharsets.UTF_8));}
            assertEquals(200,connection.getResponseCode());
            try(var input=connection.getInputStream()){return new String(input.readAllBytes(),StandardCharsets.UTF_8);}
            finally{connection.disconnect();}
        }finally{server.stop();}
    }
    @Test public void reproducesTheOldParserCorruptingEachSwedishUtf8Byte() throws Exception {
        String body="{\"foodName\":\"Tv\u00e5 \u00e4gg m. Caviar\"}";
        assertEquals("Tv\ufffd\ufffd \ufffd\ufffdgg m. Caviar",new JSONObject(send(false,"application/json",body)).getString("foodName"));
    }
    @Test public void missingCharsetPreservesSwedishLettersAndOtherUnicode() throws Exception {
        String name="Tv\u00e5 \u00e4gg med sm\u00f6r \u00c5 \u00c4 \u00d6 \ud83e\udd5a";
        String body=new JSONObject().put("foodName",name).put("kcal",290).toString();
        for(String type:new String[]{"application/json","application/json; charset=UTF-8"}){
            JSONObject actual=new JSONObject(send(true,type,body));assertEquals(name,actual.getString("foodName"));assertEquals(290,actual.getInt("kcal"));
        }
    }
    @Test public void existingAsciiAndJsonEscapesStillWork() throws Exception {
        assertEquals("Two eggs",new JSONObject(send(true,"application/json","{\"foodName\":\"Two eggs\"}")).getString("foodName"));
        String escaped="{\"foodName\":\"Tv"+"\\u00e5 "+"\\u00e4gg\"}";
        assertEquals("Tv\u00e5 \u00e4gg",new JSONObject(send(true,"application/json",escaped)).getString("foodName"));
    }
}
