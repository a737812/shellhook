# ShellHook

无 root / 不改 APK，仅靠 shell(uid 2000) 权限工作的 Android Hook 工具箱。

- **L1 诊断仪**：一键实测本机 shell 能力矩阵（cap / ro.build.type / wrap / hidden_api / attach-agent …）
- **L2 Shell Daemon**：`app_process` 起的 shell 服务 + 127.0.0.1 RPC + 白名单系统操作
- **L3a 无障碍观测面**：节点树 dump + 按文本点击（对任意 app 生效，不改 APK）
- **L3b JVMTI Agent**：对 debuggable 目标的真·进程内 hook（`am attach-agent`）

> 设计与里程碑见 [PLAN.md](PLAN.md)。

## 构建

推送到 `main` 即触发 GitHub Actions（JDK 17 + Gradle 8.7 + AGP 8.5.2），产物为 `app-debug.apk`（artifact）。

## 状态

- [x] M0 工程骨架 + CI
- [ ] M1 诊断仪
- [ ] M2 Shell Daemon
- [ ] M3 无障碍
- [ ] M4 JVMTI agent
- [ ] M5 Release v0.1.0
