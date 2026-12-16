package se.farmfield.healthbridge;

import fi.iki.elonen.NanoHTTPD;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** JSON is UTF-8 even when old clients omit its optional charset parameter. */
final class JsonRequest {
    static JSONObject read(NanoHTTPD.IHTTPSession session) throws Exception {
        Map<String,String> headers=session.getHeaders();
        String type=headers.getOrDefault("content-type", "application/json");
        String lower=type.toLowerCase(Locale.ROOT);
        if(lower.startsWith("application/json") && !lower.contains("charset="))
            headers.put("content-type",type+"; charset=UTF-8");
        Map<String,String> files=new HashMap<>();
        session.parseBody(files);
        return new JSONObject(files.getOrDefault("postData","{}"));
    }
}
