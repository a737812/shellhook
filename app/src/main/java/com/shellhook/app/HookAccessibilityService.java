package com.shellhook.app;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.List;

/**
 * L3a —— 无障碍观测面。
 *
 * 不需 root、不改任何 APK：shell 权限可以直接往 secure settings 里写
 *   settings put secure enabled_accessibility_services com.shellhook.app/com.shellhook.app.HookAccessibilityService
 *   settings put secure accessibility_enabled 1
 * 把本服务打开；之后本服务就能读任意 app 当前窗口的节点树、按 text 查找并点击。
 */
public class HookAccessibilityService extends AccessibilityService {

    private static volatile HookAccessibilityService instance;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 观测面按需拉取（dumpTree/clickByText），这里不做事
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    public static HookAccessibilityService get() {
        return instance;
    }

    /** 把当前活动窗口的节点树 dump 成文本（带 class / viewId / text / desc / bounds） */
    public static String dumpTree() {
        HookAccessibilityService s = instance;
        if (s == null) {
            return "(无障碍服务未连接：先点「启用无障碍（shell 写设置）」，或在系统设置里手动开启本服务)";
        }
        AccessibilityNodeInfo root = s.getRootInActiveWindow();
        if (root == null) {
            return "(当前没有活动窗口节点；切到目标 app 后重试)";
        }
        StringBuilder sb = new StringBuilder();
        walk(root, 0, sb);
        return sb.toString();
    }

    private static void walk(AccessibilityNodeInfo n, int depth, StringBuilder sb) {
        if (n == null || sb.length() > 30000) return;
        for (int i = 0; i < depth; i++) sb.append("  ");
        CharSequence cls = n.getClassName();
        String vid = n.getViewIdResourceName();
        CharSequence txt = n.getText();
        CharSequence desc = n.getContentDescription();
        sb.append(cls == null ? "?" : cls.toString());
        if (vid != null) sb.append(" #").append(vid);
        if (txt != null && txt.length() > 0) sb.append(" text=\"").append(txt).append("\"");
        if (desc != null && desc.length() > 0) sb.append(" desc=\"").append(desc).append("\"");
        android.graphics.Rect rc = new android.graphics.Rect();
        n.getBoundsInScreen(rc);
        sb.append(" ").append(rc);
        if (n.isClickable()) sb.append(" [clickable]");
        sb.append("\n");
        int cc = n.getChildCount();
        for (int i = 0; i < cc; i++) {
            walk(n.getChild(i), depth + 1, sb);
        }
    }

    /** 按文本查找节点，并沿父链找到可点击的节点执行 click */
    public static String clickByText(String text) {
        HookAccessibilityService s = instance;
        if (s == null) return "无障碍服务未连接";
        AccessibilityNodeInfo root = s.getRootInActiveWindow();
        if (root == null) return "没有活动窗口";
        List<AccessibilityNodeInfo> list = root.findAccessibilityNodeInfosByText(text);
        if (list == null || list.isEmpty()) return "未找到包含文本的节点: " + text;
        AccessibilityNodeInfo cur = list.get(0);
        AccessibilityNodeInfo start = cur;
        while (cur != null) {
            if (cur.isClickable()) {
                boolean ok = cur.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                return "click " + (cur == start ? "target" : "parent") + " -> " + ok
                        + " (" + cur.getClassName() + ")";
            }
            cur = cur.getParent();
        }
        boolean ok = start.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        return "click fallback -> " + ok;
    }
}
