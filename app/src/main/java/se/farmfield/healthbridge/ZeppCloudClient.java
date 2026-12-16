package se.farmfield.healthbridge;

import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Minimal Zepp Cloud client: web sign-in, then the same band data the Zepp app reads. */
final class ZeppCloudClient {
    static final class Session {
        final String token,userId,country;
        Session(String token,String userId,String country){this.token=token;this.userId=userId;this.country=country;}
        @Override public String toString(){return "ZeppSession(redacted)";}
    }
    static final class Failure extends Exception {
        final boolean reconnect;
        Failure(String message){this(message,false);}
        Failure(String message,boolean reconnect){super(message);this.reconnect=reconnect;}
    }
    private static final String USER_HOST="https://api-user.huami.com";
    private static final String API_HOST="https://api-mifit.zepp.com";
    private static final String APP="com.huami.webapp";
    private static final int MAX_BYTES=32*1024*1024;

    private static final class Response {
        final int status;final JSONObject json;final String location;
        Response(int status,JSONObject json,String location){this.status=status;this.json=json;this.location=location;}
    }

    Session login(String email,String password,String country) throws Failure {
        String address=email==null?"":email.trim();
        if(address.isEmpty()||password==null||password.isEmpty())throw new Failure("Enter your Zepp email and password.");
        if(country==null||!country.matches("[A-Za-z]{2}"))throw new Failure("Use a two-letter country code, for example SE.");
        String codeCountry=country.toUpperCase(Locale.ROOT);
        Map<String,String> web=Map.of("app_name",APP,"appname",APP,"appplatform","web",
                "Origin","https://user.zepp.com","Referer","https://user.zepp.com/","User-Agent","Mozilla/5.0");
        String encodedEmail=URLEncoder.encode(address,StandardCharsets.UTF_8).replace("+","%20");
        Response registration=request(USER_HOST+"/registrations/"+encodedEmail+"/tokens","POST",form(
                "client_id","HuaMi","country_code",codeCountry,"json_response","true","name",address,
                "password",password,"redirect_uri","https://s3-us-west-2.amazonaws.com/hm-registration/successsignin.html",
                "state","REDIRECTION","token","access"),web);
        String code=null;
        if(registration.location!=null){
            try{code=queryValue(registration.location,"access");}catch(Exception ignored){}
        }
        if(code==null||code.isEmpty())code=registration.json.optString("access",registration.json.optString("code",""));
        if(code.isEmpty()||code.matches("\\d+"))throw new Failure("Zepp sign-in failed. Check your email, password and account country.");
        Response login=request(API_HOST+"/v2/client/login","POST",form(
                "allow_registration","false","app_name",APP,"app_version","1.0.0","code",code,"country_code",codeCountry,
                "device_id","web_"+UUID.randomUUID(),"device_model","web",
                "dn","api-mifit.zepp.com,api-user.zepp.com,api-watch.zepp.com,auth.zepp.com",
                "grant_type","access_token","source",APP,"third_name","huami"),web);
        JSONObject info=login.json.optJSONObject("token_info");
        String loginToken=info==null?"":info.optString("login_token","");
        String userId=info==null?"":info.optString("user_id","");
        if(login.status!=200||loginToken.isEmpty()||userId.isEmpty())throw new Failure("Zepp did not issue a web session. Try again later.");
        String query=encode(form("app_name",APP,"dn","api-mifit.zepp.com,api-user.zepp.com,auth.zepp.com","login_token",loginToken));
        Response tokens=request(API_HOST+"/v1/client/app_tokens?"+query,"GET",null,web);
        JSONObject issued=tokens.json.optJSONObject("token_info");
        String token=issued==null?"":issued.optString("app_token","");
        if(tokens.status!=200||token.isEmpty())throw new Failure("Zepp did not issue a data session. Try again later.");
        return new Session(token,userId,codeCountry);
    }

    JSONObject bandData(Session session,LocalDate from,LocalDate to) throws Failure {
        Map<String,String> headers=new LinkedHashMap<>();
        headers.put("apptoken",session.token);headers.put("country",session.country);headers.put("appplatform","android_phone");
        headers.put("timezone",ZoneId.systemDefault().getId());headers.put("channel","a100900101016");
        headers.put("vb","202509151347");headers.put("cv","151689_9.12.5");headers.put("appname","com.huami.midong");
        headers.put("v","2.0");headers.put("vn","9.12.5");headers.put("lang","en_US");
        headers.put("User-Agent","Zepp/9.12.5 (Pixel 4; Android 12; Density/2.75)");
        headers.put("hm-privacy-diagnostics","false");headers.put("hm-privacy-ceip","false");
        Map<String,String> params=new LinkedHashMap<>();
        params.put("query_type","detail");params.put("device_type","android_phone");params.put("userid",session.userId);
        params.put("from_date",from.toString());params.put("to_date",to.toString());
        return get(session,API_HOST+"/v1/data/band_data.json?"+encode(params),headers);
    }

    private JSONObject get(Session session,String url,Map<String,String> headers) throws Failure {
        for(int attempt=0;attempt<3;attempt++){
            Response response=request(url,"GET",null,headers);
            if(response.status==401||response.status==403)throw new Failure("Zepp session expired. Reconnect Zepp Cloud in Health Bridge.",true);
            if((response.status==429||response.status>=500)&&attempt<2){
                try{Thread.sleep(1000L<<attempt);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new Failure("Zepp Cloud request was interrupted.");}
                continue;
            }
            if(response.status!=200)throw new Failure("Zepp Cloud request failed (HTTP "+response.status+").");
            JSONObject error=response.json.optJSONObject("error");
            if(error!=null&&error.optInt("code",0)!=0)throw new Failure("Zepp Cloud rejected the request.");
            return response.json;
        }
        throw new Failure("Zepp Cloud is temporarily unavailable.");
    }

    private Response request(String url,String method,Map<String,String> form,Map<String,String> headers) throws Failure {
        URL target;
        try{target=new URL(url);}catch(MalformedURLException invalid){throw new Failure("Zepp Cloud address is invalid.");}
        if(!"https".equals(target.getProtocol())||!Set.of("api-user.huami.com","api-mifit.zepp.com").contains(target.getHost()))
            throw new Failure("Zepp Cloud address is not allowed.");
        HttpURLConnection connection=null;
        try{
            connection=(HttpURLConnection)target.openConnection();
            connection.setRequestMethod(method);connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15000);connection.setReadTimeout(40000);
            connection.setRequestProperty("Accept","application/json");connection.setRequestProperty("Accept-Encoding","gzip");
            if(headers!=null)for(var entry:headers.entrySet())connection.setRequestProperty(entry.getKey(),entry.getValue());
            if(form!=null){
                connection.setDoOutput(true);connection.setRequestProperty("Content-Type","application/x-www-form-urlencoded");
                try(var output=connection.getOutputStream()){output.write(encode(form).getBytes(StandardCharsets.UTF_8));}
            }
            int status=connection.getResponseCode();
            InputStream stream=status>=400?connection.getErrorStream():connection.getInputStream();
            String body="";
            if(stream!=null){
                InputStream input="gzip".equalsIgnoreCase(connection.getContentEncoding())?new GZIPInputStream(stream):stream;
                try(var buffer=new ByteArrayOutputStream()){
                    var chunk=new byte[8192];int read;
                    while((read=input.read(chunk))>=0){
                        if(buffer.size()+read>MAX_BYTES)throw new Failure("Zepp Cloud response is too large.");
                        buffer.write(chunk,0,read);
                    }
                    body=buffer.toString(StandardCharsets.UTF_8.name());
                }finally{input.close();}
            }
            JSONObject json;
            try{json=new JSONObject(body);}catch(JSONException unreadable){
                if(status!=200)json=new JSONObject();else throw new Failure("Zepp Cloud returned an unreadable response (HTTP "+status+").");
            }
            return new Response(status,json,connection.getHeaderField("Location"));
        }catch(IOException error){
            throw new Failure("Could not reach Zepp Cloud. Check the connection and try again.");
        }finally{if(connection!=null)connection.disconnect();}
    }

    private static String queryValue(String url,String key) throws Exception {
        String query=new URL(url).getQuery();
        if(query==null)return null;
        for(String pair:query.split("&")){
            String[] parts=pair.split("=",2);
            if(parts.length==2&&parts[0].equals(key))return URLDecoder.decode(parts[1],StandardCharsets.UTF_8);
        }
        return null;
    }

    private static Map<String,String> form(String... pairs){
        var values=new LinkedHashMap<String,String>();
        for(int index=0;index+1<pairs.length;index+=2)values.put(pairs[index],pairs[index+1]);
        return values;
    }

    private static String encode(Map<String,String> values){
        var result=new StringBuilder();
        for(var entry:values.entrySet()){
            if(result.length()>0)result.append('&');
            result.append(URLEncoder.encode(entry.getKey(),StandardCharsets.UTF_8)).append('=')
                    .append(URLEncoder.encode(entry.getValue()==null?"":entry.getValue(),StandardCharsets.UTF_8));
        }
        return result.toString();
    }
}
