package dev.notifsync.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import dev.notifsync.ble.BleSyncService
import dev.notifsync.capture.NotificationCaptureService
import dev.notifsync.proto.Msg
import dev.notifsync.proto.MsgType
import dev.notifsync.sync.PeerStatus
import dev.notifsync.sync.SyncEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    /** onResume'da artar; izin durumlarının yeniden okunmasını tetikler. */
    private val resumeTick = mutableIntStateOf(0)

    private val requestPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        BleSyncService.start(this)
        resumeTick.intValue++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SyncEngine.init(this)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Screen(resumeTick.intValue)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        BleSyncService.start(this)
        resumeTick.intValue++
    }

    private fun runtimePerms(): Array<String> =
        BleSyncService.blePermissions() +
            if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()

    private fun listenerEnabled(): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)

    private fun batteryExempt(): Boolean =
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    private fun runtimeGranted(): Boolean = runtimePerms().all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("BatteryLife")
    private fun askBattery() {
        startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        )
    }

    private fun openListenerSettings() {
        val intent = if (Build.VERSION.SDK_INT >= 30) {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                ComponentName(this, NotificationCaptureService::class.java).flattenToString(),
            )
        } else {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }
        runCatching { startActivity(intent) }.onFailure {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }

    private fun openAppDetails() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun sendTest() {
        SyncEngine.publishLocal(
            Msg(
                type = MsgType.NOTIF, id = Msg.newId(), src = SyncEngine.deviceId,
                srcName = SyncEngine.prefs.deviceName, key = "notifsync-test-${System.currentTimeMillis()}",
                pkg = packageName, appName = "NotifSync", title = "Test bildirimi",
                text = "${SyncEngine.prefs.deviceName} cihazından gönderildi.", ts = System.currentTimeMillis(),
            )
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Screen(tick: Int) {
        val peers by SyncEngine.status.collectAsState()
        val listener = remember(tick) { listenerEnabled() }
        val runtime = remember(tick) { runtimeGranted() }
        val battery = remember(tick) { batteryExempt() }
        val isHuawei = remember { Build.MANUFACTURER.lowercase() in setOf("huawei", "honor") }

        Scaffold(topBar = { TopAppBar(title = { Text("NotifSync") }) }) { pad ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Section("Kurulum") {
                        PermRow("Bildirim erişimi", listener) { openListenerSettings() }
                        PermRow("Bluetooth ve bildirim izinleri", runtime) { requestPerms.launch(runtimePerms()) }
                        PermRow("Pil optimizasyonundan muaf", battery) { askBattery() }
                        if (isHuawei) {
                            Text(
                                "HarmonyOS/Huawei: Ayarlar › Pil › Uygulama başlatma › NotifSync için " +
                                    "\"Otomatik yönet\"i kapatın ve üç seçeneği de açın.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            TextButton(onClick = { openAppDetails() }) { Text("Uygulama ayarlarını aç") }
                        }
                    }
                }
                item { DeviceSection() }
                item { PeersSection(peers) }
                item {
                    Button(onClick = { sendTest() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Test bildirimi gönder")
                    }
                }
                item { AppFilterSection() }
                item { Spacer(Modifier.padding(16.dp)) }
            }
        }
    }

    @Composable
    private fun Section(title: String, content: @Composable () -> Unit) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                content()
            }
        }
    }

    @Composable
    private fun PermRow(label: String, ok: Boolean, onFix: () -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text((if (ok) "✓ " else "✗ ") + label, Modifier.weight(1f))
            if (!ok) TextButton(onClick = onFix) { Text("Ver") }
        }
    }

    @Composable
    private fun DeviceSection() {
        var name by remember { mutableStateOf(SyncEngine.prefs.deviceName) }
        var dismiss by remember { mutableStateOf(SyncEngine.prefs.syncDismiss) }
        Section("Bu cihaz") {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it; SyncEngine.prefs.deviceName = it },
                label = { Text("Cihaz adı (diğer cihazlarda görünür)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Silme senkronu")
                    Text(
                        "Bir cihazda kapatılan bildirim diğerlerinden de kalkar. Tüm Android cihazlarda açın.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = dismiss, onCheckedChange = { dismiss = it; SyncEngine.prefs.syncDismiss = it })
            }
            Text("Kimlik: ${SyncEngine.deviceId}", style = MaterialTheme.typography.bodySmall)
        }
    }

    @Composable
    private fun PeersSection(peers: List<PeerStatus>) {
        Section("Cihazlar") {
            if (peers.isEmpty()) {
                Text(
                    "Henüz eşleşen cihaz yok. Diğer cihazda da uygulamayı açın; ilk bağlantıda eşleştirme isteğini onaylayın.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            peers.forEachIndexed { i, p ->
                if (i > 0) HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${p.peer.name} (${if (p.peer.platform == "ios") "iPhone" else "Android"})")
                        Text(
                            (if (p.connected) "Bağlı" else "Bağlı değil") +
                                if (p.pending > 0) " · ${p.pending} bekleyen" else "",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    TextButton(onClick = { SyncEngine.forgetPeer(p.peer.id) }) { Text("Unut") }
                }
            }
        }
    }

    private data class AppEntry(val pkg: String, val label: String)

    @Composable
    private fun AppFilterSection() {
        var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
        var excluded by remember { mutableStateOf(SyncEngine.prefs.excludedPackages) }
        var expanded by remember { mutableStateOf(false) }
        LaunchedEffect(expanded) {
            if (expanded && apps == null) apps = withContext(Dispatchers.IO) { loadApps(this@MainActivity) }
        }
        Section("Uygulama filtresi") {
            Text(
                "İşareti kaldırılan uygulamaların bildirimleri diğer cihazlara gönderilmez.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Gizle" else "Uygulamaları göster (${excluded.size} hariç)")
            }
            if (expanded) {
                val list = apps
                if (list == null) Text("Yükleniyor…")
                else list.forEach { app ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = app.pkg !in excluded,
                            onCheckedChange = { on ->
                                excluded = if (on) excluded - app.pkg else excluded + app.pkg
                                SyncEngine.prefs.excludedPackages = excluded
                            },
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(app.label)
                    }
                }
            }
        }
    }

    private fun loadApps(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { AppEntry(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.pkg != context.packageName }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
    }
}
