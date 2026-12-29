package com.shellhook.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

data class DiagItem(val name: String, val out: String, val code: Int)

private fun newToken(): String {
    val b = ByteArray(16)
    SecureRandom().nextBytes(b)
    return b.joinToString("") { "%02x".format(it) }
}

private fun startCommandFor(token: String): String =
    "APK=\$(pm path com.shellhook.app | cut -d: -f2); " +
        "nohup app_process -Djava.class.path=\$APK /system/bin com.shellhook.daemon.Main " +
        "--token $token > /data/local/tmp/shellhook.log 2>&1 &"

private fun summarize(items: List<DiagItem>): List<String> {
    val m = items.associate { it.name to it.out }
    val res = mutableListOf<String>()
    val patch = m["security_patch"].orEmpty()
    if (patch.isNotEmpty() && patch < "2024-06-01") {
        res.add("⚠ 安全补丁 $patch < 2024-06-01：CVE-2024-31317（Zygote 注入）仍可能可利用")
    } else {
        res.add("✓ 补丁 $patch：CVE-2024-31317 / CVE-2024-0044 类注入面已封")
    }
    if (m["ro.debuggable"] == "1") {
        res.add("✓ ro.debuggable=1：JVMTI attach 可对任意应用生效")
    } else {
        res.add("· ro.debuggable=${m["ro.debuggable"]} → JVMTI 仅对 debuggable 目标生效（L3b）")
    }
    val caps = m["caps"].orEmpty()
    if (caps.contains("CapEff:\t0000000000000000")) {
        res.add("· shell 进程 CapEff=0 → 无法 setuid 到应用 uid（符合预期）")
    }
    if (m["wrap_readback"].orEmpty().isEmpty()) {
        res.add("· wrap.* 属性 shell 不可写（符合预期）")
    }
    res.add("· 无障碍通道：shell 可写 secure settings，UI 层可走（L3a）")
    return res
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShellHookApp() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("sh", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    var token by remember { mutableStateOf(prefs.getString("token", null) ?: newToken()) }
    LaunchedEffect(token) {
        prefs.edit().putString("token", token).apply()
        Rpc.setToken(token)
    }

    var tab by remember { mutableStateOf(0) }
    var connected by remember { mutableStateOf(false) }
    var diagItems by remember { mutableStateOf(emptyList<DiagItem>()) }
    var diagBusy by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf(emptyList<String>()) }
    var logs by remember { mutableStateOf(listOf("[init] ShellHook 0.2.0 · shell-only hook toolkit")) }
    var cmd by remember { mutableStateOf("") }
    var hookOut by remember { mutableStateOf("") }
    var pkg by remember { mutableStateOf("") }
    var clickText by remember { mutableStateOf("") }

    fun addLog(s: String) {
        logs = (logs + s).takeLast(400)
    }

    suspend fun rpcSh(args: List<String>): JSONObject? =
        withContext(Dispatchers.IO) { runCatching { Rpc.call("sh", JSONArray(args)) }.getOrNull() }

    fun doPing() {
        scope.launch {
            connected = withContext(Dispatchers.IO) {
                runCatching { Rpc.call("ping", null).optBoolean("ok", false) }.getOrDefault(false)
            }
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            doPing()
            delay(5000)
        }
    }

    fun doExec(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        addLog("$ $t")
        scope.launch {
            val args = t.split(Regex("\\s+"))
            val r = withContext(Dispatchers.IO) { runCatching { Rpc.call("sh", JSONArray(args)) }.getOrNull() }
            if (r == null) {
                addLog("  (daemon 未连接)")
                return@launch
            }
            val out = r.optString("out", "").trim()
            if (out.isNotEmpty()) addLog("  " + out.replace("\n", "\n  "))
        }
    }

    fun doDiag() {
        if (diagBusy) return
        scope.launch {
            diagBusy = true
            val r = withContext(Dispatchers.IO) { runCatching { Rpc.call("diag", null) }.getOrNull() }
            diagBusy = false
            if (r == null) {
                addLog("diag 失败：daemon 未连接")
                return@launch
            }
            val arr = r.optJSONArray("items")
            val list = mutableListOf<DiagItem>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(DiagItem(o.optString("name"), o.optString("out", "").trim(), o.optInt("code", 0)))
                }
            }
            diagItems = list
            summary = summarize(list)
            addLog("diag: ${list.size} 项完成")
        }
    }

    fun copyStart() {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("shellhook-start", startCommandFor(token)))
        addLog("已复制启动命令到剪贴板")
    }

    fun enableAccessibility() {
        scope.launch {
            val comp = "com.shellhook.app/com.shellhook.app.HookAccessibilityService"
            val g = rpcSh(listOf("settings", "get", "secure", "enabled_accessibility_services"))
            var cur = g?.optString("out", "")?.trim().orEmpty()
            if (cur == "null") cur = ""
            val next = when {
                cur.isEmpty() -> comp
                cur.contains(comp) -> cur
                else -> "$cur:$comp"
            }
            rpcSh(listOf("settings", "put", "secure", "enabled_accessibility_services", next))
            rpcSh(listOf("settings", "put", "secure", "accessibility_enabled", "1"))
            hookOut = "已写入 enabled_accessibility_services = $next\n（若未生效，去系统 设置→无障碍 手动开一次「ShellHook 无障碍观测面」）"
            addLog("无障碍已写入")
        }
    }

    fun doDump() {
        hookOut = HookAccessibilityService.dumpTree()
    }

    fun doClick() {
        hookOut = if (clickText.isBlank()) "先在输入框填要点击的文本" else HookAccessibilityService.clickByText(clickText)
    }

    fun doAttach() {
        val p = pkg.trim()
        if (p.isEmpty()) {
            hookOut = "先输入 debuggable 目标包名"
            return
        }
        scope.launch {
            hookOut = "extracting agent.so …"
            val ex = withContext(Dispatchers.IO) { runCatching { Rpc.call("extract", null) }.getOrNull() }
            if (ex == null || !ex.optBoolean("ok", false)) {
                hookOut = "extract 失败: ${ex?.optString("out")}"
                return@launch
            }
            val so = ex.optString("out", "").trim()
            val at = withContext(Dispatchers.IO) {
                runCatching { Rpc.call("sh", JSONArray(listOf("am", "attach-agent", p, so))) }.getOrNull()
            }
            val attachOut = at?.optString("out", "")?.trim().orEmpty()
            var out = "so: $so\nattach: $attachOut\n(日志: logcat -d -s ShellHookAgent)"
            val lg = withContext(Dispatchers.IO) {
                runCatching { Rpc.call("sh", JSONArray(listOf("logcat", "-d", "-s", "ShellHookAgent"))) }.getOrNull()
            }
            val lout = lg?.optString("out", "")?.trim().orEmpty()
            if (lout.isNotEmpty()) out = out + "\n\n" + lout
            hookOut = out
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("ShellHook", fontWeight = FontWeight.Bold)
                        Text("v0.2.0 · shell(uid 2000) only", fontSize = 11.sp)
                    }
                },
                actions = { StatusPill(connected) }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 },
                    icon = { Icon(Icons.Filled.Home, null) }, label = { Text("概览") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 },
                    icon = { Icon(Icons.Filled.Info, null) }, label = { Text("诊断") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 },
                    icon = { Icon(Icons.Filled.Build, null) }, label = { Text("Hook") })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 },
                    icon = { Icon(Icons.Filled.List, null) }, label = { Text("终端") })
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> OverviewTab(
                    token = token,
                    connected = connected,
                    summary = summary,
                    onCopy = { copyStart() },
                    onPing = { doPing() },
                    onDiag = { doDiag() },
                    onResetToken = { token = newToken() }
                )
                1 -> DiagTab(list = diagItems, busy = diagBusy, onDiag = { doDiag() })
                2 -> HookTab(
                    hookOut = hookOut,
                    clickText = clickText, onClickText = { clickText = it },
                    pkg = pkg, onPkg = { pkg = it },
                    onEnableAcc = { enableAccessibility() },
                    onDump = { doDump() },
                    onClick = { doClick() },
                    onAttach = { doAttach() }
                )
                else -> ConsoleTab(
                    cmd = cmd, onCmd = { cmd = it },
                    logs = logs, onRun = { doExec(it) }
                )
            }
        }
    }
}

@Composable
private fun StatusPill(connected: Boolean) {
    val c = if (connected) Color(0xFF16A34A) else Color(0xFF9CA3AF)
    Surface(
        color = c.copy(alpha = 0.15f),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.padding(end = 12.dp)
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(8.dp).background(c, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(if (connected) "已连接" else "未连接", fontSize = 11.sp, color = c)
        }
    }
}

@Composable
private fun OverviewTab(
    token: String,
    connected: Boolean,
    summary: List<String>,
    onCopy: () -> Unit,
    onPing: () -> Unit,
    onDiag: () -> Unit,
    onResetToken: () -> Unit
) {
    val startCmd = startCommandFor(token)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (connected) "Shell Daemon 已连接" else "Shell Daemon 未连接",
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "127.0.0.1:39271 · uid 2000 (shell) · token ${token.take(8)}…",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("① 启动 shell 守护进程", fontWeight = FontWeight.SemiBold)
                Text(startCmd, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onCopy) { Text("复制启动命令") }
                    FilledTonalButton(onClick = onPing) { Text("测试连接") }
                }
            }
        }

        if (summary.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("能力结论", fontWeight = FontWeight.SemiBold)
                    summary.forEach { line ->
                        Text(line, fontSize = 12.sp)
                    }
                }
            }
        } else {
            Text(
                "② 在 adb / Shizuku shell 里执行上面的命令 → 点「测试连接」→ 去「诊断」页运行 L1 诊断，这里会出现本机能力结论。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onDiag) { Text("运行诊断") }
            OutlinedButton(onClick = onResetToken) { Text("重置 token") }
        }
    }
}

@Composable
private fun DiagTab(list: List<DiagItem>, busy: Boolean, onDiag: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Button(onClick = onDiag, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(if (busy) "诊断中…" else "运行 L1 诊断（shell uid 内实测）")
        }
        Spacer(Modifier.height(12.dp))
        if (list.isEmpty()) {
            Text(
                "还没有诊断结果。点上面的按钮，它会通过 daemon 以 shell 身份实测本机能力矩阵（cap / ro.debuggable / wrap / hidden_api / 补丁日期…）。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list) { item -> DiagRow(item) }
            }
        }
    }
}

@Composable
private fun DiagRow(item: DiagItem) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.name, fontWeight = FontWeight.Medium, fontSize = 13.sp)
            Text(
                item.out.ifEmpty { "(空)" },
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun HookTab(
    hookOut: String,
    clickText: String,
    onClickText: (String) -> Unit,
    pkg: String,
    onPkg: (String) -> Unit,
    onEnableAcc: () -> Unit,
    onDump: () -> Unit,
    onClick: () -> Unit,
    onAttach: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("L3a · 无障碍观测面（任意 app 生效）", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onEnableAcc) { Text("启用无障碍") }
                    FilledTonalButton(onClick = onDump) { Text("Dump 节点树") }
                }
                OutlinedTextField(
                    value = clickText,
                    onValueChange = onClickText,
                    label = { Text("要点击的文本") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedButton(onClick = onClick) { Text("按文本点击") }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("L3b · JVMTI attach（仅 debuggable 目标）", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = pkg,
                    onValueChange = onPkg,
                    label = { Text("目标包名，如 com.example.debugapp") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Button(onClick = onAttach) { Text("提取 agent.so 并 attach") }
            }
        }

        if (hookOut.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Text(
                    hookOut,
                    modifier = Modifier.padding(12.dp),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun ConsoleTab(
    cmd: String,
    onCmd: (String) -> Unit,
    logs: List<String>,
    onRun: (String) -> Unit
) {
    val ls = rememberLazyListState()
    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) ls.animateScrollToItem(logs.size - 1)
    }
    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = cmd,
                onValueChange = onCmd,
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("白名单命令") }
            )
            Button(onClick = { onRun(cmd) }) { Text("执行") }
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                "settings get global adb_enabled",
                "pm list packages -3",
                "cmd overlay list",
                "getprop ro.build.type"
            ).forEach { p ->
                AssistChip(
                    onClick = { onCmd(p); onRun(p) },
                    label = { Text(p, fontSize = 11.sp) }
                )
            }
        }
        HorizontalDivider()
        LazyColumn(
            state = ls,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(logs) { line ->
                Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
    }
}
