package ru.fuugft.hhauto.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Person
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ru.fuugft.hhauto.App

enum class Tab(val title: String) { QUEUE("Очередь"), PROFILES("Профили"), RESUMES("Резюме"), ANALYTICS("Аналитика"), SETTINGS("Настройки") }
enum class FullScreen { NONE, ACCOUNT, SESSION }

private val HhColors = lightColorScheme(
    primary = Color(0xFFD6001C),
    secondary = Color(0xFF0070FF),
)

class MainActivity : ComponentActivity() {
    override fun onDestroy() {
        (application as App).loader.detach()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as App
        app.loader.attach(this)
        // Android 13+: разрешение на уведомления — для плашки фоновой работы.
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {}
                .launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = MainVm(app) as T
        }
        setContent {
            MaterialTheme(colorScheme = HhColors) {
                val vm: MainVm = viewModel(factory = factory)
                Root(vm)
            }
        }
    }
}

@Composable
fun Root(vm: MainVm) {
    var tab by rememberSaveable { mutableStateOf(Tab.QUEUE) }
    var full by rememberSaveable { mutableStateOf(FullScreen.NONE) }
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()

    if (full != FullScreen.NONE) {
        BackHandler { full = FullScreen.NONE }
        when (full) {
            FullScreen.ACCOUNT -> AccountScreen(vm) { loggedIn ->
                full = FullScreen.NONE
                // После входа сразу загружаем резюме, если их ещё нет.
                if (loggedIn && vm.data.value.resumes.isEmpty()) vm.importResumes()
            }
            FullScreen.SESSION -> SessionScreen(vm) { full = FullScreen.NONE }
            else -> {}
        }
    } else {
        Scaffold(
            bottomBar = {
                NavigationBar {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t,
                            onClick = { tab = t },
                            icon = {
                                Icon(
                                    when (t) {
                                        Tab.QUEUE -> Icons.Filled.List
                                        Tab.PROFILES -> Icons.Filled.Search
                                        Tab.RESUMES -> Icons.Filled.Person
                                        Tab.ANALYTICS -> Icons.Filled.Info
                                        Tab.SETTINGS -> Icons.Filled.Settings
                                    }, contentDescription = t.title,
                                )
                            },
                            label = { Text(t.title, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            },
        ) { pad ->
            Column(Modifier.fillMaxSize().padding(pad)) {
                busy?.let {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(it, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { vm.cancelBusy() }, modifier = Modifier.padding(start = 4.dp)) { Text("Остановить") }
                }
                Box(Modifier.fillMaxSize()) {
                    when (tab) {
                        Tab.QUEUE -> QueueScreen(vm, openSession = { full = FullScreen.SESSION }, openAccount = { full = FullScreen.ACCOUNT })
                        Tab.PROFILES -> ProfilesScreen(vm)
                        Tab.RESUMES -> ResumesScreen(vm, openAccount = { full = FullScreen.ACCOUNT })
                        Tab.ANALYTICS -> AnalyticsScreen(vm)
                        Tab.SETTINGS -> SettingsScreen(vm, openAccount = { full = FullScreen.ACCOUNT })
                    }
                }
            }
        }
    }

    message?.let { m ->
        AlertDialog(
            onDismissRequest = { vm.toast(null) },
            confirmButton = { TextButton(onClick = { vm.toast(null) }) { Text("OK") } },
            text = { Text(m) },
        )
    }
}
