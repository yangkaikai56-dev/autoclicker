package com.example.autoclicker;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** 步骤配置:持久化到 SharedPreferences,Activity 与 Service 共用。 */
final class Steps {
    static final String PREF = "autoclicker_prefs";
    static final String KEY_STEPS = "steps";
    static final String KEY_LOOP = "loop_interval";
    static final String KEY_COUNTDOWN = "countdown";

    static final String TYPE_CLICK_TEXT = "click_text";
    static final String TYPE_CLICK_POINT = "click_point";
    static final String TYPE_SWIPE = "swipe";
    static final String TYPE_WAIT = "wait";

    private Steps() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    static JSONArray load(Context c) {
        String s = prefs(c).getString(KEY_STEPS, "[]");
        try {
            return new JSONArray(s);
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    static void save(Context c, JSONArray arr) {
        prefs(c).edit().putString(KEY_STEPS, arr.toString()).apply();
    }

    static long loopInterval(Context c) {
        return prefs(c).getLong(KEY_LOOP, 1000L);
    }

    static void setLoopInterval(Context c, long ms) {
        prefs(c).edit().putLong(KEY_LOOP, ms).apply();
    }

    static long countdown(Context c) {
        return prefs(c).getLong(KEY_COUNTDOWN, 3000L);
    }

    static void setCountdown(Context c, long ms) {
        prefs(c).edit().putLong(KEY_COUNTDOWN, ms).apply();
    }

    /** 生成步骤的简短描述,用于列表展示。 */
    static String describe(JSONObject step) {
        String type = step.optString("type", "");
        switch (type) {
            case TYPE_CLICK_TEXT: {
                String m = "exact".equals(step.optString("match", "contains")) ? "完全相同" : "包含";
                return "点击文字[" + m + "]: " + step.optString("text", "");
            }
            case TYPE_CLICK_POINT:
                return "点击坐标: (" + step.optInt("x", 0) + ", " + step.optInt("y", 0) + ")";
            case TYPE_SWIPE: {
                String dir = "down".equals(step.optString("dir", "up")) ? "下滑" : "上滑";
                return dir + " " + step.optInt("distance", 400) + "px / " + step.optInt("duration", 400) + "ms";
            }
            case TYPE_WAIT:
                return "等待 " + step.optLong("ms", 500) + "ms";
            default:
                return "未知步骤";
        }
    }
}
