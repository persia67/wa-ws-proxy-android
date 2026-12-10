package io.github.wawsproxy.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.wawsproxy.data.AppSettings
import io.github.wawsproxy.data.SettingsStore
import io.github.wawsproxy.proxy.ProxyLog
import io.github.wawsproxy.proxy.ProxyRuntime
import io.github.wawsproxy.proxy.ProxyStats
import io.github.wawsproxy.proxy.ProxyStatus
import io.github.wawsproxy.proxy.TunnelClient
import io.github.wawsproxy.proxy.formatBytes
import io.github.wawsproxy.service.ProxyService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    val ctx = LocalContext.current
    val store = remember { SettingsStore(ctx) }
    var settings by remember { mutableStateOf(store.load()) }
    val status by ProxyRuntime.status.collectAsStateWithLifecycle()
    val statusMsg by ProxyRuntime.message.collectAsStateWithLifecycle()
    val logs by ProxyLog.lines.collectAsStateWithLifecycle()
    var stats by remember { mutableStateOf(ProxyStats.snapshot()) }
    val scope = rememberCoroutineScope()
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            stats = ProxyStats.snapshot()
            delay(1000)
        }
    }

    val update: (AppSettings) -> Unit = {
        settings = it
        store.save(it)
    }
    val running = status == ProxyStatus.RUNNING || status == ProxyStatus.STARTING

    Scaffold(
        topBar = { TopAppBar(title = { Text("پروکسی واتساپ (WebSocket)") }) }
    ) { pad ->
        Column(
            modifier = Modifier
                .padding(pad)
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ---------- Status ----------
            Section("وضعیت") {
                val (label, color) = when (status) {
                    ProxyStatus.RUNNING -> "فعال" to Color(0xFF2E7D32)
                    ProxyStatus.STARTING -> "در حال راه‌اندازی…" to Color(0xFFF9A825)
                    ProxyStatus.ERROR -> "خطا" to Color(0xFFC62828)
                    ProxyStatus.STOPPED -> "متوقف" to MaterialTheme.colorScheme.outline
                }
                Text(label, color = color, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                if (statusMsg.isNotBlank()) Text(statusMsg, style = MaterialTheme.typography.bodySmall)
                Text(
                    "اتصال فعال: ${stats.active}   کل: ${stats.total}   ناموفق: ${stats.failed}\n" +
                        "ارسال: ${formatBytes(stats.bytesUp)}   دریافت: ${formatBytes(stats.bytesDown)}",
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(
                    onClick = {
                        if (running) {
                            ProxyService.stop(ctx)
                        } else if (!settings.isConfigured()) {
                            Toast.makeText(ctx, "ابتدا آدرس رله را در تنظیمات وارد کنید", Toast.LENGTH_LONG).show()
                        } else {
                            store.save(settings)
                            ProxyService.start(ctx)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = if (running) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    else ButtonDefaults.buttonColors()
                ) {
                    Icon(if (running) Icons.Filled.Stop else Icons.Filled.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (running) "توقف پروکسی" else "شروع پروکسی")
                }
            }

            // ---------- WhatsApp setup ----------
            WhatsAppSetupSection(settings)

            // ---------- Relay settings ----------
            Section("تنظیمات رله") {
                LtrField("آدرس رله (Worker)", settings.relayUrl, "https://name.user.workers.dev") {
                    update(settings.copy(relayUrl = it))
                }
                LtrField("توکن (TOKEN)", settings.token, "همان مقدار TOKEN در Worker", secret = true) {
                    update(settings.copy(token = it))
                }
                LtrField("IP تمیز کلودفلر (اختیاری)", settings.cleanIp, "مثلاً 104.16.1.1، چند مورد با کاما") {
                    update(settings.copy(cleanIp = it))
                }
                SwitchRow("DNS امن (DoH از 1.1.1.1)", settings.useDoh) { update(settings.copy(useDoh = it)) }
                SwitchRow("ارسال هدر PROXY به سرور چت (مثل پروکسی رسمی)", settings.sendProxyHeader) {
                    update(settings.copy(sendProxyHeader = it))
                }
                OutlinedButton(
                    onClick = {
                        if (!settings.isConfigured()) {
                            testResult = "آدرس رله وارد نشده است."
                            return@OutlinedButton
                        }
                        testing = true
                        testResult = null
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                try {
                                    TunnelClient(settings).healthCheck()
                                } catch (e: Exception) {
                                    "اتصال به رله ناموفق: ${e.message ?: e.javaClass.simpleName}"
                                }
                            }
                            testResult = r
                            testing = false
                        }
                    },
                    enabled = !testing,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (testing) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text("تست اتصال رله و سرورهای واتساپ")
                }
                testResult?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }

            // ---------- Local ports ----------
            Section("پورت‌های محلی") {
                Text(
                    "تغییرات پس از توقف و شروع دوباره اعمال می‌شود. پورت ۰ یعنی غیرفعال.",
                    style = MaterialTheme.typography.bodySmall
                )
                PortField("پورت چت با TLS (پیشنهادی برای اندروید)", settings.chatTlsPort) {
                    update(settings.copy(chatTlsPort = it))
                }
                PortField("پورت چت بدون TLS", settings.chatPort) { update(settings.copy(chatPort = it)) }
                PortField("پورت مدیا", settings.mediaPort) { update(settings.copy(mediaPort = it)) }
                SwitchRow("اشتراک در شبکه محلی (وای‌فای/هات‌اسپات)", settings.allowLan) {
                    update(settings.copy(allowLan = it))
                }
            }

            BatterySection()

            // ---------- Logs ----------
            Section("گزارش‌ها") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${logs.size} خط", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { ProxyLog.clear() }) { Text("پاک کردن") }
                }
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        if (logs.isEmpty()) "—" else logs.takeLast(60).reversed().joinToString("\n"),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            Spacer(Modifier.size(24.dp))
        }
    }
}

@Composable
private fun WhatsAppSetupSection(settings: AppSettings) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val host = if (settings.allowLan) (lanIpv4() ?: "127.0.0.1") else "127.0.0.1"
    Section("تنظیم در واتساپ") {
        Text(
            "در واتساپ: تنظیمات ← فضای ذخیره‌سازی و داده‌ها ← پروکسی ← تنظیم پروکسی، این مقادیر را وارد کنید:",
            style = MaterialTheme.typography.bodyMedium
        )
        CopyRow("آدرس پروکسی", host) { clipboard.setText(AnnotatedString(host)) }
        if (settings.chatTlsPort > 0) {
            CopyRow("پورت چت (با TLS)", settings.chatTlsPort.toString()) {
                clipboard.setText(AnnotatedString(settings.chatTlsPort.toString()))
            }
        }
        if (settings.chatPort > 0) {
            CopyRow("یا پورت چت (بدون TLS)", settings.chatPort.toString()) {
                clipboard.setText(AnnotatedString(settings.chatPort.toString()))
            }
        }
        if (settings.mediaPort > 0) {
            CopyRow("پورت مدیا", settings.mediaPort.toString()) {
                clipboard.setText(AnnotatedString(settings.mediaPort.toString()))
            }
        }
        if (settings.allowLan) {
            Text(
                "دستگاه‌های دیگر متصل به همین شبکه می‌توانند با آدرس $host از این پروکسی استفاده کنند.",
                style = MaterialTheme.typography.bodySmall
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val port = if (settings.chatTlsPort > 0) settings.chatTlsPort else settings.chatPort
                val tls = if (settings.chatTlsPort > 0) 1 else 0
                val uri = Uri.parse(
                    "https://wa.me/proxy?host=$host&chatPort=$port&mediaPort=${settings.mediaPort}&chatTLS=$tls"
                )
                openUri(ctx, uri)
            }, modifier = Modifier.weight(1f)) { Text("لینک پروکسی واتساپ") }
            OutlinedButton(onClick = {
                val i = ctx.packageManager.getLaunchIntentForPackage("com.whatsapp")
                    ?: ctx.packageManager.getLaunchIntentForPackage("com.whatsapp.w4b")
                if (i != null) ctx.startActivity(i)
                else Toast.makeText(ctx, "واتساپ نصب نیست", Toast.LENGTH_SHORT).show()
            }, modifier = Modifier.weight(1f)) { Text("باز کردن واتساپ") }
        }
    }
}

@Composable
private fun BatterySection() {
    val ctx = LocalContext.current
    val pm = ctx.getSystemService(PowerManager::class.java)
    var ignoring by remember { mutableStateOf(pm.isIgnoringBatteryOptimizations(ctx.packageName)) }
    if (ignoring) return
    Section("بهینه‌سازی باتری") {
        Text(
            "برای اینکه اندروید پروکسی را هنگام خاموش بودن صفحه متوقف نکند، محدودیت باتری را برای این برنامه بردارید.",
            style = MaterialTheme.typography.bodySmall
        )
        OutlinedButton(onClick = {
            val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
            try {
                ctx.startActivity(i)
            } catch (e: ActivityNotFoundException) {
                ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
            ignoring = pm.isIgnoringBatteryOptimizations(ctx.packageName)
        }, modifier = Modifier.fillMaxWidth()) { Text("برداشتن محدودیت باتری") }
    }
}

// ---------------- small building blocks ----------------

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            HorizontalDivider()
            content()
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun CopyRow(label: String, value: String, onCopy: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        IconButton(onClick = onCopy) { Icon(Icons.Filled.ContentCopy, contentDescription = "کپی") }
    }
}

@Composable
private fun LtrField(
    label: String,
    value: String,
    placeholder: String,
    secret: Boolean = false,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.trim()) },
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun PortField(label: String, value: Int, onValue: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { s ->
            val digits = s.filter { it.isDigit() }.take(5)
            text = digits
            val n = digits.toIntOrNull()
            if (n != null && (n == 0 || n in 1024..65535)) onValue(n)
        },
        label = { Text(label) },
        supportingText = { Text("۰ یا بین ۱۰۲۴ تا ۶۵۵۳۵") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth()
    )
}

private fun openUri(ctx: Context, uri: Uri) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(ctx, "برنامه‌ای برای باز کردن لینک پیدا نشد", Toast.LENGTH_SHORT).show()
    }
}

private fun lanIpv4(): String? = try {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
        ?.hostAddress
} catch (e: Exception) {
    null
}
