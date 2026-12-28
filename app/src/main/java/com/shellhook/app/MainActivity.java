package com.shellhook.app;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.text.method.ScrollingMovementMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * ShellHook — 无 root / 不改 APK，仅 shell(uid 2000) 权限的 Hook 工具箱。
 * M0: 工程骨架 + 本地自检。后续 M1/M2/M3/M4 依次加入诊断仪、Shell Daemon、无障碍、JVMTI。
 */
public class MainActivity extends Activity {

    private TextView logView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(12), dp(12), dp(12));
        root.setBackgroundColor(0xFF12151A);

        TextView title = new TextView(this);
        title.setText("ShellHook · shell-only hook toolkit");
        title.setTextColor(0xFFE6EDF3);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("无 root · 不改 APK · 只靠 shell(uid 2000)");
        sub.setTextColor(0xFF8B949E);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        root.addView(sub);

        Button btn = new Button(this);
        btn.setText("本地自检");
        btn.setAllCaps(false);
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                localSelfCheck();
            }
        });
        root.addView(btn);

        ScrollView sv = new ScrollView(this);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        sv.setLayoutParams(svLp);

        logView = new TextView(this);
        logView.setTextColor(0xFFCBD5E1);
        logView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        logView.setTypeface(android.graphics.Typeface.MONOSPACE);
        logView.setGravity(Gravity.START);
        logView.setMovementMethod(new ScrollingMovementMethod());
        logView.setText("就绪。\n");
        sv.addView(logView);
        root.addView(sv);

        setContentView(root);
        localSelfCheck();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void log(String s) {
        logView.append(s + "\n");
    }

    private void localSelfCheck() {
        log("== 本地自检 ==");
        log("package      : " + getPackageName());
        log("Build.TYPE   : " + Build.TYPE);
        log("Build.TAGS   : " + Build.TAGS);
        log("Build.SDK    : " + Build.VERSION.SDK_INT);
        log("Build.ABI    : " + Build.SUPPORTED_ABIS[0]);
        log("debuggable   : " + ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0));
        log("（本机 shell 能力矩阵需等 Shell Daemon 启动后由 M1 诊断仪输出）");
    }
}
