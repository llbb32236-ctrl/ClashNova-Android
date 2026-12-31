package io.github.llbb32236ctrl.clashnova;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/** 把 SnakeYAML 的普通 Java 结构安全地写入 JSON / org.json。 */
public final class Json {
    private Json() {}

    /** 经过 JSON 化处理的纯 Map / List / 基本类型副本。 */
    public static Object plain(Object value) {
        if (value == null) return null;
        if (value instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) value;
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) copy.put(String.valueOf(entry.getKey()), plain(entry.getValue()));
            return copy;
        }
        if (value instanceof Collection) {
            List<Object> copy = new ArrayList<>();
            for (Object item : (Collection<?>) value) copy.add(plain(item));
            return copy;
        }
        if (value instanceof Object[]) {
            List<Object> copy = new ArrayList<>();
            for (Object item : (Object[]) value) copy.add(plain(item));
            return copy;
        }
        if (value instanceof Date) {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            return format.format((Date) value);
        }
        if (value instanceof byte[]) return android.util.Base64.encodeToString((byte[]) value, android.util.Base64.NO_WRAP);
        if (value instanceof Number || value instanceof Boolean || value instanceof String) return value;
        return String.valueOf(value);
    }

    /** 递归转换成 org.json 可写出的对象。 */
    public static Object toOrg(Object value) {
        if (value == null) return JSONObject.NULL;
        if (value instanceof Map) {
            JSONObject object = new JSONObject();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                try {
                    object.put(String.valueOf(entry.getKey()), toOrg(entry.getValue()));
                } catch (Exception error) {
                    throw new NovaError("数据序列化失败");
                }
            }
            return object;
        }
        if (value instanceof Collection) {
            JSONArray array = new JSONArray();
            for (Object item : (Collection<?>) value) array.put(toOrg(item));
            return array;
        }
        if (value instanceof JSONObject || value instanceof JSONArray) return value;
        if (value instanceof Number) {
            double d = ((Number) value).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) return JSONObject.NULL;
            return value;
        }
        if (value instanceof Boolean || value instanceof String) return value;
        return String.valueOf(value);
    }

    public static String stringify(Object value) {
        StringBuilder out = new StringBuilder();
        write(out, toOrg(value));
        return out.toString();
    }

    private static void write(StringBuilder out, Object value) {
        if (value == null || value == JSONObject.NULL) {
            out.append("null");
        } else if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value;
            out.append('{');
            boolean first = true;
            for (java.util.Iterator<String> it = object.keys(); it.hasNext(); ) {
                String key = it.next();
                if (!first) out.append(',');
                first = false;
                writeString(out, key);
                out.append(':');
                write(out, object.opt(key));
            }
            out.append('}');
        } else if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            out.append('[');
            for (int i = 0; i < array.length(); i++) {
                if (i > 0) out.append(',');
                write(out, array.opt(i));
            }
            out.append(']');
        } else if (value instanceof String) {
            writeString(out, (String) value);
        } else if (value instanceof Boolean) {
            out.append(value.toString());
        } else if (value instanceof Number) {
            double d = ((Number) value).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) out.append("null");
            else if (value instanceof Double || value instanceof Float) {
                if (d == Math.rint(d) && Math.abs(d) < 1e15) out.append((long) d);
                else out.append(d);
            } else out.append(value.toString());
        } else {
            writeString(out, String.valueOf(value));
        }
    }

    private static void writeString(StringBuilder out, String text) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\b': out.append("\\b"); break;
                case '\f': out.append("\\f"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if (c < 0x20) out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    else out.append(c);
            }
        }
        out.append('"');
    }

    /** 解析 JSON 文本为 org.json 对象；空文本返回 null。 */
    public static Object parse(String text) {
        if (text == null) return null;
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return null;
        try {
            return new org.json.JSONTokener(trimmed).nextValue();
        } catch (Exception error) {
            return null;
        }
    }
}
