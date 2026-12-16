package se.farmfield.healthbridge;

import org.json.*;
import java.time.*;
import java.util.*;

/**
 * Zepp Cloud carries one base64 JSON summary per date. Its slp object holds the
 * session bounds (st/ed), deep (dp), light (lt), awake (wk) and a source label.
 * Only the main nightly session is used; naps and partial captures stay in Health Connect.
 */
final class ZeppSleep {
    static final String SOURCE="com.huami.watch.hmwatchmanager";
    static final String ID_PREFIX="zepp-cloud:";
    static final double MIN_NIGHT_MIN=180;

    static final class Night {
        final LocalDate wakeDate;final Instant start,end;
        final double asleepMin,sessionMin;final Double deepMin,lightMin,remMin,awakeMin;
        Night(LocalDate wakeDate,Instant start,Instant end,double asleepMin,double sessionMin,Double deepMin,Double lightMin,Double remMin,Double awakeMin){
            this.wakeDate=wakeDate;this.start=start;this.end=end;this.asleepMin=asleepMin;this.sessionMin=sessionMin;
            this.deepMin=deepMin;this.lightMin=lightMin;this.remMin=remMin;this.awakeMin=awakeMin;
        }
        String id(){return ID_PREFIX+wakeDate;}
        ExportRecord record(){
            var record=new ExportRecord(id(),"sleep",SOURCE,start,end);record.name="Sleep";
            record.value("sleep_min",asleepMin);record.value("sleep_session_min",sessionMin);
            record.value("deep_min",deepMin);record.value("light_min",lightMin);record.value("rem_min",remMin);record.value("awake_min",awakeMin);
            record.day(wakeDate).putAll(record.values);
            return record;
        }
    }

    private ZeppSleep(){}

    static List<Night> parse(JSONObject root,ZoneId zone) {
        JSONArray data=root==null?null:root.optJSONArray("data");
        if(data==null)return List.of();
        Map<LocalDate,Night> nights=new TreeMap<>();
        for(int index=0;index<data.length();index++){
            JSONObject item=data.optJSONObject(index);if(item==null)continue;
            String summary=item.optString("summary","");if(summary.isEmpty())continue;
            JSONObject decoded;
            try{decoded=new JSONObject(new String(Base64.getDecoder().decode(summary),java.nio.charset.StandardCharsets.UTF_8));}
            catch(Exception ignored){continue;}
            JSONObject sleep=decoded.optJSONObject("slp");if(sleep==null)continue;
            long start=sleep.optLong("st",0),end=sleep.optLong("ed",0);
            if(start<=0||end<=start)continue;
            double sessionMin=(end-start)/60d;
            Double awake=sleep.has("wk")&&sleep.optInt("wk",-1)>=0?(double)sleep.optInt("wk"):null;
            double asleep=awake==null?sessionMin:Math.max(0,sessionMin-awake);
            if(asleep<MIN_NIGHT_MIN)continue;
            Double deep=sleep.has("dp")&&sleep.optInt("dp",-1)>=0?(double)sleep.optInt("dp"):null;
            Double light=sleep.has("lt")&&sleep.optInt("lt",-1)>=0?(double)sleep.optInt("lt"):null;
            Double rem=deep==null||light==null?null:Math.max(0,asleep-deep-light);
            LocalDate wakeDate;
            try{wakeDate=Instant.ofEpochSecond(end).atZone(zone).toLocalDate();}
            catch(Exception ignored){
                try{wakeDate=LocalDate.parse(item.optString("date_time",""));}catch(Exception missing){continue;}
            }
            var night=new Night(wakeDate,Instant.ofEpochSecond(start),Instant.ofEpochSecond(end),asleep,sessionMin,deep,light,rem,awake);
            Night existing=nights.get(wakeDate);
            // A repeated date keeps the longest measured night, never a partial duplicate.
            if(existing==null||night.asleepMin>existing.asleepMin)nights.put(wakeDate,night);
        }
        return new ArrayList<>(nights.values());
    }
}
