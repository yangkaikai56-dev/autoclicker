package com.example.autoclicker;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** 主界面:脚本管理、配置动作(含条件)、设置循环/倒计时、启动/停止服务。 */
public class MainActivity extends AppCompatActivity {

    private JSONArray steps;
    private JSONArray scripts;
    private StepAdapter adapter;
    private ListView listView;
    private TextView tvEmpty, tvStatus, tvScript;
    private Button btnToggle;
    private EditText etLoop, etCountdown;

    private static final int REQ_NOTIF = 1001;
    private static final int REQ_OVERLAY = 1002;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        listView = findViewById(R.id.list);
        tvEmpty = findViewById(R.id.tv_empty);
        tvStatus = findViewById(R.id.tv_status);
        tvScript = findViewById(R.id.tv_script);
        btnToggle = findViewById(R.id.btn_toggle);
        etLoop = findViewById(R.id.et_loop);
        etCountdown = findViewById(R.id.et_countdown);

        loadCurrent();

        adapter = new StepAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((p, v, pos, id) -> showEditDialog(pos));
        listView.setOnItemLongClickListener((p, v, pos, id) -> {
            new AlertDialog.Builder(MainActivity.this)
                    .setTitle(Steps.describe(steps.optJSONObject(pos)))
                    .setItems(new String[]{"上移", "下移", "删除"}, (d, w) -> {
                        if (w == 0 && pos > 0) swap(pos, pos - 1);
                        else if (w == 1 && pos < steps.length() - 1) swap(pos, pos + 1);
                        else if (w == 2) { steps.remove(pos); persist(); }
                    }).show();
            return true;
        });

        findViewById(R.id.btn_add).setOnClickListener(v -> showAddMenu());
        btnToggle.setOnClickListener(v -> onToggle());
        findViewById(R.id.btn_script).setOnClickListener(v -> showScriptMenu());
        findViewById(R.id.btn_script_new).setOnClickListener(v -> newScript());
        findViewById(R.id.btn_script_rename).setOnClickListener(v -> renameScript());
        findViewById(R.id.btn_script_delete).setOnClickListener(v -> deleteScript());

        requestNotifPermission();
        refreshUI();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUI();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OVERLAY && OverlayManager.canDraw(this)) {
            // 用户从悬浮窗权限设置返回,自动打开控制台
            if (ClickerService.instance != null) ClickerService.instance.openControl();
        }
        refreshUI();
    }

    private void loadCurrent() {
        scripts = Steps.loadScripts(this);
        steps = Steps.currentSteps(this);
        etLoop.setText(String.valueOf(Steps.loopInterval(this)));
        etCountdown.setText(String.valueOf(Steps.countdown(this)));
    }

    private void refreshUI() {
        int idx = Steps.currentIndex(this);
        tvScript.setText("脚本 " + (idx + 1) + "/" + scripts.length() + " · "
                + Steps.scriptName(scripts.optJSONObject(idx)));
        boolean enabled = isAccessibilityEnabled();
        boolean running = ClickerService.instance != null && ClickerService.instance.isRunning();
        String overlay = OverlayManager.canDraw(this) ? "有" : "无";
        tvStatus.setText("无障碍:" + (enabled ? "已开启" : "未开启")
                + " | 悬浮窗:" + overlay + " | 状态:" + (running ? "运行中" : "已停止"));
        btnToggle.setText("打开悬浮控制台");
        tvEmpty.setVisibility(steps.length() == 0 ? View.VISIBLE : View.GONE);
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private boolean isAccessibilityEnabled() {
        String flat = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (flat == null) return false;
        String target = getPackageName() + "/" + ClickerService.class.getName();
        for (String s : flat.split(":")) {
            if (s.equalsIgnoreCase(target)) return true;
        }
        return false;
    }

    private void requestNotifPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
    }

    private void onToggle() {
        if (!isAccessibilityEnabled()) {
            new AlertDialog.Builder(this)
                    .setTitle("需要先开启无障碍服务")
                    .setMessage("接下来会打开系统设置,找到「自动点击助手」并打开开关。")
                    .setPositiveButton("去开启", (d, w) -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        saveSettings();
        if (!OverlayManager.canDraw(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("需要悬浮窗权限")
                    .setMessage("脚本运行需要悬浮控制台(开始/暂停)和点击位置提示,请授予悬浮窗权限。")
                    .setPositiveButton("去授权", (d, w) -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            startActivityForResult(
                                    new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
                                    REQ_OVERLAY);
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        if (ClickerService.instance != null) {
            ClickerService.instance.openControl();
        } else {
            Toast.makeText(this, "服务尚未连接,稍等一下再试", Toast.LENGTH_SHORT).show();
        }
        new android.os.Handler().postDelayed(this::refreshUI, 300);
    }

    private void saveSettings() {
        long loop = parseLong(etLoop.getText().toString(), 1000L);
        long cd = parseLong(etCountdown.getText().toString(), 3000L);
        Steps.setLoopInterval(this, Math.max(50L, loop));
        Steps.setCountdown(this, Math.max(0L, cd));
    }

    private long parseLong(String s, long def) {
        try { return Long.parseLong(s.trim()); } catch (Exception e) { return def; }
    }

    private void persist() {
        Steps.saveCurrentSteps(this, steps);
        refreshUI();
    }

    private void swap(int a, int b) {
        try {
            Object o = steps.opt(a);
            steps.put(a, steps.opt(b));
            steps.put(b, o);
            persist();
        } catch (JSONException e) {
            Toast.makeText(this, "排序失败", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------- 脚本管理 ----------

    private void showScriptMenu() {
        String[] names = new String[scripts.length()];
        for (int i = 0; i < scripts.length(); i++) {
            names[i] = (i == Steps.currentIndex(this) ? "▶ " : "") + Steps.scriptName(scripts.optJSONObject(i));
        }
        new AlertDialog.Builder(this)
                .setTitle("选择脚本")
                .setItems(names, (d, w) -> {
                    Steps.setCurrentIndex(this, w);
                    loadCurrent();
                    refreshUI();
                }).show();
    }

    private void newScript() {
        final EditText et = new EditText(this);
        et.setHint("脚本名称");
        new AlertDialog.Builder(this)
                .setTitle("新建脚本")
                .setView(et)
                .setPositiveButton("创建", (d, w) -> {
                    String name = et.getText().toString().trim();
                    if (name.isEmpty()) name = "脚本 " + (scripts.length() + 1);
                    scripts.put(Steps.newScript(name));
                    Steps.saveScripts(this, scripts);
                    Steps.setCurrentIndex(this, scripts.length() - 1);
                    loadCurrent();
                    refreshUI();
                    Toast.makeText(this, "已创建:" + name, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void renameScript() {
        final EditText et = new EditText(this);
        et.setText(Steps.scriptName(scripts.optJSONObject(Steps.currentIndex(this))));
        new AlertDialog.Builder(this)
                .setTitle("重命名脚本")
                .setView(et)
                .setPositiveButton("保存", (d, w) -> {
                    String name = et.getText().toString().trim();
                    JSONObject cur = scripts.optJSONObject(Steps.currentIndex(this));
                    if (cur == null || name.isEmpty()) return;
                    try { cur.put("name", name); } catch (JSONException ignored) { }
                    Steps.saveScripts(this, scripts);
                    refreshUI();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void deleteScript() {
        if (scripts.length() <= 1) {
            Toast.makeText(this, "至少保留一个脚本", Toast.LENGTH_SHORT).show();
            return;
        }
        int idx = Steps.currentIndex(this);
        String name = Steps.scriptName(scripts.optJSONObject(idx));
        new AlertDialog.Builder(this)
                .setTitle("删除脚本:" + name)
                .setMessage("删除后无法恢复,确定吗?")
                .setPositiveButton("删除", (d, w) -> {
                    scripts.remove(idx);
                    Steps.saveScripts(this, scripts);
                    Steps.setCurrentIndex(this, Math.max(0, idx - 1));
                    loadCurrent();
                    refreshUI();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------- 添加 / 编辑动作 ----------

    private void showAddMenu() {
        new AlertDialog.Builder(this)
                .setTitle("添加动作")
                .setItems(new String[]{"点击文字(识别屏幕)", "点击坐标", "上滑 / 下滑", "等待"}, (d, w) -> {
                    switch (w) {
                        case 0: editStep(null, Steps.TYPE_CLICK_TEXT); break;
                        case 1: editStep(null, Steps.TYPE_CLICK_POINT); break;
                        case 2: editStep(null, Steps.TYPE_SWIPE); break;
                        case 3: editStep(null, Steps.TYPE_WAIT); break;
                    }
                }).show();
    }

    private void showEditDialog(int pos) {
        JSONObject step = steps.optJSONObject(pos);
        if (step == null) return;
        String type = step.optString("type", "");
        new AlertDialog.Builder(this)
                .setTitle(Steps.describe(step))
                .setItems(new String[]{"编辑", "删除"}, (d, w) -> {
                    if (w == 0) editStep(pos, type);
                    else { steps.remove(pos); persist(); }
                }).show();
    }

    private void editStep(final Integer pos, String type) {
        View v = getLayoutInflater().inflate(R.layout.dialog_step, null);
        LinearLayout fText = v.findViewById(R.id.f_text);
        LinearLayout fPoint = v.findViewById(R.id.f_point);
        LinearLayout fSwipe = v.findViewById(R.id.f_swipe);
        LinearLayout fWait = v.findViewById(R.id.f_wait);
        EditText etText = v.findViewById(R.id.et_text);
        Spinner spMatch = v.findViewById(R.id.sp_match);
        EditText etX = v.findViewById(R.id.et_x);
        EditText etY = v.findViewById(R.id.et_y);
        Spinner spDir = v.findViewById(R.id.sp_dir);
        EditText etDist = v.findViewById(R.id.et_dist);
        EditText etDur = v.findViewById(R.id.et_dur);
        EditText etWait = v.findViewById(R.id.et_wait);
        // 条件控件
        Spinner spCondMode = v.findViewById(R.id.sp_cond_mode);
        EditText etCondText = v.findViewById(R.id.et_cond_text);
        EditText etCondTimeout = v.findViewById(R.id.et_cond_timeout);
        Spinner spCondFail = v.findViewById(R.id.sp_cond_fail);

        fText.setVisibility(View.GONE);
        fPoint.setVisibility(View.GONE);
        fSwipe.setVisibility(View.GONE);
        fWait.setVisibility(View.GONE);

        JSONObject old = pos != null ? steps.optJSONObject(pos) : null;
        if (Steps.TYPE_CLICK_TEXT.equals(type)) {
            fText.setVisibility(View.VISIBLE);
            if (old != null) {
                etText.setText(old.optString("text", ""));
                spMatch.setSelection("exact".equals(old.optString("match")) ? 1 : 0);
            }
        } else if (Steps.TYPE_CLICK_POINT.equals(type)) {
            fPoint.setVisibility(View.VISIBLE);
            if (old != null) {
                etX.setText(String.valueOf(old.optInt("x", 0)));
                etY.setText(String.valueOf(old.optInt("y", 0)));
            }
        } else if (Steps.TYPE_SWIPE.equals(type)) {
            fSwipe.setVisibility(View.VISIBLE);
            if (old != null) {
                spDir.setSelection("down".equals(old.optString("dir")) ? 1 : 0);
                etDist.setText(String.valueOf(old.optInt("distance", 400)));
                etDur.setText(String.valueOf(old.optInt("duration", 400)));
            }
        } else if (Steps.TYPE_WAIT.equals(type)) {
            fWait.setVisibility(View.VISIBLE);
            if (old != null) etWait.setText(String.valueOf(old.optLong("ms", 500)));
        }

        // 恢复条件设置
        if (old != null) {
            String mode = old.optString("cond_mode", Steps.COND_NONE);
            String[] modes = {Steps.COND_NONE, Steps.COND_CONTAINS, Steps.COND_NOT_CONTAINS,
                    Steps.COND_EQUALS, Steps.COND_NOT_EQUALS};
            for (int i = 0; i < modes.length; i++) {
                if (modes[i].equals(mode)) { spCondMode.setSelection(i); break; }
            }
            etCondText.setText(old.optString("cond_text", ""));
            etCondTimeout.setText(String.valueOf(old.optLong("cond_timeout", 0)));
            spCondFail.setSelection(Steps.FAIL_ABORT.equals(old.optString("cond_on_fail")) ? 1 : 0);
        }

        new AlertDialog.Builder(this)
                .setTitle(pos == null ? "添加动作" : "编辑动作")
                .setView(v)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> {
                    try {
                        JSONObject o = new JSONObject();
                        o.put("type", type);
                        if (Steps.TYPE_CLICK_TEXT.equals(type)) {
                            o.put("text", etText.getText().toString());
                            o.put("match", spMatch.getSelectedItemPosition() == 1 ? "exact" : "contains");
                        } else if (Steps.TYPE_CLICK_POINT.equals(type)) {
                            o.put("x", (int) parseLong(etX.getText().toString(), 0));
                            o.put("y", (int) parseLong(etY.getText().toString(), 0));
                        } else if (Steps.TYPE_SWIPE.equals(type)) {
                            o.put("dir", spDir.getSelectedItemPosition() == 1 ? "down" : "up");
                            o.put("distance", (int) parseLong(etDist.getText().toString(), 400));
                            o.put("duration", (int) parseLong(etDur.getText().toString(), 400));
                        } else if (Steps.TYPE_WAIT.equals(type)) {
                            o.put("ms", parseLong(etWait.getText().toString(), 500));
                        }
                        // 条件
                        String[] modes = {Steps.COND_NONE, Steps.COND_CONTAINS, Steps.COND_NOT_CONTAINS,
                                Steps.COND_EQUALS, Steps.COND_NOT_EQUALS};
                        o.put("cond_mode", modes[spCondMode.getSelectedItemPosition()]);
                        o.put("cond_text", etCondText.getText().toString());
                        o.put("cond_timeout", parseLong(etCondTimeout.getText().toString(), 0));
                        o.put("cond_on_fail", spCondFail.getSelectedItemPosition() == 1
                                ? Steps.FAIL_ABORT : Steps.FAIL_SKIP);
                        if (pos == null) steps.put(o); else steps.put(pos, o);
                        persist();
                    } catch (JSONException e) {
                        Toast.makeText(this, "保存失败", Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }

    // ---------- 列表适配器 ----------

    class StepAdapter extends BaseAdapter {
        @Override public int getCount() { return steps.length(); }
        @Override public Object getItem(int i) { return steps.opt(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View cv, ViewGroup parent) {
            if (cv == null) cv = getLayoutInflater().inflate(R.layout.item_step, parent, false);
            TextView no = cv.findViewById(R.id.tv_no);
            TextView desc = cv.findViewById(R.id.tv_desc);
            no.setText(String.valueOf(i + 1));
            desc.setText(Steps.describe(steps.optJSONObject(i)));
            return cv;
        }
    }
}
