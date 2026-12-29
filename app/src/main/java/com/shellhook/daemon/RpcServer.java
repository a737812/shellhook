package com.shellhook.daemon;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 127.0.0.1 line-JSON RPC server, 运行在 shell(uid 2000) 进程里。
 *
 * 协议：
 *   客户端 -> "AUTH <token>\n"               服务端 -> "OK\n" | "ERR\n"
 *   客户端 -> {"id":1,"cmd":"sh","args":[...]}\n
 *   服务端 -> {"id":1,"ok":true,"out":"...","code":0}\n
 */
public class RpcServer {

    /** 只允许这些可执行文件；命令行参数逐项校验，绝不经过 sh -c */
    private static final Set<String> ALLOWED = new HashSet<>(Arrays.asList(
            "pm", "am", "settings", "cmd", "appops", "dumpsys", "getprop",
            "id", "getenforce", "uname", "logcat", "wm", "input", "device_config"
    ));

    private final int port;
    private final String token;

    public RpcServer(int port, String token) {
        this.port = port;
        this.token = token;
    }

    public void serve() throws IOException {
        ServerSocket ss = new ServerSocket(port, 8, InetAddress.getByName("127.0.0.1"));
        System.out.println("listening on 127.0.0.1:" + ss.getLocalPort());
        System.out.flush();
        while (true) {
            final Socket c = ss.accept();
            Thread t = new Thread(new Runnable() {
                @Override public void run() { handle(c); }
            }, "rpc-" + c.getPort());
            t.setDaemon(true);
            t.start();
        }
    }

    private void handle(Socket sock) {
        try (Socket s = sock;
             BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
             BufferedWriter out = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8))) {
            s.setSoTimeout(60000);
            String auth = in.readLine();
            if (auth == null || !auth.equals("AUTH " + token)) {
                out.write("ERR\n");
                out.flush();
                return;
            }
            out.write("OK\n");
            out.flush();

            String line;
            while ((line = in.readLine()) != null) {
                JSONObject resp = dispatch(line);
                out.write(resp.toString());
                out.newLine();
                out.flush();
            }
        } catch (IOException ignored) {
        }
    }

    private JSONObject dispatch(String line) {
        JSONObject resp = new JSONObject();
        try {
            JSONObject req = new JSONObject(line);
            resp.put("id", req.optInt("id", 0));
            String cmd = req.optString("cmd", "");
            if ("ping".equals(cmd)) {
                resp.put("ok", true);
                resp.put("out", "pong uid=" + android.os.Process.myUid());
            } else if ("diag".equals(cmd)) {
                resp.put("ok", true);
                resp.put("items", diag());
            } else if ("extract".equals(cmd)) {
                try {
                    resp.put("ok", true);
                    resp.put("out", extractAgent());
                } catch (Exception e) {
                    resp.put("ok", false);
                    resp.put("out", "extract failed: " + e);
                }
            } else if ("sh".equals(cmd)) {
                JSONArray a = req.optJSONArray("args");
                if (a == null || a.length() == 0) {
                    resp.put("ok", false);
                    resp.put("out", "missing args");
                } else {
                    String[] argv = new String[a.length()];
                    for (int i = 0; i < a.length(); i++) argv[i] = a.optString(i, "");
                    resp.put("ok", true);
                    resp.put("code", exec(argv, 20000, resp));
                }
            } else {
                resp.put("ok", false);
                resp.put("out", "unknown cmd: " + cmd);
            }
        } catch (Exception e) {
            try {
                resp.put("ok", false);
                resp.put("out", "error: " + e);
            } catch (Exception ignored) {}
        }
        return resp;
    }

    /** 从 APK（java.class.path）里解出 assets/libshellhook_agent.so 到 /data/local/tmp/shellhook_agent.so */
    private String extractAgent() throws Exception {
        String cp = System.getProperty("java.class.path", "");
        String apk = null;
        for (String p : cp.split(":")) {
            if (p.endsWith(".apk") && new java.io.File(p).exists()) { apk = p; break; }
        }
        if (apk == null) throw new Exception("apk not found in java.class.path=" + cp);
        java.util.zip.ZipFile zf = new java.util.zip.ZipFile(apk);
        try {
            java.util.zip.ZipEntry e = zf.getEntry("assets/libshellhook_agent.so");
            if (e == null) throw new Exception("assets/libshellhook_agent.so missing in " + apk);
            java.io.File out = new java.io.File("/data/local/tmp/shellhook_agent.so");
            java.io.InputStream in = zf.getInputStream(e);
            java.io.FileOutputStream fo = new java.io.FileOutputStream(out);
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
            } finally {
                try { in.close(); } catch (Exception ignored) {}
                try { fo.close(); } catch (Exception ignored) {}
            }
            out.setExecutable(true, false);
            return out.getAbsolutePath();
        } finally {
            zf.close();
        }
    }

    /** 校验后执行白名单命令，返回 exit code，并把合并后的 stdout/stderr 写进 resp.out */
    private int exec(String[] argv, long timeoutMs, JSONObject resp) throws Exception {
        String head = argv[0];
        if (!ALLOWED.contains(head)) {
            resp.put("out", "denied: " + head + " (allowed: " + ALLOWED + ")");
            return -1;
        }
        for (String a : argv) {
            if (a == null) continue;
            if (a.indexOf('\n') >= 0 || a.indexOf('\r') >= 0 || a.indexOf(';') >= 0
                    || a.indexOf('|') >= 0 || a.indexOf('`') >= 0 || a.indexOf('$') >= 0) {
                resp.put("out", "denied: bad char in arg: " + a);
                return -1;
            }
        }
        ProcessBuilder pb = new ProcessBuilder(argv);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        final ByteArrayOutputStream bos = new ByteArrayOutputStream();
        Thread reader = new Thread(new Runnable() {
            @Override public void run() {
                byte[] buf = new byte[4096];
                int n;
                try {
                    while ((n = p.getInputStream().read(buf)) > 0) bos.write(buf, 0, n);
                } catch (IOException ignored) {}
            }
        });
        reader.setDaemon(true);
        reader.start();
        boolean done = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
        if (!done) p.destroyForcibly();
        reader.join(1000);
        resp.put("out", bos.toString("UTF-8"));
        return done ? p.exitValue() : -2;
    }

    /** L1 诊断仪：在 shell 进程里实测本机 shell 能力矩阵（全部为固定命令，无外部输入） */
    private JSONArray diag() {
        String[][] probes = {
                {"id",                  "id"},
                {"caps",                "grep -i cap /proc/self/status"},
                {"uid",                 "id -u"},
                {"release",             "getprop ro.build.version.release"},
                {"sdk",                 "getprop ro.build.version.sdk"},
                {"build.type",          "getprop ro.build.type"},
                {"ro.debuggable",       "getprop ro.debuggable"},
                {"ro.secure",           "getprop ro.secure"},
                {"jdwp.enabled",        "getprop persist.debug.dalvik.vm.jdwp.enabled"},
                {"security_patch",      "getprop ro.build.version.security_patch"},
                {"selinux",             "getenforce"},
                {"hidden_api_exempt",   "settings get global hidden_api_blacklist_exemptions"},
                {"acc_enabled",         "settings get secure accessibility_enabled"},
                {"acc_services",        "settings get secure enabled_accessibility_services"},
                {"pm",                  "pm list packages -3 | head -3"},
                {"overlay_list",        "cmd overlay list | head -5"},
                {"wrap_probe",          "setprop wrap.com.shellhook.probe 1 || true"},
                {"wrap_readback",       "getprop wrap.com.shellhook.probe"},
                {"zygote_socket",       "ls -la /dev/socket/zygote"},
                {"adb_wireless",        "settings get global adb_wifi_enabled"},
        };
        JSONArray items = new JSONArray();
        for (String[] p : probes) {
            String[] argv = { "/system/bin/sh", "-c", p[1] };
            JSONObject r = new JSONObject();
            JSONObject tmp = new JSONObject();
            try {
                int code = execRaw(argv, 8000, tmp);
                r.put("name", p[0]);
                r.put("cmd", p[1]);
                r.put("code", code);
                r.put("out", tmp.optString("out", ""));
            } catch (Exception e) {
                try {
                    r.put("name", p[0]);
                    r.put("cmd", p[1]);
                    r.put("code", -1);
                    r.put("out", "err: " + e);
                } catch (Exception ignored) {}
            }
            items.put(r);
        }
        return items;
    }

    /** diag 用的内部 exec：允许任意固定命令（调用方是 diag 里的硬编码数组，不经用户输入） */
    private int execRaw(String[] argv, long timeoutMs, JSONObject resp) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(argv);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        final ByteArrayOutputStream bos = new ByteArrayOutputStream();
        Thread reader = new Thread(new Runnable() {
            @Override public void run() {
                byte[] buf = new byte[4096];
                int n;
                try {
                    while ((n = p.getInputStream().read(buf)) > 0) bos.write(buf, 0, n);
                } catch (IOException ignored) {}
            }
        });
        reader.setDaemon(true);
        reader.start();
        boolean done = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
        if (!done) p.destroyForcibly();
        reader.join(1000);
        resp.put("out", bos.toString("UTF-8"));
        return done ? p.exitValue() : -2;
    }
}
