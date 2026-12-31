package io.github.llbb32236ctrl.clashnova;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 套餐用量计算，对应桌版 app/lib/quota.mjs。 */
public final class Quota {
    private static final double GB = 1024.0 * 1024 * 1024;
    private static final Pattern FIELD = Pattern.compile("^\\s*(upload|download|total|expire)\\s*=\\s*(\\d+)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern EXPIRY = Pattern.compile("(?:套餐到期|到期时间|过期时间|expir(?:e[sd]?|y))\\D{0,16}(\\d{4})[-/.年](\\d{1,2})[-/.月](\\d{1,2})", Pattern.CASE_INSENSITIVE);
    private static final Pattern AMOUNT = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*([KMGTPE]?i?B)\\b", Pattern.CASE_INSENSITIVE);

    private Quota() {}

    private static Long count(Number value) {
        if (value == null) return null;
        double d = value.doubleValue();
        if (Double.isNaN(d) || Double.isInfinite(d) || d < 0 || d != Math.rint(d)) return null;
        return (long) d;
    }

    private static Long countObj(JSONObject object, String key) {
        if (object == null || object.isNull(key)) return null;
        Object value = object.opt(key);
        return value instanceof Number ? count((Number) value) : null;
    }

    public static JSONObject readUserInfo(String header) {
        if (header == null) return null;
        String slice = header.length() > 4096 ? header.substring(0, 4096) : header;
        JSONObject fields = new JSONObject();
        for (String part : slice.split("[;,]", -1)) {
            Matcher matcher = FIELD.matcher(part);
            if (!matcher.matches()) continue;
            try {
                long value = Long.parseLong(matcher.group(2));
                if (value >= 0) fields.put(matcher.group(1).toLowerCase(Locale.ROOT), value);
            } catch (Exception ignored) {
            }
        }
        return fields.length() > 0 ? fields : null;
    }

    private static Long parseBytes(String value, String unit) {
        String[] units = {"B", "KB", "MB", "GB", "TB", "PB"};
        String normalized = unit.toUpperCase(Locale.ROOT).replace("I", "");
        int power = -1;
        for (int i = 0; i < units.length; i++) if (units[i].equals(normalized)) power = i;
        if (power < 0) return null;
        try {
            double bytes = Double.parseDouble(value) * Math.pow(1024, power);
            if (Double.isNaN(bytes) || bytes < 0) return null;
            return Math.round(bytes);
        } catch (NumberFormatException error) {
            return null;
        }
    }

    private static JSONObject noticeDetails(List<String> notices) {
        JSONObject result = new JSONObject();
        for (String notice : notices) {
            if (notice == null) continue;
            String text = notice.length() > 300 ? notice.substring(0, 300) : notice;
            Matcher expiry = EXPIRY.matcher(text);
            if (expiry.find()) {
                try {
                    int year = Integer.parseInt(expiry.group(1));
                    int month = Integer.parseInt(expiry.group(2));
                    int day = Integer.parseInt(expiry.group(3));
                    Calendar calendar = Calendar.getInstance();
                    calendar.clear();
                    calendar.set(year, month - 1, day, 23, 59, 59);
                    if (calendar.get(Calendar.YEAR) == year && calendar.get(Calendar.MONTH) == month - 1 && calendar.get(Calendar.DAY_OF_MONTH) == day) {
                        result.put("expiresAt", calendar.getTimeInMillis());
                    }
                } catch (Exception ignored) {
                }
            }
            String field;
            if (Pattern.compile("剩余流量|流量剩余|traffic left|remaining traffic", Pattern.CASE_INSENSITIVE).matcher(text).find()) field = "remaining";
            else if (Pattern.compile("已用流量|已使用流量|traffic used|used traffic", Pattern.CASE_INSENSITIVE).matcher(text).find()) field = "used";
            else if (Pattern.compile("总流量|流量总计|套餐总量|total traffic", Pattern.CASE_INSENSITIVE).matcher(text).find()) field = "total";
            else continue;
            List<String[]> amounts = new ArrayList<>();
            Matcher matcher = AMOUNT.matcher(text);
            while (matcher.find()) amounts.add(new String[]{matcher.group(1), matcher.group(2)});
            if (amounts.isEmpty()) continue;
            try {
                Long first = parseBytes(amounts.get(0)[0], amounts.get(0)[1]);
                if (first != null) result.put(field, first);
                if (amounts.size() > 1 && text.contains("/")) {
                    Long second = parseBytes(amounts.get(1)[0], amounts.get(1)[1]);
                    if (second != null) result.put("total", second);
                }
            } catch (JSONException ignored) {
            }
        }
        return result;
    }

    public static JSONObject quotaSummary(JSONObject profile, List<String> liveNotices) {
        JSONObject raw = profile != null ? profile.optJSONObject("userInfo") : null;
        if (raw == null) raw = new JSONObject();
        List<String> notices = new ArrayList<>();
        if (profile != null) {
            JSONArray stored = profile.optJSONArray("notices");
            if (stored != null) for (int i = 0; i < stored.length(); i++) notices.add(stored.optString(i, null));
        }
        if (liveNotices != null) notices.addAll(liveNotices);
        JSONObject notes = noticeDetails(notices);

        Long expires = countObj(raw, "expire");
        long time = expires != null && expires != 0 ? (expires < 100000000000L ? expires * 1000 : expires) : 0;
        Long expiresAt = time > 0 && time <= 8640000000000000L ? time : (notes.has("expiresAt") ? notes.optLong("expiresAt") : null);

        Long upload = countObj(raw, "upload"), download = countObj(raw, "download");
        Long used = upload != null && download != null ? Long.valueOf(upload + download) : (notes.has("used") ? notes.optLong("used") : null);
        Long noteRemaining = notes.has("remaining") ? notes.optLong("remaining") : null;
        Long inferred = used != null && noteRemaining != null ? Long.valueOf(used + noteRemaining) : null;
        Long rawTotal = countObj(raw, "total");
        Long reportedTotal = rawTotal != null && rawTotal != 0 ? rawTotal : (notes.has("total") ? notes.optLong("total") : inferred);
        if (reportedTotal != null && reportedTotal == 0) reportedTotal = null;

        Long manualTotal = countObj(profile, "manualTotal");
        if (manualTotal != null && manualTotal == 0) manualTotal = null;
        Long total = reportedTotal != null ? reportedTotal : manualTotal;

        if (total != null && used == null && noteRemaining != null && total >= noteRemaining) used = total - noteRemaining;
        Long remaining = total != null && used != null ? Math.max(0L, total - used) : noteRemaining;
        Long percent = total != null && used != null && total > 0 ? Math.min(100L, (long) Math.floor((double) used / total * 100)) : null;

        JSONObject result = new JSONObject();
        putNullable(result, "total", total);
        putNullable(result, "used", used);
        putNullable(result, "remaining", remaining);
        putNullable(result, "percent", percent);
        putNullable(result, "expiresAt", expiresAt);
        putNullable(result, "reportedTotal", reportedTotal);
        putNullable(result, "manualTotal", manualTotal);
        return result;
    }

    public static void putNullable(JSONObject target, String key, Object value) {
        try {
            target.put(key, value == null ? JSONObject.NULL : value);
        } catch (Exception error) {
            throw new NovaError("数据序列化失败");
        }
    }

    public static JSONObject setTotal(JSONObject profile, Double totalGB) {
        try {
            if (totalGB == null) {
                profile.remove("manualTotal");
                return quotaSummary(profile, null);
            }
            if (totalGB.isNaN() || totalGB.isInfinite()) throw new NovaError("请输入有效的套餐总量");
            long total = Math.round(totalGB * GB);
            if (total <= 0) throw new NovaError("请输入有效的套餐总量");
            Object previous = profile.has("manualTotal") ? profile.remove("manualTotal") : null;
            JSONObject quota = quotaSummary(profile, null);
            boolean hasReported = !quota.isNull("reportedTotal") && quota.optLong("reportedTotal", 0) > 0;
            long remaining = quota.isNull("remaining") ? -1 : quota.optLong("remaining");
            if (remaining >= 0 && !hasReported && total < remaining) {
                throw new NovaError("套餐总量不能小于已知剩余流量");
            }
            profile.put("manualTotal", total);
            return quota;
        } catch (NovaError error) {
            throw error;
        } catch (Exception error) {
            throw new NovaError("请输入有效的套餐总量");
        }
    }
}
