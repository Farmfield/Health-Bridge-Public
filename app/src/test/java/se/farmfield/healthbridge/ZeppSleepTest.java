package se.farmfield.healthbridge;

import org.json.*;
import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static org.junit.Assert.*;

public class ZeppSleepTest {
    private static String summary(long start,long end,int awake,int deep,int light){
        var sleep=new JSONObject();
        try{
            sleep.put("st",start).put("ed",end).put("wk",awake).put("dp",deep).put("lt",light).put("sleepSource","run.9572611.huami.com");
            var decoded=new JSONObject().put("slp",sleep);
            return Base64.getEncoder().encodeToString(decoded.toString().getBytes(StandardCharsets.UTF_8));
        }catch(JSONException impossible){throw new IllegalStateException(impossible);}
    }
    private static JSONObject root(String... summaries){
        try{
            var data=new JSONArray();
            for(String summary:summaries)data.put(new JSONObject().put("summary",summary));
            return new JSONObject().put("data",data);
        }catch(JSONException impossible){throw new IllegalStateException(impossible);}
    }
    @Test public void parsesThePublishedNightIntoTheDailyColumns(){
        ZoneId zone=ZoneId.of("Europe/Stockholm");
        long start=Instant.parse("2026-12-13T03:30:00Z").getEpochSecond(),end=Instant.parse("2026-12-13T10:44:00Z").getEpochSecond();
        var nights=ZeppSleep.parse(root(summary(start,end,8,119,159)),zone);
        assertEquals(1,nights.size());
        var night=nights.get(0);
        assertEquals(LocalDate.of(2026,12,13),night.wakeDate);
        assertEquals(Instant.ofEpochSecond(start),night.start);
        assertEquals(Instant.ofEpochSecond(end),night.end);
        assertEquals(434d,night.sessionMin,0.001);
        assertEquals(426d,night.asleepMin,0.001);
        assertEquals(8d,night.awakeMin,0.001);
        assertEquals(119d,night.deepMin,0.001);
        assertEquals(159d,night.lightMin,0.001);
        assertEquals(148d,night.remMin,0.001);
        var record=night.record();
        assertEquals(ZeppSleep.ID_PREFIX+"2026-12-13",record.id);
        assertEquals(ZeppSleep.SOURCE,record.source);
        assertEquals(426d,record.values.get("sleep_min"),0.001);
        assertEquals(426d,record.day(LocalDate.of(2026,12,13)).get("sleep_min"),0.001);
    }
    @Test public void napsAndPartialCapturesNeverBecomeTheNight(){
        ZoneId zone=ZoneId.of("Europe/Stockholm");
        long start=Instant.parse("2026-12-12T22:23:00Z").getEpochSecond(),end=Instant.parse("2026-12-13T00:42:00Z").getEpochSecond();
        assertEquals(List.of(),ZeppSleep.parse(root(summary(start,end,46,0,68)),zone));
    }
    @Test public void aRepeatedDateKeepsTheLongestNight(){
        ZoneId zone=ZoneId.of("Europe/Stockholm");
        long a=Instant.parse("2026-12-13T03:30:00Z").getEpochSecond(),b=Instant.parse("2026-12-13T06:00:00Z").getEpochSecond();
        var nights=ZeppSleep.parse(root(summary(a,b,3,40,80),summary(a,a+7*3600,5,100,150)),zone);
        assertEquals(1,nights.size());
        assertEquals(415d,nights.get(0).asleepMin,0.001);
    }
}
