package se.farmfield.healthbridge;

import android.content.Context;
import org.json.JSONObject;
import se.farmfield.healthbridge.chatgpt.SecureTokenStore;

/** Token-only Zepp Cloud persistence. The Zepp password is never saved. */
final class ZeppSessionStore {
    private static final String KEY="zepp_web_session_v1";
    private final SecureTokenStore secure;
    ZeppSessionStore(Context context){secure=new SecureTokenStore(context.getApplicationContext());}
    boolean connected(){return secure.has(KEY);}
    ZeppCloudClient.Session load(){
        try{
            String value=secure.get(KEY);
            if(value.isEmpty())return null;
            JSONObject json=new JSONObject(value);
            String token=json.optString("token",""),userId=json.optString("user_id",""),country=json.optString("country","");
            return token.isEmpty()||userId.isEmpty()?null:new ZeppCloudClient.Session(token,userId,country);
        }catch(Exception unreadable){return null;}
    }
    void save(ZeppCloudClient.Session session) throws Exception {
        secure.put(KEY,new JSONObject().put("token",session.token).put("user_id",session.userId).put("country",session.country).toString());
    }
    void clear(){secure.remove(KEY);}
}
