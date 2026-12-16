package se.farmfield.healthbridge;

import org.json.*;
import java.time.*;
import java.util.*;

/** Normalized read-only source record. Health Connect IDs remain the identity. */
final class ExportRecord {
    final String id, type, source;
    final Instant start, end;
    String name = "";
    final Map<String, Double> values = new TreeMap<>();
    final Map<LocalDate, Map<String, Double>> days = new TreeMap<>();
    ExportRecord(String id, String type, String source, Instant start, Instant end) {
        this.id=id; this.type=type; this.source=source; this.start=start; this.end=end;
    }
    void value(String key, Double value) { if(value!=null && Double.isFinite(value)) values.put(key,value); }
    Map<String,Double> day(LocalDate date) { return days.computeIfAbsent(date, ignored -> new TreeMap<>()); }
    void sample(LocalDate date, String key, double value) {
        var bucket=day(date); bucket.merge(key+"_sum",value,Double::sum); bucket.merge(key+"_count",1d,Double::sum);
    }
    static boolean measurementType(String type) { return !Set.of("heart_rate","steps","distance","active_calories","total_calories").contains(type); }
    boolean measurement() { return measurementType(type); }
    JSONObject json() throws JSONException {
        var buckets=new JSONObject(); for(var entry:days.entrySet()) buckets.put(entry.getKey().toString(),new JSONObject(entry.getValue()));
        return new JSONObject().put("id",id).put("type",type).put("source",source).put("start",start.toString()).put("end",end.toString())
            .put("name",name).put("values",new JSONObject(values)).put("days",buckets);
    }
    static Map<String,Double> numbers(JSONObject json) throws JSONException {
        Map<String,Double> values=new TreeMap<>(); var keys=json.keys(); while(keys.hasNext()){String key=keys.next();values.put(key,json.getDouble(key));}return values;
    }
    static ExportRecord parse(String text) throws JSONException {
        JSONObject json=new JSONObject(text); var record=new ExportRecord(json.getString("id"),json.getString("type"),json.getString("source"),Instant.parse(json.getString("start")),Instant.parse(json.getString("end")));
        record.name=json.optString("name");record.values.putAll(numbers(json.getJSONObject("values")));
        var days=json.getJSONObject("days");var keys=days.keys();while(keys.hasNext()){String date=keys.next();record.day(LocalDate.parse(date)).putAll(numbers(days.getJSONObject(date)));}return record;
    }
}
