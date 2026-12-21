package org.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Minimal JSON parser/serializer for sandbox tests only. */
final class JsonParser {
    private final String s;
    private int i;

    JsonParser(String s) { this.s = s == null ? "" : s; }

    Object parseValue() throws JSONException {
        skip();
        if (i >= s.length()) throw new JSONException("empty JSON");
        char c = s.charAt(i);
        if (c == '{') return parseObject();
        if (c == '[') return parseArray();
        if (c == '"') return parseString();
        if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
        if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
        if (s.startsWith("null", i)) { i += 4; return null; }
        return parseNumber();
    }

    private Map<String, Object> parseObject() throws JSONException {
        Map<String, Object> map = new LinkedHashMap<>();
        expect('{'); skip();
        if (peek('}')) { i++; return map; }
        while (true) {
            skip();
            String key = parseString();
            skip(); expect(':');
            map.put(key, parseValue());
            skip();
            if (peek(',')) { i++; continue; }
            expect('}');
            return map;
        }
    }

    private List<Object> parseArray() throws JSONException {
        List<Object> list = new ArrayList<>();
        expect('['); skip();
        if (peek(']')) { i++; return list; }
        while (true) {
            list.add(parseValue());
            skip();
            if (peek(',')) { i++; continue; }
            expect(']');
            return list;
        }
    }

    private String parseString() throws JSONException {
        expect('"');
        StringBuilder sb = new StringBuilder();
        while (i < s.length()) {
            char c = s.charAt(i++);
            if (c == '"') return sb.toString();
            if (c == '\\' && i < s.length()) {
                char e = s.charAt(i++);
                switch (e) {
                    case 'n': sb.append('\n'); break;
                    case 't': sb.append('\t'); break;
                    case 'r': sb.append('\r'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'u':
                        if (i + 4 <= s.length()) {
                            sb.append((char) Integer.parseInt(
                                    s.substring(i, i + 4), 16));
                            i += 4;
                        }
                        break;
                    default: sb.append(e); break;
                }
            } else {
                sb.append(c);
            }
        }
        throw new JSONException("unterminated string");
    }

    private Number parseNumber() throws JSONException {
        int start = i;
        while (i < s.length() && "-+0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
        if (start == i) throw new JSONException("bad JSON at " + i);
        String num = s.substring(start, i);
        try {
            if (num.contains(".") || num.contains("e") || num.contains("E")) {
                return Double.parseDouble(num);
            }
            return Long.parseLong(num);
        } catch (NumberFormatException e) {
            throw new JSONException("bad number " + num, e);
        }
    }

    private void skip() {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
    }
    private boolean peek(char c) { return i < s.length() && s.charAt(i) == c; }
    private void expect(char c) throws JSONException {
        skip();
        if (!peek(c)) throw new JSONException("expected " + c + " at " + i);
        i++;
    }

    static String stringify(Object value) {
        if (value == null) return "null";
        if (value instanceof String) return quote((String) value);
        if (value instanceof Number || value instanceof Boolean) {
            return value.toString();
        }
        if (value instanceof JSONObject) return value.toString();
        if (value instanceof JSONArray) return value.toString();
        if (value instanceof Map) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
                if (!first) sb.append(',');
                first = false;
                sb.append(quote(String.valueOf(e.getKey()))).append(':')
                        .append(stringify(e.getValue()));
            }
            return sb.append('}').toString();
        }
        if (value instanceof Iterable) {
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (Object o : (Iterable<?>) value) {
                if (!first) sb.append(',');
                first = false;
                sb.append(stringify(o));
            }
            return sb.append(']').toString();
        }
        return quote(String.valueOf(value));
    }

    static String quote(String text) {
        StringBuilder sb = new StringBuilder("\"");
        for (int j = 0; j < text.length(); j++) {
            char c = text.charAt(j);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.append('"').toString();
    }
}
