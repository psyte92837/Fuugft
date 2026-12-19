package ru.fuugft.hhauto.ui

import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import ru.fuugft.hhauto.BuildConfig
import ru.fuugft.hhauto.web.setupForHh

/** Вход в hh.ru: пользователь сам вводит логин/пароль/код в обычной странице hh.ru. Пароль приложение не видит. */
@Composable
fun AccountScreen(vm: MainVm, onClose: (loggedIn: Boolean) -> Unit) {
    val ctx = LocalContext.current
    var url by remember { mutableStateOf("") }
    val web = remember {
        WebView(ctx).apply {
            setupForHh(BuildConfig.DEBUG)
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, u: String) { url = u; CookieManager.getInstance().flush() }
                // hh.ru может менять адрес без перезагрузки страницы (SPA) — ловим и это.
                override fun doUpdateVisitedHistory(view: WebView, u: String, isReload: Boolean) { url = u }
            }
            loadUrl("https://hh.ru/account/login?backurl=%2Fapplicant%2Fresumes")
        }
    }
    DisposableEffect(Unit) { onDispose { CookieManager.getInstance().flush(); web.destroy() } }
    val loggedIn = url.contains("/applicant/") && !url.contains("/account/login")
    androidx.compose.runtime.LaunchedEffect(loggedIn) {
        if (loggedIn) vm.repo.update { it.copy(settings = it.settings.copy(hhLoggedIn = true)) }
    }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Column(Modifier.padding(10.dp)) {
            Text(
                if (loggedIn) "Вход выполнен ✓ Можно загрузить резюме." else "Войдите в hh.ru как обычно. Если появится проверка «я не робот» — пройдите её сами.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onClose(loggedIn) }) { Text("Готово") }
                OutlinedButton(onClick = { web.loadUrl("https://hh.ru/applicant/resumes") }) { Text("Мои резюме") }
                TextButton(onClick = {
                    vm.repo.update { it.copy(settings = it.settings.copy(hhLoggedIn = false)) }
                    CookieManager.getInstance().removeAllCookies(null)
                    CookieManager.getInstance().flush()
                    web.loadUrl("https://hh.ru/account/login")
                    vm.toast("Вы вышли из hh.ru в приложении")
                }) { Text("Выйти") }
            }
        }
        AndroidView(factory = { web }, modifier = Modifier.fillMaxSize())
    }
}
