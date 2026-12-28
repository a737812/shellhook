# ShellHook — 无 root / 不改 APK，仅 shell(uid 2000) 权限的 Hook 工具箱

## 0. 这东西到底是什么

一个可安装的 APK + 一个由 shell 启动的 Java 守护进程 + 一个可选 JVMTI agent。
**不承诺「注入任意 app 进程」**（那需要 root / 改 APK / 漏洞，已论证在 2026 年补丁设备上不成立）；
承诺把 shell 权限能触及的 hook 面**全部做成可用的工具**，并把「本机到底还能走哪条路」**实测出来**。

## 1. 四层架构

```
┌ L1 诊断仪 Diagnose ───────────────────────────────────────────┐
│ 一键实测本机 shell 能力矩阵：CapEff/CapBnd、ro.build.type、   │
│ ro.debuggable、persist.debug.dalvik.vm.jdwp.enabled、         │
│ wrap.<pkg> setprop 是否被拒、hidden_api_blacklist_exemptions   │
│ 换行是否被 sanitize、am attach-agent 是否可用、getenforce     │
│ → 输出「本机可走哪条路」的结论表                               │
└───────────────────────────────────────────────────────────────┘
┌ L2 Shell Daemon (app_process, uid 2000) ─────────────────────┐
│ adb/Shizuku 一条命令启动；监听 127.0.0.1:39271 + token 鉴权   │
│ 白名单 RPC：sh / settings / pm grant / pm disable-user /      │
│ appops / cmd overlay / device_config / attach-agent           │
│ → 系统服务层「代理 hook」                                      │
└───────────────────────────────────────────────────────────────┘
┌ L3a 无障碍观测面 AccessibilityService ───────────────────────┐
│ 读当前窗口节点树（JSON）、按 text/viewId 查找、点击、手势      │
│ → UI 层「外挂式 hook」，对任意 app 生效，不改任何 APK          │
└───────────────────────────────────────────────────────────────┘
┌ L3b JVMTI Agent (可选，目标须 debuggable) ───────────────────┐
│ NDK 编译 agent.so；daemon 发起 `am attach-agent <pid> <so>`   │
│ → 不改 APK 的真·进程内 hook（类重定义/插桩的入口）             │
└───────────────────────────────────────────────────────────────┘
```

App ⇄ Daemon 通信：`127.0.0.1:39271`，逐行 JSON。
`{"id":1,"cmd":"sh","args":["settings","get","global","adb_enabled"]}` →
`{"id":1,"ok":true,"out":"1\n"}`。

## 2. 技术选型（目标是 GitHub Actions 一次构建通过）

| 项 | 选择 | 理由 |
|---|---|---|
| 语言 | 纯 Java（无 Kotlin/Compose/第三方依赖） | 依赖最少、编译快、不撑爆 runner |
| minSdk / target / compileSdk | 26 / 34 / 34 | JVMTI 要 26+；Android 16 可装 |
| 构建 | ubuntu-latest + JDK 17 + Gradle 8.7 + AGP 8.5.2（runner 预装 Android SDK） | 沙盒无 SDK、磁盘仅 2G，全部交给 CI |
| Daemon 打包 | 与 App 同一个 dex，`app_process -Djava.class.path=<apk路径> /system/bin com.shellhook.daemon.Main` | 不用单独打 dex，少一个产物 |
| 签名 | debug keystore（CI 自动生成） | v0.1.0 调试版 |
| 交付 | artifact + Release 资产 app-debug.apk | 手机直接下载安装 |

## 3. 目录结构

```
shellhook/
├─ .github/workflows/android.yml     # CI：构建、校验、传 artifact / Release
├─ settings.gradle / build.gradle / gradle.properties
├─ app/
│  ├─ build.gradle
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ java/com/shellhook/app/     # MainActivity、诊断、无障碍服务、RPC 客户端
│     ├─ java/com/shellhook/daemon/  # Main(daemon)、RpcServer
│     ├─ jni/agent.c                 # JVMTI agent（M4）
│     └─ res/xml/accessibility_service_config.xml、res/values/strings.xml
└─ README.md
```

## 4. 里程碑与验收

| 里程碑 | 内容 | 验收标准 |
|---|---|---|
| **M0** | 建仓 + 工程骨架 + workflow | Actions 绿，artifact 里有可解析的 app-debug.apk（aapt2 badging 过） |
| **M1** | L1 诊断仪 | 代码在；APK 打进去；命令清单可在 daemon 模式下实测输出 |
| **M2** | L2 Shell Daemon + RPC | workflow 内 `javap` 校验 Main 类签名；APK 内包含 daemon 类 |
| **M3** | L3a 无障碍服务 | manifest/配置/服务类齐全；节点树 JSON 生成函数在 JVM 跑单测 |
| **M4** | L3b JVMTI agent | CI 用 NDK 编出 arm64-v8a/libshellhook_agent.so 并打进 APK 的 lib/ |
| **M5** | Release v0.1.0 | Release 页面出 APK；README 写清启动命令/边界/自测 |

## 5. 风险与对策

- **BOOTCLASSPATH**：Android 14+ 上 `app_process` 可能因 BOOTCLASSPATH 为空 abort → start.sh 保留 shell 继承值，空时从 `/apex/com.android.art/etc/classpaths/bootclasspath.pb` 兜底。
- **app_process 读 APK 作 classpath**：若某 ROM 不行 → 退化方案：CI 用 d8 单独打 `daemon.dex` 放进 assets，运行时提取到 `/data/local/tmp`。
- **无真机可测**：CI 内做静态校验（aapt2 badging / dexdump 检查类是否存在 / apksigner verify）；真机行为靠 App 内 L1 诊断自证，把每步失败原因回显到界面。
- **SELinux 对 /data/local/tmp 的访问**：App 不走文件，走 127.0.0.1 TCP，绕开该限制。
