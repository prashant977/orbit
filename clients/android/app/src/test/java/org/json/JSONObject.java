package org.json;

import java.util.LinkedHashMap;
import java.util.Map;

/** Test-only minimal JSONObject (sandbox JVM; not shipped in APK). */
public class JSONObject {
    final Map<String, Object> map = new LinkedHashMap<>();

    public JSONObject() {}

    @SuppressWarnings("unchecked")
    public JSONObject(String json) throws JSONException {
        Object parsed = new JsonParser(json).parseValue();
        if (!(parsed instanceof Map)) {
            throw new JSONException("not a JSON object");
        }
        map.putAll((Map<String, Object>) parsed);
    }

    public JSONObject(Map<?, ?> from) {
        if (from != null) {
            for (Map.Entry<?, ?> e : from.entrySet()) {
                map.put(String.valueOf(e.getKey()), e.getValue());
            }
        }
    }

    JSONObject(Map<String, Object> raw, boolean trusted) {
        map.putAll(raw);
    }

    public JSONObject put(String name, Object value) {
        map.put(name, value);
        return this;
    }
    public JSONObject put(String name, int value) { return put(name, (Object) value); }
    public JSONObject put(String name, long value) { return put(name, (Object) value); }
    public JSONObject put(String name, double value) { return put(name, (Object) value); }
    public JSONObject put(String name, boolean value) { return put(name, (Object) value); }

    public boolean has(String name) { return map.containsKey(name); }
    public int length() { return map.size(); }

    public String optString(String name) { return optString(name, ""); }
    public String optString(String name, String fallback) {
        Object v = map.get(name);
        return v == null ? fallback : String.valueOf(v);
    }
    public long optLong(String name) { return optLong(name, 0); }
    public long optLong(String name, long fallback) {
        Object v = map.get(name);
        return v instanceof Number ? ((Number) v).longValue() : fallback;
    }
    public int optInt(String name, int fallback) {
        Object v = map.get(name);
        return v instanceof Number ? ((Number) v).intValue() : fallback;
    }
    public boolean optBoolean(String name, boolean fallback) {
        Object v = map.get(name);
        return v instanceof Boolean ? (Boolean) v : fallback;
    }

    @SuppressWarnings("unchecked")
    public JSONObject optJSONObject(String name) {
        Object v = map.get(name);
        if (v instanceof JSONObject) return (JSONObject) v;
        if (v instanceof Map) return new JSONObject((Map<String, Object>) v, true);
        return null;
    }

    @SuppressWarnings("unchecked")
    public JSONArray optJSONArray(String name) {
        Object v = map.get(name);
        if (v instanceof JSONArray) return (JSONArray) v;
        if (v instanceof java.util.List) {
            return new JSONArray((java.util.List<Object>) v, true);
        }
        return null;
    }

    public String getString(String name) throws JSONException {
        Object v = map.get(name);
        if (v == null) throw new JSONException("no String " + name);
        return String.valueOf(v);
    }

    public JSONArray getJSONArray(String name) throws JSONException {
        JSONArray arr = optJSONArray(name);
        if (arr == null) throw new JSONException("no JSONArray " + name);
        return arr;
    }

    public JSONObject getJSONObject(String name) throws JSONException {
        JSONObject obj = optJSONObject(name);
        if (obj == null) throw new JSONException("no JSONObject " + name);
        return obj;
    }

    public JSONArray names() {
        JSONArray arr = new JSONArray();
        for (String key : map.keySet()) arr.put(key);
        return arr.length() == 0 ? null : arr;
    }

    public java.util.Iterator<String> keys() {
        return new java.util.ArrayList<>(map.keySet()).iterator();
    }

    public String toString(int indentSpaces) { return toString(); }

    @Override public String toString() { return JsonParser.stringify(map); }
}
