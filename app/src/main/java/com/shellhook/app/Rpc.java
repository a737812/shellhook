package com.shellhook.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * 与 shell daemon（127.0.0.1:39271）的 line-JSON RPC 客户端。
 * 在普通应用进程里运行，凭 INTERNET 权限访问 loopback，不需 root/特殊权限。
 */
public class Rpc {

    public static final int PORT = 39271;
    private static volatile String sToken = "";

    public static void setToken(String t) {
        sToken = (t == null) ? "" : t;
    }

    public static JSONObject call(String cmd, JSONArray args) throws IOException {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress("127.0.0.1", PORT), 1500);
            s.setSoTimeout(60000);

            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            BufferedWriter out = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8));

            out.write("AUTH " + sToken + "\n");
            out.flush();
            String ack = in.readLine();
            if (!"OK".equals(ack)) {
                throw new IOException("auth rejected: " + ack);
            }

            JSONObject req = new JSONObject();
            req.put("cmd", cmd);
            if (args != null) req.put("args", args);
            out.write(req.toString());
            out.newLine();
            out.flush();

            String resp = in.readLine();
            if (resp == null) throw new IOException("connection closed by daemon");
            return new JSONObject(resp);
        } catch (org.json.JSONException e) {
            throw new IOException("json error: " + e.getMessage());
        } finally {
            try { s.close(); } catch (IOException ignored) {}
        }
    }
}
