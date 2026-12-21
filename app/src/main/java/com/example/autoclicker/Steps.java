package com.example.autoclicker;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * 脚本 / 步骤配置:持久化到 SharedPreferences,Activity 与 Service 共用。
 * 数据结构:
 *   scripts = [ { name, loop, countdown, steps:[ step, ... ] }, ... ]
 *   current = 当前脚本下标
 * step = { type, ..., cond_mode, cond_text, cond_timeout, cond_on_fail }
 */
final class Steps {
    static final String PREF = "autoclicker_prefs";
    static final String KEY_SCRIPTS = "scripts";
    static final String KEY_CURRENT = "current";
    // 旧版本键,用于迁移
    static final String OLD_STEPS = "steps";
    static final String OLD_LOOP = "loop_interval";
    static final String OLD_COUNTDOWN = "countdown";

    // 动作类型
    static final String TYPE_CLICK_TEXT = "click_text";
    static final String TYPE_CLICK_POINT = "click_point";
    static final String TYPE_SWIPE = "swipe";
    static final String TYPE_WAIT = "wait";

    // 条件模式
    static final String COND_NONE = "none";
    static final String COND_CONTAINS = "contains";
    static final String COND_NOT_CONTAINS = "not_contains";
    static final String COND_EQUALS = "equals";
    static final String COND_NOT_EQUALS = "not_equals";
    // 条件不满足时的处理
    static final String FAIL_SKIP = "skip";
    static final String FAIL_ABORT = "abort";

    private Steps() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /** 取得全部脚本,必要时从旧版本数据迁移。 */
    static JSONArray loadScripts(Context c) {
        SharedPreferences p = prefs(c);
        String s = p.getString(KEY_SCRIPTS, null);
        if (s == null) {
            // 迁移旧数据
            JSONArray scripts = new JSONArray();
            JSONObject script = new JSONObject();
            try {
                script.put("name", "脚本 1");
                script.put("loop", p.getLong(OLD_LOOP, 1000L));
                script.put("countdown", p.getLong(OLD_COUNTDOWN, 3000L));
                script.put("steps", new JSONArray(p.getString(OLD_STEPS, "[]")));
            } catch (JSONException ignored) { }
            scripts.put(script);
            saveScripts(c, scripts);
            return scripts;
        }
        try {
            JSONArray arr = new JSONArray(s);
            if (arr.length() == 0) arr.put(newScript("脚本 1"));
            return arr;
        } catch (JSONException e) {
            JSONArray arr = new JSONArray();
            arr.put(newScript("脚本 1"));
            return arr;
        }
    }

    static void saveScripts(Context c, JSONArray scripts) {
        prefs(c).edit().putString(KEY_SCRIPTS, scripts.toString()).apply();
    }

    static int currentIndex(Context c) {
        int i = prefs(c).getInt(KEY_CURRENT, 0);
        JSONArray scripts = loadScripts(c);
        if (i < 0 || i >= scripts.length()) i = 0;
        return i;
    }

    static void setCurrentIndex(Context c, int i) {
        prefs(c).edit().putInt(KEY_CURRENT, i).apply();
    }

    /** 当前脚本(永不为 null)。 */
    static JSONObject currentScript(Context c) {
        JSONArray scripts = loadScripts(c);
        int i = currentIndex(c);
        JSONObject o = scripts.optJSONObject(i);
        return o != null ? o : scripts.optJSONObject(0);
    }

    static JSONArray currentSteps(Context c) {
        JSONObject s = currentScript(c);
        if (s == null) return new JSONArray();
        JSONArray steps = s.optJSONArray("steps");
        return steps != null ? steps : new JSONArray();
    }

    static long loopInterval(Context c) {
        JSONObject s = currentScript(c);
        return s != null ? s.optLong("loop", 1000L) : 1000L;
    }

    static void setLoopInterval(Context c, long ms) {
        JSONObject s = currentScript(c);
        if (s == null) return;
        try { s.put("loop", ms); } catch (JSONException ignored) { }
        saveCurrent(c, s);
    }

    static long countdown(Context c) {
        JSONObject s = currentScript(c);
        return s != null ? s.optLong("countdown", 3000L) : 3000L;
    }

    static void setCountdown(Context c, long ms) {
        JSONObject s = currentScript(c);
        if (s == null) return;
        try { s.put("countdown", ms); } catch (JSONException ignored) { }
        saveCurrent(c, s);
    }

    /** 把当前脚本的步骤数组写回并保存。 */
    static void saveCurrentSteps(Context c, JSONArray steps) {
        JSONObject s = currentScript(c);
        if (s == null) return;
        try { s.put("steps", steps); } catch (JSONException ignored) { }
        saveCurrent(c, s);
    }

    /** 把当前脚本对象写回 scripts 数组。 */
    static void saveCurrent(Context c, JSONObject script) {
        JSONArray scripts = loadScripts(c);
        int i = currentIndex(c);
        if (i < scripts.length()) {
            try { scripts.put(i, script); } catch (JSONException ignored) { }
        }
        saveScripts(c, scripts);
    }

    static JSONObject newScript(String name) {
        JSONObject o = new JSONObject();
        try {
            o.put("name", name);
            o.put("loop", 1000L);
            o.put("countdown", 3000L);
            o.put("steps", new JSONArray());
        } catch (JSONException ignored) { }
        return o;
    }

    static String scriptName(JSONObject script) {
        return script != null ? script.optString("name", "未命名") : "未命名";
    }

    /** 生成步骤的简短描述,用于列表展示。 */
    static String describe(JSONObject step) {
        String type = step.optString("type", "");
        String base;
        switch (type) {
            case TYPE_CLICK_TEXT: {
                String m = "exact".equals(step.optString("match", "contains")) ? "完全相同" : "包含";
                base = "点击文字[" + m + "]: " + step.optString("text", "");
                break;
            }
            case TYPE_CLICK_POINT:
                base = "点击坐标: (" + step.optInt("x", 0) + ", " + step.optInt("y", 0) + ")";
                break;
            case TYPE_SWIPE: {
                String dir = "down".equals(step.optString("dir", "up")) ? "下滑" : "上滑";
                base = dir + " " + step.optInt("distance", 400) + "px / " + step.optInt("duration", 400) + "ms";
                break;
            }
            case TYPE_WAIT:
                base = "等待 " + step.optLong("ms", 500) + "ms";
                break;
            default:
                base = "未知步骤";
                break;
        }
        String cond = conditionDesc(step);
        if (cond.isEmpty()) return base;
        return base + "\n[条件] " + cond;
    }

    /** 条件的文字描述;无条件返回空串。 */
    static String conditionDesc(JSONObject step) {
        String mode = step.optString("cond_mode", COND_NONE);
        if (COND_NONE.equals(mode)) return "";
        String text = step.optString("cond_text", "");
        String op;
        switch (mode) {
            case COND_CONTAINS: op = "屏幕包含"; break;
            case COND_NOT_CONTAINS: op = "屏幕不包含"; break;
            case COND_EQUALS: op = "屏幕等于"; break;
            case COND_NOT_EQUALS: op = "屏幕不等于"; break;
            default: return "";
        }
        long timeout = step.optLong("cond_timeout", 0);
        String wait = timeout > 0 ? " 等待≤" + timeout + "ms" : " 立即";
        String fail = FAIL_ABORT.equals(step.optString("cond_on_fail", FAIL_SKIP)) ? " 否则停止" : " 否则跳过";
        return op + "「" + text + "」" + wait + fail;
    }

    /** 屏幕文字是否满足条件。screenText 为当前屏幕所有文字拼接。 */
    static boolean conditionMet(JSONObject step, String screenText) {
        String mode = step.optString("cond_mode", COND_NONE);
        if (COND_NONE.equals(mode)) return true;
        String target = step.optString("cond_text", "");
        String s = screenText != null ? screenText : "";
        switch (mode) {
            case COND_CONTAINS: return s.contains(target);
            case COND_NOT_CONTAINS: return !s.contains(target);
            case COND_EQUALS: return s.trim().equals(target.trim());
            case COND_NOT_EQUALS: return !s.trim().equals(target.trim());
            default: return true;
        }
    }
}
