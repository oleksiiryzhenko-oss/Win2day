package com.taichiflow.app.launch;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Successful install attribution belongs to one AppsFlyer UID only. */
public final class AttributionState {
    private String savedUid = "";
    private Map<String, String> saved = Collections.emptyMap();

    public synchronized boolean recordSuccess(String uid, Map<String, ?> data) {
        if (!valid(uid) || data == null) return false;
        String status = text(data.get("af_status"));
        if (!"Organic".equalsIgnoreCase(status) && !"Non-organic".equalsIgnoreCase(status)) return false;
        Map<String, String> values = new HashMap<>();
        boolean organic = "Organic".equalsIgnoreCase(status);
        values.put("af_id", uid);
        values.put("af_status", organic ? "Organic" : "Non-organic");
        for (String field : new String[]{"media_source", "campaign"}) {
            String value = text(data.get(field));
            if (valid(value)) values.put(field, value);
        }
        if (organic) values.put("media_source", "organic");
        savedUid = uid;
        saved = Collections.unmodifiableMap(values);
        return true;
    }

    public synchronized Map<String, String> matching(String uid) {
        if (!valid(uid)) return Collections.emptyMap();
        return uid.equals(savedUid) ? saved : Collections.singletonMap("af_id", uid);
    }

    static String text(Object value) { return value == null ? "" : value.toString().trim(); }
    static boolean valid(String value) {
        return value != null && !value.trim().isEmpty() && !value.contains("{") && !value.contains("}")
                && !"null".equalsIgnoreCase(value) && !"unknown".equalsIgnoreCase(value);
    }
}
