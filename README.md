# ShellHook

无 root / 不改 APK，仅靠 shell(uid 2000) 权限工作的 Android Hook 工具箱。

**一个 APK 里的四层东西：**

| 层 | 是什么 | 靠什么权限 |
|---|---|---|
| **L1 诊断仪** | 一键实测本机 shell 能力矩阵：`CapEff/CapBnd`、`ro.build.type`、`ro.debuggable`、`persist.debug.dalvik.vm.jdwp.enabled`、`wrap.*` setprop 是否真被拒、`hidden_api_blacklist_exemptions`、`getenforce`、安全补丁日期…并给出「本机还能走哪条路」的结论 | shell(2000) |
| **L2 Shell Daemon** | `app_process` 起的 shell 守护进程（uid 2000），监听 `127.0.0.1:39271` + token 鉴权；白名单 RPC 代理执行 `settings / pm / am / appops / cmd overlay / device_config` 等 → 系统服务层「代理 hook」 | shell(2000) |
| **L3a 无障碍观测面** | `AccessibilityService`：dump 当前窗口节点树（class/viewId/text/bounds）、按文本点击 → 对**任意 app** 生效的 UI 层「外挂式 hook」，不改任何 APK | shell 写 secure settings 开关 + 系统无障碍 |
| **L3b JVMTI Agent** | NDK 编的 `libshellhook_agent.so`（arm64-v8a），daemon `am attach-agent` 注入 **debuggable** 目标 → 不改 APK 的真·进程内 hook 演示（attach 时 Log + Toast） | shell + 目标 debuggable |

> 能力边界与设计取舍见 [PLAN.md](PLAN.md)；为什么「仅 shell 注入任意 app」不成立，见 `research/shell_only_hook_2026.md`（同作者的调研报告）。

## 快速开始

1. 安装 APK（Release / Actions artifact）。
2. 打开 App → 点 **「1. 复制启动命令」**。
3. 在 adb shell 或 Shizuku 终端里粘贴执行（起 shell 身份的 daemon）：
   ```sh
   APK=$(pm path com.shellhook.app | cut -d: -f2); \
   nohup app_process -Djava.class.path=$APK /system/bin com.shellhook.daemon.Main \
     --token <你的 token> > /data/local/tmp/shellhook.log 2>&1 &
   ```
   日志：`adb shell cat /data/local/tmp/shellhook.log`
4. 回到 App → **「2. 测试连接」** → **「3. 运行诊断」**（L1 能力矩阵）。
5. **「4. 执行上方命令」**：直接通过 daemon 以 shell 身份执行白名单命令，如
   `settings get global adb_enabled`、`cmd overlay list`、`pm list packages -3`。
6. **L3a**：点「5. 启用无障碍」→ 切到目标 app → 点「6. Dump 当前界面节点树」；
   在上方输入框填文本后点「7. 按上方输入文本点击」。
7. **L3b**：装一个 debuggable 的 app（Android Studio 的 debug 包），在上方输入框填它的包名 →
   点「8. JVMTI attach」→ 看 logcat：`adb shell logcat -d -s ShellHookAgent`。

## RPC 协议（127.0.0.1:39271）

```
C -> AUTH <token>\n                     S -> OK\n | ERR\n
C -> {"id":1,"cmd":"ping"}\n            S -> {"id":1,"ok":true,"out":"pong uid=2000"}\n
C -> {"id":2,"cmd":"diag"}\n            S -> {"id":2,"ok":true,"items":[{"name":"caps","cmd":"...","out":"..."}]}\n
C -> {"id":3,"cmd":"sh","args":["settings","get","global","adb_enabled"]}\n
C -> {"id":4,"cmd":"extract"}\n         S -> {"ok":true,"out":"/data/local/tmp/shellhook_agent.so"}
```

- `sh` 只允许：`pm am settings cmd appops dumpsys getprop id getenforce uname logcat wm input`；
  参数逐项校验（拒绝换行 / `;` / `|` / `$` / 反引号），不经过 `sh -c`，所以不存在命令注入。

## 目录

```
app/src/main/java/com/shellhook/daemon/   Main（daemon 入口）、RpcServer（白名单 RPC + L1 诊断 + agent 提取）
app/src/main/java/com/shellhook/app/      MainActivity、Rpc（客户端）、HookAccessibilityService（L3a）
app/src/main/jni/agent.c                  L3b JVMTI agent
.github/workflows/android.yml             CI：NDK 编译 agent.so → gradle assembleDebug → aapt2 校验 → artifact
```

## 构建

push 到 `main` 即跑 GitHub Actions（JDK 17 + Gradle 8.7 + AGP 8.5.2 + runner 预装 NDK），产物：
- workflow artifact `shellhook-debug-apk`
- Release 资产 `app-debug.apk`

## 状态

- [x] M0 工程骨架 + CI
- [x] M1 诊断仪
- [x] M2 Shell Daemon
- [x] M3 无障碍观测面
- [x] M4 JVMTI agent
- [x] M5 Release v0.1.0

## v0.2.0（大版本）

- **UI 重做**：Jetpack Compose + **Material 3**（动态取色 dynamicColor，Android 12+）；
  底部 NavigationBar 4 个 tab：**概览 / 诊断 / Hook / 终端**
  - 概览：daemon 连接徽章（5s 心跳轮询）、启动命令卡、能力结论卡
  - 诊断：L1 能力矩阵卡片列表 + 结论生成
  - Hook：L3a 无障碍（启用 / Dump 节点树 / 按文本点击）+ L3b JVMTI（包名 → 提取 agent.so → attach → 自动拉 logcat）
  - 终端：白名单命令输入 + 预设 chip（点击直接执行）+ 自动滚底的等宽日志
- **L3b 升级**：agent 里加入 JVMTI `MethodEntry` 事件 hook（采样 8 条方法进入事件后自动关闭）——
  从「能 attach」升级为真的挂到了 ART 的方法调用路径上。
- **L2 升级**：白名单加入 `device_config`。
- 版本：`versionCode 2` / `versionName 0.2.0`。打 tag `v0.2.0` 自动由 Actions 创建 Release 并上传 APK。
