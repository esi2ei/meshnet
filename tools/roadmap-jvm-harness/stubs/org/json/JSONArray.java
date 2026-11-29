package org.json;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public class JSONArray {
    private final List<Object> values = new ArrayList<>();
    public JSONArray() {}
    public JSONArray(Collection<?> items) { values.addAll(items); }
    public JSONArray put(Object value) { values.add(value); return this; }
    public int length() { return values.size(); }
    public Object get(int index) { return values.get(index); }
}
