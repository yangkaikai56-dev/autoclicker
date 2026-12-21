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

/** 无障碍服务:按配置执行「点击文字 / 点击坐标 / 滑动 / 等待」,可循环、可倒计时启动。 */
public class ClickerService extends AccessibilityService {
    static ClickerService instance;

    private static final String CHANNEL_ID = "autoclicker_channel";
    private static final int NOTIF_ID = 1;
    private static final String ACTION_START = "com.example.autoclicker.START";
    private static final String ACTION_STOP = "com.example.autoclicker.STOP";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile boolean running = false;
    private Runnable stepRunnable;
    private ActionReceiver receiver;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        createChannel();
        receiver = new ActionReceiver();
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_START);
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
        stop();
        if (receiver != null) {
            unregisterReceiver(receiver);
            receiver = null;
        }
        instance = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 事件驱动非必需;点击时主动读取当前窗口即可。
    }

    @Override
    public void onInterrupt() { }

    // ---------- 对外控制 ----------

    void toggle() {
        if (running) stop(); else start();
    }

    void start() {
        if (running) return;
        JSONArray steps = Steps.load(this);
        if (steps.length() == 0) {
            updateNotification("没有步骤,请先在应用里添加");
            return;
        }
        long countdown = Steps.countdown(this);
        running = true;
        if (countdown > 0) {
            updateNotification("倒计时 " + (countdown / 1000) + " 秒后开始…");
            handler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (running) { updateNotification("运行中"); runStep(0); }
                }
            }, countdown);
        } else {
            updateNotification("运行中");
            runStep(0);
        }
    }

    void stop() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        stepRunnable = null;
        updateNotification("已停止");
    }

    boolean isRunning() {
        return running;
    }

    // ---------- 步骤执行 ----------

    private void runStep(final int index) {
        if (!running) return;
        final JSONArray steps = Steps.load(this);
        if (index >= steps.length()) {
            long loop = Steps.loopInterval(this);
            updateNotification("本轮完成 · " + loop + "ms 后循环");
            stepRunnable = new Runnable() {
                @Override public void run() {
                    if (running) runStep(0);
                }
            };
            handler.postDelayed(stepRunnable, Math.max(50L, loop));
            return;
        }

        JSONObject step = steps.optJSONObject(index);
        if (step == null) { runStep(index + 1); return; }
        String type = step.optString("type", "");
        long after = 300L; // 每步之后默认间隔,避免点太快

        switch (type) {
            case Steps.TYPE_CLICK_TEXT: {
                String text = step.optString("text", "");
                boolean exact = "exact".equals(step.optString("match", "contains"));
                boolean ok = clickByText(text, exact);
                updateNotification(ok ? "已点击文字: " + text : "未找到文字: " + text);
                break;
            }
            case Steps.TYPE_CLICK_POINT: {
                int x = step.optInt("x", 0);
                int y = step.optInt("y", 0);
                clickAt(x, y);
                updateNotification("已点击坐标 (" + x + "," + y + ")");
                break;
            }
            case Steps.TYPE_SWIPE: {
                boolean up = !"down".equals(step.optString("dir", "up"));
                int distance = step.optInt("distance", 400);
                int duration = step.optInt("duration", 400);
                swipe(up, distance, duration);
                updateNotification(up ? "已上滑" : "已下滑");
                after = Math.max(300L, duration + 100L);
                break;
            }
            case Steps.TYPE_WAIT: {
                after = step.optLong("ms", 500);
                updateNotification("等待 " + after + "ms");
                break;
            }
            default:
                break;
        }

        final int next = index + 1;
        stepRunnable = new Runnable() {
            @Override public void run() {
                if (running) runStep(next);
            }
        };
        handler.postDelayed(stepRunnable, after);
    }

    // ---------- 具体动作 ----------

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
            if (n.isClickable() && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            AccessibilityNodeInfo p = n.getParent();
            while (p != null) {
                if (p.isClickable() && p.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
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
        for (int i = 0; i < count; i++) {
            collect(node.getChild(i), out);
        }
    }

    private void clickAt(int x, int y) {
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
        PendingIntent piStop = PendingIntent.getBroadcast(this, 1,
                new Intent(ACTION_STOP).setPackage(getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent piOpen = PendingIntent.getActivity(this, 2,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_click)
                .setContentTitle("自动点击助手")
                .setContentText(text)
                .setContentIntent(piOpen)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        b.addAction(new NotificationCompat.Action(R.drawable.ic_stat_click, running ? "重新计时" : "开始", piStart));
        b.addAction(new NotificationCompat.Action(R.drawable.ic_stat_click, "停止", piStop));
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
            if (ACTION_START.equals(action)) {
                stop();
                start();
            } else if (ACTION_STOP.equals(action)) {
                stop();
            }
        }
    }
}
