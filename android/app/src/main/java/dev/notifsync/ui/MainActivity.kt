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
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.notifsync.L10n
import dev.notifsync.Strings
import dev.notifsync.ble.BleSyncService
import dev.notifsync.call.CallRelay
import dev.notifsync.sms.SmsSender
import dev.notifsync.wifi.WifiShare
import dev.notifsync.capture.NotificationCaptureService
import dev.notifsync.proto.Msg
import dev.notifsync.proto.MsgType
import dev.notifsync.sync.PeerStatus
import dev.notifsync.sync.SyncEngine
import dev.notifsync.update.Release
import dev.notifsync.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    /** onResume'da artar; izin durumlarının yeniden okunmasını tetikler. */
    private val resumeTick = mutableIntStateOf(0)
    private val language = mutableStateOf("tr")
    private val onboarded = mutableStateOf(false)

    private val requestPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        BleSyncService.start(this)
        resumeTick.intValue++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SyncEngine.init(this)
        language.value = SyncEngine.prefs.language
        onboarded.value = SyncEngine.prefs.onboarded
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                val s = L10n.of(language.value)
                if (onboarded.value) MainScreen(s, resumeTick.intValue)
                else Onboarding(s, resumeTick.intValue)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        BleSyncService.start(this)
        resumeTick.intValue++
    }

    private fun setLanguage(lang: String) {
        SyncEngine.setLanguage(lang)
        language.value = lang
    }

    // ---- İzinler ----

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
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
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

    private fun openUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    private fun versionName(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"

    private fun sendTest(s: Strings) {
        val name = SyncEngine.prefs.deviceName
        SyncEngine.publishLocal(
            Msg(
                type = MsgType.NOTIF, id = Msg.newId(), src = SyncEngine.deviceId,
                srcName = name, key = "notifsync-test-${System.currentTimeMillis()}",
                pkg = packageName, appName = "NotifSync", title = s.testTitle,
                text = s.testBody.format(name), ts = System.currentTimeMillis(),
            )
        )
    }

    // ---- İlk açılış kurulumu ----

    @Composable
    private fun Onboarding(s: Strings, tick: Int) {
        var step by remember { mutableIntStateOf(0) }
        val steps = 4
        BackHandler(enabled = step > 0) { step-- }

        Scaffold { pad ->
            Column(
                Modifier.fillMaxSize().padding(pad).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                LinearProgressIndicator(progress = { (step + 1f) / steps }, modifier = Modifier.fillMaxWidth())
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    when (step) {
                        0 -> LanguageStep(s)
                        1 -> WelcomeStep(s)
                        2 -> PermissionsStep(s, tick)
                        else -> DoneStep(s)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (step > 0) {
                        OutlinedButton(onClick = { step-- }, modifier = Modifier.weight(1f)) { Text(s.back) }
                    }
                    Button(
                        onClick = {
                            if (step < steps - 1) step++
                            else {
                                SyncEngine.prefs.onboarded = true
                                onboarded.value = true
                                BleSyncService.start(this@MainActivity)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text(if (step < steps - 1) s.next else s.start) }
                }
            }
        }
    }

    @Composable
    private fun LanguageStep(s: Strings) {
        Spacer(Modifier.height(24.dp))
        Text("NotifSync", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        Text(s.chooseLanguage, style = MaterialTheme.typography.titleMedium)
        LanguageOption("Türkçe", selected = language.value == "tr") { setLanguage("tr") }
        LanguageOption("English", selected = language.value == "en") { setLanguage("en") }
    }

    @Composable
    private fun LanguageOption(label: String, selected: Boolean, onClick: () -> Unit) {
        if (selected) {
            Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text("✓  $label") }
        } else {
            OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(label) }
        }
    }

    @Composable
    private fun WelcomeStep(s: Strings) {
        Text(s.welcomeTitle, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(s.welcomeBody)
        s.welcomeBullets.forEach { Text("•  $it") }
        var name by remember { mutableStateOf(SyncEngine.prefs.deviceName) }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it; SyncEngine.prefs.deviceName = it },
            label = { Text(s.deviceNameLabel) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(s.deviceNameHint, style = MaterialTheme.typography.bodySmall)
    }

    @Composable
    private fun PermissionsStep(s: Strings, tick: Int) {
        Text(s.permsTitle, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(s.permsBody)
        PermissionRows(s, tick)
    }

    @Composable
    private fun PermissionRows(s: Strings, tick: Int) {
        val listener = remember(tick) { listenerEnabled() }
        val runtime = remember(tick) { runtimeGranted() }
        val battery = remember(tick) { batteryExempt() }
        val isHuawei = remember { Build.MANUFACTURER.lowercase() in setOf("huawei", "honor") }
        PermRow(s, s.permListener, listener) { openListenerSettings() }
        PermRow(s, s.permRuntime, runtime) { requestPerms.launch(runtimePerms()) }
        PermRow(s, s.permBattery, battery) { askBattery() }
        if (CallRelay.hasTelephony(this)) {
            val calls = remember(tick) { CallRelay.granted(this) }
            PermRow(s, s.permCalls, calls) { requestPerms.launch(CallRelay.permissions()) }
        }
        if (!(listener && runtime && battery)) {
            Text(s.permsMissing, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (isHuawei) {
            Text(s.huaweiHint, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { openAppDetails() }) { Text(s.openAppSettings) }
        }
    }

    @Composable
    private fun DoneStep(s: Strings) {
        Text(s.doneTitle, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(s.doneBody)
        Spacer(Modifier.height(16.dp))
        AboutContent(s)
    }

    // ---- Ana ekran ----

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun MainScreen(s: Strings, tick: Int) {
        val peers by SyncEngine.status.collectAsState()
        val allGranted = remember(tick) { listenerEnabled() && runtimeGranted() && batteryExempt() }

        Scaffold(topBar = { TopAppBar(title = { Text("NotifSync") }) }) { pad ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!allGranted) item { Section(s.setupCard) { PermissionRows(s, tick) } }
                item { DeviceSection(s) }
                item { PeersSection(s, peers) }
                item {
                    Button(onClick = { sendTest(s) }, modifier = Modifier.fillMaxWidth()) { Text(s.sendTest) }
                }
                item { AppFilterSection(s) }
                item { SettingsSection(s) }
                item {
                    Section(s.about) {
                        AboutContent(s)
                        UpdateControls(s)
                    }
                }
                item { Spacer(Modifier.height(16.dp)) }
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
    private fun PermRow(s: Strings, label: String, ok: Boolean, onFix: () -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text((if (ok) "✓ " else "✗ ") + label, Modifier.weight(1f))
            if (!ok) TextButton(onClick = onFix) { Text(s.grant) }
        }
    }

    @Composable
    private fun DeviceSection(s: Strings) {
        var name by remember { mutableStateOf(SyncEngine.prefs.deviceName) }
        var dismiss by remember { mutableStateOf(SyncEngine.prefs.syncDismiss) }
        Section(s.thisDevice) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it; SyncEngine.prefs.deviceName = it },
                label = { Text(s.deviceNameLabel) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.syncDismiss)
                    Text(s.syncDismissHint, style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = dismiss, onCheckedChange = { dismiss = it; SyncEngine.prefs.syncDismiss = it })
            }
            var calls by remember { mutableStateOf(SyncEngine.prefs.relayCalls) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.relayCalls)
                    Text(s.relayCallsHint, style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = calls, onCheckedChange = { calls = it; SyncEngine.prefs.relayCalls = it })
            }
            var alarms by remember { mutableStateOf(SyncEngine.prefs.relayAlarms) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.relayAlarms)
                    Text(s.relayAlarmsHint, style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = alarms, onCheckedChange = { alarms = it; SyncEngine.prefs.relayAlarms = it })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.wifiShareHint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { WifiShare.shareToAll() }) { Text(s.wifiShare) }
            }
            val smsGranted = remember(resumeTick.intValue) { SmsSender.granted(this@MainActivity) }
            if (CallRelay.hasTelephony(this@MainActivity) && !smsGranted) {
                TextButton(onClick = { requestPerms.launch(SmsSender.permissions()) }) {
                    Text("${s.grant}: ${s.permSms}")
                }
            }
            val callsGranted = remember(resumeTick.intValue) { CallRelay.granted(this@MainActivity) }
            if (calls && CallRelay.hasTelephony(this@MainActivity) && !callsGranted) {
                TextButton(onClick = { requestPerms.launch(CallRelay.permissions()) }) {
                    Text("${s.grant}: ${s.permCalls}")
                }
            }
            Text("${s.idLabel}: ${SyncEngine.deviceId}", style = MaterialTheme.typography.bodySmall)
        }
    }

    @Composable
    private fun PeersSection(s: Strings, peers: List<PeerStatus>) {
        var dialTarget by remember { mutableStateOf<PeerStatus?>(null) }
        dialTarget?.let { target ->
            var number by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { dialTarget = null },
                title = { Text(s.callFromDevice.format(target.peer.name)) },
                text = {
                    Column {
                        OutlinedTextField(
                            value = number, onValueChange = { number = it }, singleLine = true,
                            label = { Text(s.phoneNumber) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        )
                        Text(s.callFromPhoneHint, style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = number.any { it.isDigit() },
                        onClick = { SyncEngine.dial(target.peer.id, number.trim()); dialTarget = null },
                    ) { Text(s.call) }
                },
                dismissButton = { TextButton(onClick = { dialTarget = null }) { Text(s.later) } },
            )
        }
        Section(s.devices) {
            if (peers.isEmpty()) Text(s.noDevices, style = MaterialTheme.typography.bodySmall)
            peers.forEachIndexed { i, p ->
                if (i > 0) HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${p.peer.name} (${if (p.peer.platform == "ios") "iPhone" else "Android"})")
                        Text(
                            (if (p.connected) s.connected else s.notConnected) +
                                (p.battery?.let { " · %$it" + if (p.charging) " ⚡" else "" } ?: "") +
                                if (p.pending > 0) " · " + s.pending.format(p.pending) else "",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    TextButton(onClick = { SyncEngine.forgetPeer(p.peer.id) }) { Text(s.forget) }
                }
                if (p.connected && p.peer.platform == "android") {
                    Row {
                        TextButton(onClick = { dialTarget = p }) { Text(s.call) }
                        TextButton(onClick = { SyncEngine.ring(p.peer.id, true) }) { Text(s.ring) }
                        TextButton(onClick = { SyncEngine.requestWifi(p.peer.id) }) { Text("Wi‑Fi") }
                    }
                }
            }
        }
    }

    @Composable
    private fun SettingsSection(s: Strings) {
        Section(s.settings) {
            Text(s.language)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = language.value == "tr", onClick = { setLanguage("tr") }, label = { Text("Türkçe") })
                FilterChip(selected = language.value == "en", onClick = { setLanguage("en") }, label = { Text("English") })
            }
        }
    }

    @Composable
    private fun AboutContent(s: Strings) {
        Text("NotifSync ${s.version} ${versionName()}", style = MaterialTheme.typography.bodyMedium)
        Text("${s.developer}: ${L10n.DEVELOPER}", style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { openUrl(L10n.GITHUB) }) { Text("github.com/AtnNaz") }
    }

    // ---- Güncelleme ----

    private sealed interface UpdateState {
        data object Idle : UpdateState
        data object Checking : UpdateState
        data object UpToDate : UpdateState
        data class Available(val release: Release) : UpdateState
        data class Downloading(val percent: Int) : UpdateState
        data class Failed(val message: String) : UpdateState
    }

    @Composable
    private fun UpdateControls(s: Strings) {
        val scope = rememberCoroutineScope()
        var state by remember { mutableStateOf<UpdateState>(UpdateState.Idle) }

        fun check() {
            state = UpdateState.Checking
            scope.launch {
                state = try {
                    Updater.check(versionName())?.let { UpdateState.Available(it) } ?: UpdateState.UpToDate
                } catch (e: Exception) {
                    UpdateState.Failed(s.updateError)
                }
            }
        }

        fun install(release: Release) {
            if (!Updater.canInstall(this)) {
                state = UpdateState.Failed(s.allowInstall)
                Updater.openInstallPermission(this)
                return
            }
            state = UpdateState.Downloading(0)
            scope.launch {
                state = try {
                    val apk = Updater.download(this@MainActivity, release) { state = UpdateState.Downloading(it) }
                    Updater.install(this@MainActivity, apk)
                    UpdateState.Available(release)
                } catch (e: Exception) {
                    UpdateState.Failed(s.updateError)
                }
            }
        }

        when (val st = state) {
            UpdateState.Checking -> Text(s.checking, style = MaterialTheme.typography.bodySmall)
            UpdateState.UpToDate -> Text(s.upToDate, style = MaterialTheme.typography.bodySmall)
            is UpdateState.Failed -> Text(st.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            is UpdateState.Downloading -> {
                Text(s.downloading.format(st.percent), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { st.percent / 100f }, modifier = Modifier.fillMaxWidth())
            }
            is UpdateState.Available -> {
                Text(s.updateAvailable.format(st.release.version), fontWeight = FontWeight.Bold)
                val notes = Updater.localizedNotes(st.release.notes, language.value)
                if (notes.isNotEmpty()) Text(notes.take(500), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { install(st.release) }) { Text(s.updateInstall) }
                    TextButton(onClick = { state = UpdateState.Idle }) { Text(s.later) }
                }
            }
            UpdateState.Idle -> Unit
        }
        if (state !is UpdateState.Available && state !is UpdateState.Downloading && state != UpdateState.Checking) {
            OutlinedButton(onClick = { check() }) { Text(s.checkUpdates) }
        }
    }

    private data class AppEntry(val pkg: String, val label: String)

    @Composable
    private fun AppFilterSection(s: Strings) {
        var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
        var excluded by remember { mutableStateOf(SyncEngine.prefs.excludedPackages) }
        var expanded by remember { mutableStateOf(false) }
        LaunchedEffect(expanded) {
            if (expanded && apps == null) apps = withContext(Dispatchers.IO) { loadApps(this@MainActivity) }
        }
        Section(s.appFilter) {
            Text(s.appFilterHint, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) s.hideApps else "${s.showApps} (${s.excludedCount.format(excluded.size)})")
            }
            if (expanded) {
                val list = apps
                if (list == null) Text(s.loading)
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
