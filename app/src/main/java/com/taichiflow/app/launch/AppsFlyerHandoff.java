package com.taichiflow.app.launch;

import android.app.Application;
import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import com.appsflyer.AppsFlyerLib;
import com.appsflyer.AppsFlyerConversionListener;
import com.taichiflow.app.BuildConfig;
import com.google.firebase.remoteconfig.FirebaseRemoteConfig;
import org.json.JSONObject;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Collections;

public final class AppsFlyerHandoff {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Runnable> waiting = new ArrayList<>();
    private static final AttributionState state = new AttributionState();
    private static volatile RedirectAugmenter augmenter, entryAugmenter;
    private static volatile Application app;
    private static SharedPreferences cache;
    private static boolean configReady, started;
    private AppsFlyerHandoff() {}

    public static synchronized void initialize(Application application) {
        if (started || !isMainProcess(application)) return;
        started = true;
        app = application;
        String key = BuildConfig.APPSFLYER_DEV_KEY.trim();
        if (key.isEmpty()) { configReady = true; log("Missing Dev Key: attribution unavailable"); return; }
        cache = application.getSharedPreferences("af_success_v1", Context.MODE_PRIVATE);
        try {
            if (cache.getInt("key_hash", 0) == key.hashCode()) {
                JSONObject saved = new JSONObject(cache.getString("data", "{}"));
                Map<String, Object> values = new HashMap<>();
                for (String field : new String[]{"af_status", "media_source", "campaign"}) {
                    if (saved.has(field)) values.put(field, saved.getString(field));
                }
                state.recordSuccess(cache.getString("uid", ""), values);
            }
        } catch (Exception ignored) { log("Attribution cache unavailable"); }
        FirebaseRemoteConfig config = FirebaseRemoteConfig.getInstance();
        config.ensureInitialized().addOnCompleteListener(task -> {
            refreshConfig(config);
            config.fetchAndActivate().addOnCompleteListener(fetch -> {
                refreshConfig(config);
                configReady = true;
                releaseReady();
            });
        });
        AppsFlyerLib sdk = AppsFlyerLib.getInstance();
        sdk.setDebugLog(false);
        log("package=" + application.getPackageName() + " SDK=" + sdk.getSdkVersion() + " init/start");
        sdk.init(key, new AppsFlyerConversionListener() {
            @Override public void onConversionDataSuccess(Map<String, Object> data) {
                String uid = currentUid();
                if (state.recordSuccess(uid, data)) {
                    Map<String, String> values = state.matching(uid);
                    cache.edit().putString("uid", uid).putInt("key_hash", key.hashCode())
                            .putString("data", new JSONObject(values).toString()).apply();
                    log("Success; fields=" + values.keySet());
                } else log("Callback without valid attribution status");
                // Late successes are always saved. Only pending loads are released, never reloaded.
                MAIN.post(AppsFlyerHandoff::releaseReady);
            }
            @Override public void onConversionDataFail(String error) {
                log("Attribution failed; matching cache=" + hasAttribution());
                // A failure must not overwrite successful data or prevent a later success.
                MAIN.post(AppsFlyerHandoff::releaseReady);
            }
            @Override public void onAppOpenAttribution(Map<String, String> data) { }
            @Override public void onAttributionFailure(String error) { }
        }, application);
        sdk.start(application);
    }

    private static boolean isMainProcess(Application application) {
        if (Build.VERSION.SDK_INT >= 28) return application.getPackageName().equals(Application.getProcessName());
        ActivityManager manager = (ActivityManager) application.getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningAppProcessInfo> processes = manager == null ? null : manager.getRunningAppProcesses();
        if (processes != null) for (ActivityManager.RunningAppProcessInfo process : processes) {
            if (process.pid == android.os.Process.myPid()) return application.getPackageName().equals(process.processName);
        }
        return false;
    }

    private static String currentUid() {
        try { return app == null ? "" : AppsFlyerLib.getInstance().getAppsFlyerUID(app); }
        catch (RuntimeException ignored) { return ""; }
    }

    private static boolean hasAttribution() { return state.matching(currentUid()).containsKey("af_status"); }
    private static void refreshConfig(FirebaseRemoteConfig config) {
        augmenter = RedirectAugmenter.parse(config.getString(BuildConfig.AF_HANDOFF_CONFIG_KEY));
        setEntryUrl(config.getString(EntryRemoteConfig.URL_KEY));
    }

    public static void setEntryUrl(String url) {
        RedirectAugmenter candidate = RedirectAugmenter.forEntry(url);
        if (candidate != null) entryAugmenter = candidate;
    }

    private static void releaseReady() {
        if ((!configReady && entryAugmenter == null) || !hasAttribution()) return;
        for (Runnable callback : new ArrayList<>(waiting)) callback.run();
    }

    /** Each page load waits at most 12 seconds, or resumes immediately when data is ready. */
    public static void whenReady(Runnable callback) {
        if (Looper.myLooper() != Looper.getMainLooper()) { MAIN.post(() -> whenReady(callback)); return; }
        if ((configReady || entryAugmenter != null) && hasAttribution()) { log("Using ready attribution/cache"); callback.run(); return; }
        Runnable once = new Runnable() {
            boolean called;
            @Override public void run() {
                if (called) return;
                called = true;
                waiting.remove(this);
                MAIN.removeCallbacks(this);
                if (!hasAttribution()) log("12-second timeout; sending only available fields");
                callback.run();
            }
        };
        waiting.add(once);
        MAIN.postDelayed(once, 12000);
    }

    public static String rewrite(String url) {
        if (BuildConfig.APPSFLYER_DEV_KEY.trim().isEmpty()) return url;
        Map<String, String> values = state.matching(currentUid());
        RedirectAugmenter entry = entryAugmenter, configured = augmenter;
        String rewritten = entry == null ? url : entry.rewrite(url, values);
        rewritten = configured == null ? rewritten : configured.rewrite(rewritten, values);
        if (!rewritten.equals(url)) log("URL attribution fields=" + values.keySet());
        return rewritten;
    }

    private static void log(String message) { if (BuildConfig.DEBUG) Log.d("EntryAF", message); }
}
