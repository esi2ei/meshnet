package org.json;

import java.util.LinkedHashMap;
import java.util.Map;

public class JSONObject {
    private final Map<String,Object> values = new LinkedHashMap<>();
    public JSONObject() {}
    public JSONObject put(String name, Object value) { values.put(name, value); return this; }
    public Object opt(String name) { return values.get(name); }
}
