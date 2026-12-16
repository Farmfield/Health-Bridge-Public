package se.farmfield.healthbridge;

import android.app.*;
import android.content.Intent;
import android.os.IBinder;
import fi.iki.elonen.NanoHTTPD;
import org.json.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.text.DateFormat;

public final class MealService extends Service {
    private volatile NanoHTTPD server;
    private HealthStore store;
    private ZeppRefresh zeppRefresh;
    private final ScheduledExecutorService monitor = Executors.newSingleThreadScheduledExecutor();
    private final String instance = UUID.randomUUID().toString();
    private final long startedAt = System.currentTimeMillis();
    private volatile boolean stopping;
    private volatile boolean portConflict;
    private volatile long lastContactAt;
    private String notificationText;
    private String pairingToken;
    public void onCreate() {
        super.onCreate(); store = new HealthStore(this); zeppRefresh = new ZeppRefresh(this);
        pairingToken = Pairing.token(this);
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel("bridge", "Health Bridge", NotificationManager.IMPORTANCE_LOW));
        lastContactAt = getSharedPreferences("bridge", MODE_PRIVATE).getLong("lastContactAt", 0);
        startForeground(1, notification("Health Bridge · Connecting…"));
        monitor.scheduleWithFixedDelay(this::checkReceiver, 0, 30, TimeUnit.SECONDS);
    }
    private Notification notification(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        String detail = lastContactAt == 0 ? "No watch contact yet" : "Last watch contact: " + DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(lastContactAt));
        ExportSettings export = new ExportSettings(this);
        if (export.enabled()) {
            String last = export.lastSuccess();
            String when = "";
            try { if (!last.isEmpty()) when = "\nLast export: " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date.from(java.time.Instant.parse(last))); }
            catch (java.time.DateTimeException ignored) { }
            detail += "\nHealth file: " + export.status() + (last.isEmpty() ? "\nNo completed export yet." : when);
        }
        if (portConflict) detail += "\nRelay port " + BuildConfig.RELAY_PORT + " is in use. Stop the other relay (for example another Health Bridge edition) or restart the watch connection.";
        return new Notification.Builder(this, "bridge").setSmallIcon(R.drawable.ic_bridge_notification)
            .setColor(BridgeUi.ORANGE)
            .setContentTitle(text).setContentText(detail).setStyle(new Notification.BigTextStyle().bigText(detail))
            .setContentIntent(open).setOnlyAlertOnce(true).setOngoing(true).build();
    }
    private boolean responds() {
        if (server == null || !server.isAlive()) return false;
        try { return instance.equals(new JSONObject(BridgeProbe.read(BuildConfig.RELAY_PORT, pairingToken)).optString("instance")); }
        catch (Exception error) { return false; }
    }
    private void restartReceiver() throws Exception {
        if (server != null) server.stop();
        server = null;
        if (stopping) throw new IllegalStateException("Stopped");
        var candidate = new NanoHTTPD("127.0.0.1", BuildConfig.RELAY_PORT) {
            public Response serve(IHTTPSession session) { return handle(session); }
        };
        try {
            candidate.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false);
        } catch (java.io.IOException error) {
            // The loopback port is held by another relay, e.g. the private Health Bridge edition.
            portConflict = true;
            throw error;
        }
        server = candidate;
        portConflict = false;
    }
    private void checkReceiver() {
        if (stopping) return;
        if (!BridgeStartup.enabled(this)) { stopSelf(); return; }
        boolean listening = ReceiverRecovery.check(new ReceiverRecovery.Receiver() {
            public boolean responds() { return !stopping && MealService.this.responds(); }
            public void restart() throws Exception { restartReceiver(); }
        });
        if (stopping) return;
        String text = !listening ? (portConflict ? "Health Bridge \u2014 Port " + BuildConfig.RELAY_PORT + " in use" : "Health Bridge \u2014 Reconnecting.") :
            !store.allowed(HealthStore.READ) || !store.allowed(HealthStore.WRITE) ? "Health Bridge \u2014 Access needed" : "Health Bridge \u2014 Running";
        ExportSettings export = new ExportSettings(this);
        String key = text + ":" + lastContactAt + ":" + export.enabled() + ":" + export.status() + ":" + export.lastSuccess();
        if (!key.equals(notificationText)) {
            notificationText = key;
            getSystemService(NotificationManager.class).notify(1, notification(text));
        }
    }
    public int onStartCommand(Intent intent, int flags, int id) {
        if (!BridgeStartup.enabled(this)) { stopSelf(); return START_NOT_STICKY; }
        monitor.execute(this::checkReceiver);
        return START_STICKY;
    }
    public IBinder onBind(Intent intent) { return null; }
    public void onDestroy() { stopping = true; monitor.shutdownNow(); if (server != null) server.stop(); stopForeground(STOP_FOREGROUND_REMOVE); super.onDestroy(); }
    private NanoHTTPD.Response json(NanoHTTPD.Response.Status status, JSONObject body) {
        NanoHTTPD.Response response = NanoHTTPD.newFixedLengthResponse(status, "application/json", body.toString());
        response.addHeader("Cache-Control", "no-store"); return response;
    }
    private static Double nutrient(JSONObject body, String key) throws JSONException { return body.has(key) && !body.isNull(key) ? body.getDouble(key) : null; }
    private NanoHTTPD.Response handle(NanoHTTPD.IHTTPSession request) {
        try {
            String authorization = request.getHeaders().getOrDefault("authorization", "");
            if (!MessageDigest.isEqual(authorization.getBytes(StandardCharsets.UTF_8), ("Bearer " + pairingToken).getBytes(StandardCharsets.UTF_8)))
                return json(NanoHTTPD.Response.Status.UNAUTHORIZED, new JSONObject().put("error", "Pairing required"));
            if (request.getMethod() == NanoHTTPD.Method.GET && request.getUri().equals("/health"))
                return json(NanoHTTPD.Response.Status.OK, new JSONObject().put("receiver", "listening").put("instance", instance)
                    .put("version", BuildConfig.VERSION_NAME).put("startedAt", startedAt).put("lastContactAt", lastContactAt)
                    .put("nutritionReady", store.allowed(HealthStore.READ) && store.allowed(HealthStore.WRITE)));
            lastContactAt = System.currentTimeMillis();
            getSharedPreferences("bridge", MODE_PRIVATE).edit().putLong("lastContactAt", lastContactAt).apply();
            if (request.getMethod() == NanoHTTPD.Method.GET && request.getUri().equals("/status"))
                return json(NanoHTTPD.Response.Status.OK, store.status());
            if (request.getMethod() == NanoHTTPD.Method.GET && request.getUri().equals("/foods"))
                return json(NanoHTTPD.Response.Status.OK, new FoodCatalog(this).read());
            if (request.getMethod() == NanoHTTPD.Method.POST && request.getUri().equals("/zepp/refresh")) {
                // Diagnostic uses the same native launch path, without creating health data.
                zeppRefresh.confirmed("test-" + UUID.randomUUID());
                return json(NanoHTTPD.Response.Status.OK, new JSONObject().put("status", "requested"));
            }
            if (request.getMethod() == NanoHTTPD.Method.POST && request.getUri().equals("/export/sync")) {
                ExportSettings export=new ExportSettings(this);
                if(!export.enabled())return json(NanoHTTPD.Response.Status.OK,new JSONObject().put("status","disabled"));
                HealthExportWorker.now(this);
                return json(NanoHTTPD.Response.Status.OK,new JSONObject().put("status","queued"));
            }
            if (request.getMethod() == NanoHTTPD.Method.GET && request.getUri().equals("/nutrition/today"))
                return json(NanoHTTPD.Response.Status.OK,store.inspectToday());
            if (request.getMethod() == NanoHTTPD.Method.GET && request.getUri().equals("/hrv/today")) {
                try { return json(NanoHTTPD.Response.Status.OK, store.hrvToday()); }
                catch (Exception error) { return json(NanoHTTPD.Response.Status.OK, new JSONObject().put("status", "unavailable")); }
            }
            if (request.getMethod() == NanoHTTPD.Method.GET && request.getUri().equals("/energy/today")) {
                try { return json(NanoHTTPD.Response.Status.OK, store.energyToday()); }
                catch (Exception error) { return json(NanoHTTPD.Response.Status.OK, new JSONObject().put("status", "unavailable")); }
            }
            if (request.getMethod() != NanoHTTPD.Method.POST || !List.of("/meal", "/check", "/nutrition/label").contains(request.getUri()))
                return json(NanoHTTPD.Response.Status.NOT_FOUND, new JSONObject().put("error", "Unknown endpoint"));
            long length = Long.parseLong(request.getHeaders().getOrDefault("content-length", "0"));
            if (length < 1 || length > 4096) return json(NanoHTTPD.Response.Status.BAD_REQUEST, new JSONObject().put("error", "Invalid body size"));
            JSONObject body = JsonRequest.read(request);
            if(request.getUri().equals("/nutrition/label")) {
                try {
                    store.renameNutrition(body.getString("id"),body.getString("expectedName"),body.getString("name"));
                } catch (IllegalStateException conflict) {
                    String message=conflict.getMessage();
                    return json(NanoHTTPD.Response.Status.OK,new JSONObject().put("status","conflict")
                        .put("message",message==null||message.isEmpty()?"Label could not be updated.":message));
                }
                var export=new ExportSettings(this);if(export.enabled())HealthExportWorker.now(this);
                return json(NanoHTTPD.Response.Status.OK,new JSONObject().put("status","renamed"));
            }
            double amount = body.getDouble("kcal"), kind = body.getDouble("mealType");
            if (amount != Math.rint(amount) || kind != Math.rint(kind)) throw new IllegalArgumentException("Whole values required");
            Meal meal = new Meal(body.getString("id"), (int) amount, (int) kind, body.optString("foodName", "Watch meal"),
                nutrient(body,"carbohydrates"), nutrient(body,"fatTotal"), nutrient(body,"protein"), nutrient(body,"fiber"), nutrient(body,"sugar"));
            JSONObject result = store.meal(meal, request.getUri().equals("/meal"));
            if ("saved".equals(result.optString("status"))) {
                // A failed Zepp launch must never turn a confirmed meal into a failed save.
                try { zeppRefresh.confirmed(meal.id); } catch (RuntimeException ignored) { }
            }
            return json(NanoHTTPD.Response.Status.OK, result);
        } catch (IllegalArgumentException | JSONException error) {
            try { return json(NanoHTTPD.Response.Status.BAD_REQUEST, new JSONObject().put("status","rejected").put("message","Invalid meal request.")); }
            catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        } catch (Exception error) {
            // A timeout may follow a successful insertion. Never request an automatic repost.
            try { return json(NanoHTTPD.Response.Status.OK, new JSONObject().put("status","pending").put("message","Not confirmed. Tap Check save.")); }
            catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        }
    }
}
