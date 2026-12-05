package com.kevinpalaquibay.rankedtracker.commentary;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The only things the language model is allowed to talk about. Built by the app from recorded
 * data, rendered as plain "key: value" lines, and used afterwards to check that every number in
 * the reply came from here.
 */
public final class Facts {

    private final Map<String, String> values = new LinkedHashMap<>();

    public Facts put(String key, Object value) {
        if (value != null) {
            values.put(key, String.valueOf(value));
        }
        return this;
    }

    public String get(String key) {
        return values.get(key);
    }

    public Map<String, String> asMap() {
        return Collections.unmodifiableMap(values);
    }

    public String render() {
        StringBuilder sb = new StringBuilder();
        values.forEach((k, v) -> sb.append(k).append(": ").append(v).append('\n'));
        return sb.toString();
    }

    public static String signed(int n) {
        return n > 0 ? "+" + n : String.valueOf(n);
    }

    @Override
    public String toString() {
        return render();
    }
}
