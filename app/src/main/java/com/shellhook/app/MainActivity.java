package com.shellhook.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.method.ScrollingMovementMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.SecureRandom;

/**
 * ShellHook 主界面。
 * L1 诊断仪 + L2 Shell Daemon 客户端（M1/M2）。
 */
public class MainActivity extends Activity {

    private TextView logView;
    private EditText cmdInput;
    private String token;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        SharedPreferences sp = getSharedPreferences("sh", MODE_PRIVATE);
        token = sp.getString("token", null);
        if (token == null) {
            token = randomHex(12);
            sp.edit().putString("token", token).apply();
        }
        Rpc.setToken(token);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF12151A);
        int pad = dp(12);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("ShellHook · shell-only hook toolkit");
        title.setTextColor(0xFFE6EDF3);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("无 root · 不改 APK · 只靠 shell(uid 2000)  |  token: " + token);
        sub.setTextColor(0xFF8B949E);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        root.addView(sub);

        addButton(root, "1. 复制启动命令（到 adb / Shizuku 终端粘贴）", new View.OnClickListener() {
            @Override public void onClick(View v) { copyStartCommand(); }
        });
        addButton(root, "2. 测试连接 (ping)", new View.OnClickListener() {
            @Override public void onClick(View v) { doPing(); }
        });
        addButton(root, "3. 运行诊断（L1 能力矩阵）", new View.OnClickListener() {
            @Override public void onClick(View v) { doDiag(); }
        });

        cmdInput = new EditText(this);
        cmdInput.setHint("白名单命令，如: settings get global adb_enabled");
        cmdInput.setTextColor(0xFFE6EDF3);
        cmdInput.setHintTextColor(0xFF6B7280);
        cmdInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        cmdInput.setSingleLine(true);
        root.addView(cmdInput);

        addButton(root, "4. 执行上方命令", new View.OnClickListener() {
            @Override public void onClick(View v) { doExec(); }
        });

        addButton(root, "5. 启用无障碍（经 shell 写 secure settings）", new View.OnClickListener() {
            @Override public void onClick(View v) { doEnableAccessibility(); }
        });
        addButton(root, "6. Dump 当前界面节点树（L3a）", new View.OnClickListener() {
            @Override public void onClick(View v) { doDumpTree(); }
        });
        addButton(root, "7. 按上方输入文本点击", new View.OnClickListener() {
            @Override public void onClick(View v) { doClickText(); }
        });

        addButton(root, "8. JVMTI attach（上方输入目标包名，仅 debuggable）", new View.OnClickListener() {
            @Override public void onClick(View v) { doAttach(); }
        });

        ScrollView sv = new ScrollView(this);
        sv.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        logView = new TextView(this);
        logView.setTextColor(0xFFCBD5E1);
        logView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setGravity(Gravity.START);
        logView.setMovementMethod(new ScrollingMovementMethod());
        sv.addView(logView);
        root.addView(sv);

        setContentView(root);

        log("就绪。");
        log("步骤：1 复制启动命令 → 在 adb/Shizuku shell 中执行 → 2 测试连接 → 3 诊断");
        log("启动命令：");
        log("  " + startCommand());
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void addButton(LinearLayout root, String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setOnClickListener(l);
        root.addView(b);
    }

    private void log(final String s) {
        if (logView == null) return;
        if (Thread.currentThread() == getMainLooper().getThread()) {
            logView.append(s + "\n");
        } else {
            runOnUiThread(new Runnable() {
                @Override public void run() { logView.append(s + "\n"); }
            });
        }
    }

    private static String randomHex(int n) {
        byte[] b = new byte[n];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private String startCommand() {
        return "APK=$(pm path com.shellhook.app | cut -d: -f2); "
                + "nohup app_process -Djava.class.path=$APK /system/bin com.shellhook.daemon.Main "
                + "--token " + token + " > /data/local/tmp/shellhook.log 2>&1 &";
    }

    private void copyStartCommand() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("shellhook-start", startCommand()));
            log("已复制启动命令到剪贴板。在 adb/Shizuku shell 里粘贴执行。");
        }
    }

    private void doPing() {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject r = Rpc.call("ping", null);
                    log("ping -> " + r.optString("out", r.toString()));
                } catch (Exception e) {
                    log("ping 失败: " + e);
                    log("  → daemon 未启动？先执行「复制启动命令」里的命令。");
                }
            }
        }).start();
    }

    private void doDiag() {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject r = Rpc.call("diag", null);
                    JSONArray items = r.optJSONArray("items");
                    if (items == null) {
                        log("diag 无返回: " + r);
                        return;
                    }
                    log("=== L1 诊断仪（shell uid 内实测） ===");
                    String patch = "";
                    String debuggable = "";
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject it = items.getJSONObject(i);
                        String name = it.optString("name");
                        String out = it.optString("out", "").trim().replace("\n", " | ");
                        if ("security_patch".equals(name)) patch = out;
                        if ("ro.debuggable".equals(name)) debuggable = out;
                        log("[" + name + "] " + (out.isEmpty() ? "(空)" : out));
                    }
                    log("--- 结论 ---");
                    if (!patch.isEmpty() && patch.compareTo("2024-06-01") < 0) {
                        log("⚠ 补丁日期 " + patch + " < 2024-06-01：处于 CVE-2024-31317 区间（Zygote 注入，shell 可直接打）");
                    } else {
                        log("补丁 " + patch + "：CVE-2024-31317 / CVE-2024-0044 类注入面已封");
                    }
                    if ("1".equals(debuggable)) {
                        log("ro.debuggable=1 → 全局可调试，JVMTI attach 可对任意应用");
                    } else {
                        log("ro.debuggable=" + debuggable + " → JVMTI attach 仅对 debuggable 目标有效（L3b）");
                    }
                } catch (Exception e) {
                    log("diag 失败: " + e);
                }
            }
        }).start();
    }

    private void doExec() {
        final String text = cmdInput.getText().toString().trim();
        if (text.isEmpty()) { log("请输入命令"); return; }
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String[] parts = text.split("\\s+");
                    JSONArray a = new JSONArray();
                    for (String p : parts) a.put(p);
                    JSONObject r = Rpc.call("sh", a);
                    log("$ " + text);
                    log("  " + r.optString("out", "").trim().replace("\n", "\n  "));
                } catch (Exception e) {
                    log("exec 失败: " + e);
                }
            }
        }).start();
    }

    private static JSONArray arr(String... xs) {
        JSONArray a = new JSONArray();
        for (String s : xs) a.put(s);
        return a;
    }

    /** L3a: 用 shell 权限直接写 secure settings 打开无障碍服务（不用进系统设置点） */
    private void doEnableAccessibility() {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final String comp = "com.shellhook.app/com.shellhook.app.HookAccessibilityService";
                    JSONObject g = Rpc.call("sh", arr("settings", "get", "secure", "enabled_accessibility_services"));
                    String cur = g.optString("out", "").trim();
                    if ("null".equals(cur)) cur = "";
                    String next = cur.isEmpty() ? comp : (cur.contains(comp) ? cur : cur + ":" + comp);
                    JSONObject p1 = Rpc.call("sh", arr("settings", "put", "secure", "enabled_accessibility_services", next));
                    JSONObject p2 = Rpc.call("sh", arr("settings", "put", "secure", "accessibility_enabled", "1"));
                    log("无障碍开关: out=" + p1.optString("out", "").trim() + " | " + p2.optString("out", "").trim());
                    log("  enabled_accessibility_services = " + next);
                    log("  若未立即生效，去 设置→无障碍 手动打开「ShellHook 无障碍观测面」一次");
                } catch (Exception e) {
                    log("启用无障碍失败: " + e);
                }
            }
        }).start();
    }

    private void doDumpTree() {
        log("=== 无障碍节点树（L3a） ===");
        log(HookAccessibilityService.dumpTree());
    }

    private void doClickText() {
        String s = cmdInput.getText().toString().trim();
        if (s.isEmpty()) {
            log("先在上方输入要点击的文本");
            return;
        }
        log("clickByText(\"" + s + "\") -> " + HookAccessibilityService.clickByText(s));
    }

    /** L3b: 对 debuggable 目标做 JVMTI attach（不改 APK 的进程内注入） */
    private void doAttach() {
        final String pkg = cmdInput.getText().toString().trim();
        if (pkg.isEmpty()) {
            log("先在上方输入目标包名（必须是 debuggable 的 app）");
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject ex = Rpc.call("extract", null);
                    if (!ex.optBoolean("ok", false)) {
                        log("提取 agent.so 失败: " + ex.optString("out"));
                        return;
                    }
                    String so = ex.optString("out", "").trim();
                    log("agent.so -> " + so);
                    JSONObject at = Rpc.call("sh", arr("am", "attach-agent", pkg, so));
                    log("am attach-agent " + pkg + " -> " + at.optString("out", "").trim());
                    log("看 logcat: logcat -d -s ShellHookAgent");
                    JSONObject lg = Rpc.call("sh", arr("logcat", "-d", "-s", "ShellHookAgent"));
                    log(lg.optString("out", "").trim());
                } catch (Exception e) {
                    log("attach 失败: " + e);
                }
            }
        }).start();
    }
}
