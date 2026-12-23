package ru.fuugft.hhauto.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.fuugft.hhauto.App

enum class Tab(val title: String) { SEARCH("Поиск"), SCAN("Сканер"), THREADS("Threads"), JOURNAL("Журнал"), SETTINGS("Настройки") }

private val HhColors = lightColorScheme(primary = Color(0xFFD6001C), secondary = Color(0xFF0070FF))

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as App
        app.loader.attach(this)
        app.scanLoader.attach(this)
        app.threadsLoader.attach(this)
        app.browser.attach(this)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
                .launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        if (intent?.getBooleanExtra(ru.fuugft.hhauto.work.CaptchaNotifier.EXTRA_CAPTCHA, false) == true) app.openCaptcha.value = true
        intent?.getStringExtra(EXTRA_TAB)?.let { app.openTab.value = it }
        intent?.getStringExtra(EXTRA_URL)?.let { app.openUrl.value = it }
        setContent { MaterialTheme(colorScheme = HhColors) { Root(app) } }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(ru.fuugft.hhauto.work.CaptchaNotifier.EXTRA_CAPTCHA, false)) (application as App).openCaptcha.value = true
        intent.getStringExtra(EXTRA_TAB)?.let { (application as App).openTab.value = it }
        intent.getStringExtra(EXTRA_URL)?.let { (application as App).openUrl.value = it }
    }

    companion object { const val EXTRA_TAB = "open_tab"; const val EXTRA_URL = "open_url" }

    override fun onStart() { super.onStart(); ru.fuugft.hhauto.data.FileLog.w("APP", "приложение на экране") }
    override fun onStop() { super.onStop(); ru.fuugft.hhauto.data.FileLog.w("APP", "приложение свёрнуто или экран погашен") }

    override fun onDestroy() {
        val app = application as App
        app.loader.detach()
        app.scanLoader.detach()
        app.threadsLoader.detach()
        app.browser.detach()
        super.onDestroy()
    }
}

@Composable
fun Root(app: App) {
    var tab by rememberSaveable { mutableStateOf(Tab.SEARCH) }
    val busy by app.jobs.busy.collectAsStateWithLifecycle()
    val message by app.jobs.message.collectAsStateWithLifecycle()
    val openCaptcha by app.openCaptcha.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(openCaptcha) { if (openCaptcha) tab = Tab.SEARCH }
    val openTab by app.openTab.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(openTab) { openTab?.let { n -> Tab.entries.firstOrNull { it.name == n }?.let { tab = it }; app.openTab.value = null } }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        icon = { Icon(when (t) { Tab.SEARCH -> Icons.Filled.Search; Tab.SCAN -> Icons.Filled.Refresh; Tab.THREADS -> Icons.Filled.Notifications; Tab.JOURNAL -> Icons.Filled.List; Tab.SETTINGS -> Icons.Filled.Settings }, t.title) },
                        label = { Text(t.title, maxLines = 1, style = androidx.compose.material3.MaterialTheme.typography.labelSmall) },
                    )
                }
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            ProfileBar(app)
            busy?.let {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    TextButton(onClick = { app.jobs.cancel() }) { Text("Остановить") }
                }
            }
            Box(Modifier.fillMaxSize()) {
                when (tab) {
                    Tab.SEARCH -> SearchScreen(app)
                    Tab.SCAN -> ScanScreen(app, openSearch = { tab = Tab.SEARCH })
                    Tab.THREADS -> ThreadsScreen(app, openLogin = { app.openUrl.value = ru.fuugft.hhauto.work.ThreadsMonitor.LOGIN_URL; tab = Tab.SEARCH })
                    Tab.JOURNAL -> JournalScreen(app)
                    Tab.SETTINGS -> SettingsScreen(app, openSearch = { tab = Tab.SEARCH })
                }
            }
        }
    }

    message?.let { m ->
        AlertDialog(
            onDismissRequest = { app.jobs.toast(null) },
            confirmButton = { TextButton(onClick = { app.jobs.toast(null) }) { Text("OK") } },
            text = { Text(m) },
        )
    }
}
