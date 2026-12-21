package org.json;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** Test-only minimal JSONArray (sandbox JVM; not shipped in APK). */
public class JSONArray {
    final List<Object> list = new ArrayList<>();

    public JSONArray() {}
    public JSONArray(Collection<?> from) {
        if (from != null) list.addAll(from);
    }
    JSONArray(List<Object> raw, boolean trusted) { list.addAll(raw); }

    public JSONArray put(Object value) { list.add(value); return this; }
    public int length() { return list.size(); }

    public String optString(int index) { return optString(index, ""); }
    public String optString(int index, String fallback) {
        if (index < 0 || index >= list.size() || list.get(index) == null) {
            return fallback;
        }
        return String.valueOf(list.get(index));
    }

    @SuppressWarnings("unchecked")
    public JSONObject optJSONObject(int index) {
        if (index < 0 || index >= list.size()) return null;
        Object v = list.get(index);
        if (v instanceof JSONObject) return (JSONObject) v;
        if (v instanceof Map) return new JSONObject((Map<String, Object>) v, true);
        return null;
    }

    @SuppressWarnings("unchecked")
    public JSONArray optJSONArray(int index) {
        if (index < 0 || index >= list.size()) return null;
        Object v = list.get(index);
        if (v instanceof JSONArray) return (JSONArray) v;
        if (v instanceof List) return new JSONArray((List<Object>) v, true);
        return null;
    }

    public JSONObject getJSONObject(int index) throws JSONException {
        JSONObject obj = optJSONObject(index);
        if (obj == null) throw new JSONException("no JSONObject at " + index);
        return obj;
    }

    @Override public String toString() { return JsonParser.stringify(list); }
}
