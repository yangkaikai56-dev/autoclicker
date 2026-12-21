package com.example.autoclicker;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** 悬浮窗管理:控制面板(开始/暂停)+ 步骤提示 + 点击/滑动位置绘制。 */
final class OverlayManager {
    private static OverlayManager sInstance;
    private final Context app;
    private final WindowManager wm;

    private View controlView;
    private WindowManager.LayoutParams controlParams;
    private HudView hudView;
    private boolean controlShown = false;
    private boolean hudShown = false;

    static OverlayManager get(Context c) {
        if (sInstance == null) sInstance = new OverlayManager(c.getApplicationContext());
        return sInstance;
    }

    private OverlayManager(Context c) {
        app = c;
        wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
    }

    static boolean canDraw(Context c) {
        return Settings.canDrawOverlays(c);
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    /** 显示控制面板(仅显示,不运行脚本)。 */
    void showControl(Runnable onStart, Runnable onPause, Runnable onClose) {
        if (controlShown) return;
        if (controlView == null) buildControl(onStart, onPause, onClose);
        try {
            wm.addView(controlView, controlParams);
            controlShown = true;
        } catch (Exception ignored) { }
        showHud();
    }

    void hideControl() {
        hideHud();
        if (controlShown && controlView != null) {
            try { wm.removeView(controlView); } catch (Exception ignored) { }
            controlShown = false;
        }
    }

    boolean isControlShown() { return controlShown; }

    void setStatus(String text) {
        if (hudView != null) hudView.setStepText(text);
    }

    void markClick(int x, int y) {
        if (hudView != null) hudView.addClick(x, y);
    }

    void markSwipe(int x1, int y1, int x2, int y2) {
        if (hudView != null) hudView.addSwipe(x1, y1, x2, y2);
    }

    private void buildControl(final Runnable onStart, final Runnable onPause, final Runnable onClose) {
        LinearLayout root = new LinearLayout(app);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#DD212121"));
        root.setPadding(14, 6, 14, 10);

        final TextView handle = new TextView(app);
        handle.setText("☰ 脚本控制(可拖动)");
        handle.setTextColor(Color.WHITE);
        handle.setTextSize(13);
        handle.setPadding(4, 4, 4, 10);
        root.addView(handle);

        LinearLayout row = new LinearLayout(app);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button bStart = new Button(app);
        bStart.setText("开始");
        bStart.setOnClickListener(v -> onStart.run());
        Button bPause = new Button(app);
        bPause.setText("暂停");
        bPause.setOnClickListener(v -> onPause.run());
        Button bClose = new Button(app);
        bClose.setText("关闭");
        bClose.setOnClickListener(v -> onClose.run());
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        bStart.setLayoutParams(bp);
        bPause.setLayoutParams(bp);
        bClose.setLayoutParams(bp);
        row.addView(bStart);
        row.addView(bPause);
        row.addView(bClose);
        root.addView(row);

        controlParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        controlParams.gravity = Gravity.TOP | Gravity.START;
        controlParams.x = 20;
        controlParams.y = 140;

        handle.setOnTouchListener(new View.OnTouchListener() {
            float initX, initY;
            int baseX, baseY;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = e.getRawX();
                        initY = e.getRawY();
                        baseX = controlParams.x;
                        baseY = controlParams.y;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        controlParams.x = baseX + (int) (e.getRawX() - initX);
                        controlParams.y = baseY + (int) (e.getRawY() - initY);
                        try { wm.updateViewLayout(controlView, controlParams); } catch (Exception ignored) { }
                        return true;
                    default:
                        return true;
                }
            }
        });
        controlView = root;
    }

    private void showHud() {
        if (hudShown) return;
        if (hudView == null) hudView = new HudView(app);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        try {
            wm.addView(hudView, p);
            hudShown = true;
        } catch (Exception ignored) { }
    }

    private void hideHud() {
        if (hudShown && hudView != null) {
            try { wm.removeView(hudView); } catch (Exception ignored) { }
            hudShown = false;
        }
    }

    // ---------- HUD 绘制层 ----------

    static final class HudView extends View {
        private static final Handler HANDLER = new Handler(Looper.getMainLooper());
        private static final long FADE_MS = 1500L;

        private final Paint textBg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint markPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final List<Mark> marks = new ArrayList<>();
        private String stepText = "就绪 · 点悬浮窗「开始」运行";

        private final Runnable ticker = new Runnable() {
            @Override public void run() {
                long now = System.currentTimeMillis();
                Iterator<Mark> it = marks.iterator();
                while (it.hasNext()) {
                    if (now - it.next().time > FADE_MS) it.remove();
                }
                invalidate();
                if (!marks.isEmpty()) HANDLER.postDelayed(this, 40);
            }
        };

        HudView(Context c) {
            super(c);
            textBg.setColor(Color.parseColor("#AA000000"));
            textPaint.setColor(Color.WHITE);
            textPaint.setTextSize(30);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            markPaint.setStyle(Paint.Style.STROKE);
            markPaint.setStrokeWidth(5);
            markPaint.setColor(Color.parseColor("#FFFF4080"));
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeWidth(7);
            linePaint.setColor(Color.parseColor("#FF00E5FF"));
        }

        void setStepText(String s) {
            stepText = s;
            invalidate();
        }

        void addClick(int x, int y) {
            marks.add(new Mark(x, y, -1, -1, System.currentTimeMillis()));
            HANDLER.post(ticker);
        }

        void addSwipe(int x1, int y1, int x2, int y2) {
            marks.add(new Mark(x1, y1, x2, y2, System.currentTimeMillis()));
            HANDLER.post(ticker);
        }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            int w = getWidth();
            c.drawRoundRect(new RectF(20, 20, Math.max(21, w - 20), 100), 12, 12, textBg);
            c.drawText(stepText, 40, 72, textPaint);

            long now = System.currentTimeMillis();
            for (Mark m : marks) {
                float age = now - m.time;
                if (age > FADE_MS) continue;
                int alpha = (int) (255 * (1 - age / (float) FADE_MS));
                markPaint.setAlpha(alpha);
                linePaint.setAlpha(alpha);
                if (m.x2 < 0) {
                    float r = 22 + age * 0.04f;
                    c.drawCircle(m.x1, m.y1, r, markPaint);
                    c.drawLine(m.x1 - 14, m.y1, m.x1 + 14, m.y1, markPaint);
                    c.drawLine(m.x1, m.y1 - 14, m.x1, m.y1 + 14, markPaint);
                } else {
                    c.drawLine(m.x1, m.y1, m.x2, m.y2, linePaint);
                    c.drawCircle(m.x2, m.y2, 16, linePaint);
                }
            }
        }

        static final class Mark {
            final int x1, y1, x2, y2;
            final long time;
            Mark(int x1, int y1, int x2, int y2, long time) {
                this.x1 = x1;
                this.y1 = y1;
                this.x2 = x2;
                this.y2 = y2;
                this.time = time;
            }
        }
    }
}
