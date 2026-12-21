package com.example.autoclicker;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 无障碍服务:悬浮控制面板 + 每步提示 + 点击可视化,执行脚本动作。 */
public class ClickerService extends AccessibilityService {
    static ClickerService instance;

    private static final String CHANNEL_ID = "autoclicker_channel";
    private static final int NOTIF_ID = 1;
    private static final String ACTION_OPEN_CONTROL = "com.example.autoclicker.OPEN_CONTROL";
    private static final String ACTION_START = "com.example.autoclicker.START";
    private static final String ACTION_PAUSE = "com.example.autoclicker.PAUSE";
    private static final String ACTION_STOP = "com.example.autoclicker.STOP";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile boolean running = false;
    private ActionReceiver receiver;
    private OverlayManager overlay;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        overlay = OverlayManager.get(this);
        createChannel();
        receiver = new ActionReceiver();
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_OPEN_CONTROL);
        filter.addAction(ACTION_START);
        filter.addAction(ACTION_PAUSE);
        filter.addAction(ACTION_STOP);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(receiver, filter);
        }
        updateNotification("待机 · 点开始运行");
    }

    @Override
    public void onDestroy() {
        pause();
        if (overlay != null) overlay.hideControl();
        if (receiver != null) {
            unregisterReceiver(receiver);
            receiver = null;
        }
        instance = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override
    public void onInterrupt() { }

    // ---------- 对外控制 ----------

    /** 由 MainActivity 调用:显示悬浮控制面板(不立即运行)。 */
    void openControl() {
        if (!OverlayManager.canDraw(this)) {
            overlayStatus("需要悬浮窗权限");
            return;
        }
        overlay.showControl(
                () -> { start(); },
                () -> { pause(); },
                () -> { stop(); overlay.hideControl(); }
        );
        overlayStatus("已就绪 · 点「开始」运行脚本");
        updateNotification("悬浮窗已打开");
    }

    void toggle() {
        if (running) pause(); else start();
    }

    void start() {
        if (running) return;
        JSONArray steps = Steps.currentSteps(this);
        if (steps.length() == 0) {
            overlayStatus("脚本无动作,请先添加");
            updateNotification("当前脚本没有动作");
            return;
        }
        long countdown = Steps.countdown(this);
        running = true;
        if (countdown > 0) {
            overlayStatus("倒计时 " + (countdown / 1000) + " 秒…");
            updateNotification("倒计时 " + (countdown / 1000) + " 秒后开始…");
            handler.postDelayed(() -> {
                if (running) { overlayStatus("运行中"); runStep(0); }
            }, countdown);
        } else {
            overlayStatus("运行中");
            runStep(0);
        }
    }

    void pause() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        overlayStatus("已暂停 · 点「开始」继续");
        updateNotification("已暂停");
    }

    void stop() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        overlayStatus("已停止");
        updateNotification("已停止");
    }

    boolean isRunning() {
        return running;
    }

    private void overlayStatus(String s) {
        if (overlay != null) overlay.setStatus(s);
    }

    // ---------- 步骤执行 ----------

    private void runStep(final int index) {
        if (!running) return;
        final JSONArray steps = Steps.currentSteps(this);
        if (index >= steps.length()) {
            long loop = Steps.loopInterval(this);
            overlayStatus("第 " + steps.length() + "/" + steps.length() + " 步完成 · " + loop + "ms 后循环");
            updateNotification("一轮完成 · " + loop + "ms 后循环");
            handler.postDelayed(() -> { if (running) runStep(0); }, Math.max(50L, loop));
            return;
        }

        JSONObject step = steps.optJSONObject(index);
        if (step == null) { next(index, 300L); return; }

        overlayStatus("第 " + (index + 1) + "/" + steps.length() + " 步 · " + Steps.describe(step).split("\n")[0]);

        String mode = step.optString("cond_mode", Steps.COND_NONE);
        if (!Steps.COND_NONE.equals(mode)) {
            long timeout = step.optLong("cond_timeout", 0);
            checkConditionThen(step, index, timeout, 0);
            return;
        }

        executeAction(step, index);
    }

    /** 轮询条件,直到满足或超时。 */
    private void checkConditionThen(final JSONObject step, final int index,
                                    final long timeout, final long elapsed) {
        if (!running) return;
        String screen = readScreenText();
        if (Steps.conditionMet(step, screen)) {
            overlayStatus("条件满足 · 执行动作");
            executeAction(step, index);
            return;
        }
        if (timeout > 0 && elapsed >= timeout) {
            String fail = step.optString("cond_on_fail", Steps.FAIL_SKIP);
            overlayStatus("条件超时 · " + (Steps.FAIL_ABORT.equals(fail) ? "停止" : "跳过"));
            updateNotification("条件超时:" + (Steps.FAIL_ABORT.equals(fail) ? "停止" : "跳过"));
            if (Steps.FAIL_ABORT.equals(fail)) {
                stop();
            } else {
                next(index, 300L);
            }
            return;
        }
        overlayStatus("等待条件「" + step.optString("cond_text", "") + "」…");
        handler.postDelayed(() -> checkConditionThen(step, index, timeout, elapsed + 200L), 200L);
    }

    /** 执行单个动作,然后调度下一步。 */
    private void executeAction(JSONObject step, int index) {
        String type = step.optString("type", "");
        long after = 300L;
        switch (type) {
            case Steps.TYPE_CLICK_TEXT: {
                String text = step.optString("text", "");
                boolean exact = "exact".equals(step.optString("match", "contains"));
                boolean ok = clickByText(text, exact);
                overlayStatus(ok ? "已点击文字: " + text : "未找到文字: " + text);
                updateNotification(ok ? "已点击文字: " + text : "未找到文字: " + text);
                break;
            }
            case Steps.TYPE_CLICK_POINT: {
                int x = step.optInt("x", 0);
                int y = step.optInt("y", 0);
                clickAt(x, y);
                overlayStatus("已点击坐标 (" + x + "," + y + ")");
                updateNotification("已点击坐标 (" + x + "," + y + ")");
                break;
            }
            case Steps.TYPE_SWIPE: {
                boolean up = !"down".equals(step.optString("dir", "up"));
                int distance = step.optInt("distance", 400);
                int duration = step.optInt("duration", 400);
                swipe(up, distance, duration);
                overlayStatus(up ? "已上滑" : "已下滑");
                updateNotification(up ? "已上滑" : "已下滑");
                break;
            }
            case Steps.TYPE_WAIT:
                after = step.optLong("ms", 500);
                overlayStatus("等待 " + after + "ms");
                updateNotification("等待 " + after + "ms");
                break;
            default:
                break;
        }
        next(index, after);
    }

    private void next(int index, long after) {
        final int n = index + 1;
        handler.postDelayed(() -> { if (running) runStep(n); }, after);
    }

    // ---------- 具体动作 ----------

    private String readScreenText() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return "";
        List<AccessibilityNodeInfo> nodes = new ArrayList<>();
        collect(root, nodes);
        StringBuilder sb = new StringBuilder();
        for (AccessibilityNodeInfo n : nodes) {
            CharSequence t = n.getText();
            CharSequence d = n.getContentDescription();
            if (t != null && t.length() > 0) sb.append(t).append("\n");
            if (d != null && d.length() > 0) sb.append(d).append("\n");
        }
        return sb.toString();
    }

    private boolean clickByText(String text, boolean exact) {
        if (text == null || text.isEmpty()) return false;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        List<AccessibilityNodeInfo> nodes = new ArrayList<>();
        collect(root, nodes);
        for (AccessibilityNodeInfo n : nodes) {
            CharSequence t = n.getText();
            CharSequence d = n.getContentDescription();
            String s = t != null ? t.toString() : "";
            String ds = d != null ? d.toString() : "";
            boolean match = exact
                    ? s.equals(text) || ds.equals(text)
                    : (s.contains(text) || ds.contains(text));
            if (!match) continue;
            if (n.isClickable() && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                overlay.markClick(r.centerX(), r.centerY());
                return true;
            }
            AccessibilityNodeInfo p = n.getParent();
            while (p != null) {
                if (p.isClickable() && p.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    Rect r = new Rect();
                    p.getBoundsInScreen(r);
                    overlay.markClick(r.centerX(), r.centerY());
                    return true;
                }
                p = p.getParent();
            }
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (!r.isEmpty()) {
                clickAt(r.centerX(), r.centerY());
                return true;
            }
        }
        return false;
    }

    private void collect(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> out) {
        if (node == null) return;
        out.add(node);
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) collect(node.getChild(i), out);
    }

    private void clickAt(int x, int y) {
        overlay.markClick(x, y);
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription.Builder b = new GestureDescription.Builder();
        b.addStroke(new GestureDescription.StrokeDescription(path, 0, 60));
        dispatchGesture(b.build(), null, null);
    }

    private void swipe(boolean up, int distance, int duration) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int cx = dm.widthPixels / 2;
        int startY = up ? dm.heightPixels * 3 / 4 : dm.heightPixels / 4;
        int endY = up ? startY - distance : startY + distance;
        overlay.markSwipe(cx, startY, cx, endY);
        Path path = new Path();
        path.moveTo(cx, startY);
        path.lineTo(cx, endY);
        GestureDescription.Builder b = new GestureDescription.Builder();
        b.addStroke(new GestureDescription.StrokeDescription(path, 0, Math.max(100, duration)));
        dispatchGesture(b.build(), null, null);
    }

    // ---------- 通知 ----------

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "自动点击助手", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text) {
        PendingIntent piStart = PendingIntent.getBroadcast(this, 0,
                new Intent(ACTION_START).setPackage(getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent piPause = PendingIntent.getBroadcast(this, 1,
                new Intent(ACTION_PAUSE).setPackage(getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent piOpen = PendingIntent.getActivity(this, 2,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent piControl = PendingIntent.getBroadcast(this, 3,
                new Intent(ACTION_OPEN_CONTROL).setPackage(getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_click)
                .setContentTitle("自动点击助手")
                .setContentText(text)
                .setContentIntent(piOpen)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        b.addAction(new NotificationCompat.Action(R.drawable.ic_stat_click, "悬浮窗", piControl));
        b.addAction(new NotificationCompat.Action(R.drawable.ic_stat_click, "开始", piStart));
        b.addAction(new NotificationCompat.Action(R.drawable.ic_stat_click, "暂停", piPause));
        return b.build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, buildNotification(text));
    }

    class ActionReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (ACTION_OPEN_CONTROL.equals(action)) {
                openControl();
            } else if (ACTION_START.equals(action)) {
                start();
            } else if (ACTION_PAUSE.equals(action)) {
                pause();
            } else if (ACTION_STOP.equals(action)) {
                stop();
            }
        }
    }
}
