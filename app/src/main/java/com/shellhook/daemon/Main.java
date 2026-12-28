package com.shellhook.daemon;

/**
 * ShellHook Shell Daemon
 *
 * 由 adb / Shizuku 以 shell(uid 2000) 身份启动：
 *   app_process -Djava.class.path=<apk> /system/bin com.shellhook.daemon.Main --token <tok>
 *
 * 提供 127.0.0.1:39271 的 line-JSON RPC：
 *   AUTH <token>
 *   {"cmd":"ping"} / {"cmd":"diag"} / {"cmd":"sh","args":["settings","get","global","adb_enabled"]}
 */
public class Main {

    public static final int DEFAULT_PORT = 39271;

    public static void main(String[] args) {
        int port = DEFAULT_PORT;
        String token = null;
        for (int i = 0; i < args.length; i++) {
            if ("--port".equals(args[i]) && i + 1 < args.length) {
                try { port = Integer.parseInt(args[++i]); } catch (NumberFormatException ignored) {}
            } else if ("--token".equals(args[i]) && i + 1 < args.length) {
                token = args[++i];
            }
        }
        if (token == null || token.isEmpty()) {
            token = Long.toHexString(System.nanoTime() ^ (System.currentTimeMillis() * 31L));
        }

        System.out.println("== ShellHook daemon ==");
        System.out.println("uid     : " + android.os.Process.myUid());
        System.out.println("port    : " + port);
        System.out.println("token   : (passed in)" );
        System.out.flush();

        try {
            new RpcServer(port, token).serve();
        } catch (Throwable t) {
            t.printStackTrace();
            System.exit(1);
        }
    }
}
