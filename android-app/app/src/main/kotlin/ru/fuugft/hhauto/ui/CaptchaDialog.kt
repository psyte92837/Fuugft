package ru.fuugft.hhauto.ui

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.fuugft.hhauto.App
import ru.fuugft.hhauto.data.CaptchaPause

/**
 * Капча hh.ru в окне приложения: картинку выдаёт hh.ru, текст вводит пользователь,
 * отклик отправляется с этим ответом так же, как это делает сайт. Затем блок продолжается.
 */
@Composable
fun CaptchaDialog(app: App, pause: CaptchaPause, onDismiss: () -> Unit, openVacancy: () -> Unit) {
    val image by app.actions.captchaImage.collectAsStateWithLifecycle()
    val busy by app.jobs.busy.collectAsStateWithLifecycle()
    var text by remember { mutableStateOf("") }
    val supported = pause.kind == "hh" && pause.state.isNotBlank()
    LaunchedEffect(pause.at) { if (supported && busy == null) app.actions.loadCaptchaImage() }
    val bitmap = remember(image) {
        image?.second?.substringAfter("base64,", "")?.takeIf { it.isNotEmpty() }?.let {
            runCatching { Base64.decode(it, Base64.DEFAULT).let { b -> BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() } }.getOrNull()
        }
    }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    fun submit() { if (text.isNotBlank() && image != null) { app.actions.submitCaptcha(text); onDismiss() } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Подтвердите, что вы не робот") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!supported) {
                    Text("Этот вид проверки hh.ru в окне приложения не поддерживается. Откройте вакансию «${pause.title}», нажмите «Откликнуться» и пройдите проверку, затем «Продолжить».")
                } else {
                    if (pause.wrong) Text("Текст не подошёл — введите новый.", color = MaterialTheme.colorScheme.error)
                    Text("Введите текст с картинки. После этого отклик на «${pause.title}» отправится и блок продолжится.", style = MaterialTheme.typography.bodySmall)
                    Box(Modifier.fillMaxWidth().height(90.dp), contentAlignment = Alignment.Center) {
                        when {
                            bitmap != null -> Image(bitmap, "капча", Modifier.fillMaxWidth().height(90.dp), contentScale = ContentScale.Fit)
                            busy != null -> CircularProgressIndicator()
                            else -> TextButton(onClick = { app.actions.loadCaptchaImage() }) { Text("Загрузить картинку") }
                        }
                    }
                    OutlinedTextField(
                        value = text, onValueChange = { text = it }, singleLine = true, label = { Text("Текст с картинки") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    androidx.compose.foundation.layout.Row {
                        TextButton(onClick = { text = ""; app.actions.loadCaptchaImage() }, enabled = busy == null) { Text("Другая картинка") }
                        TextButton(onClick = { image?.second?.let { shareCaptcha(ctx, it, app.repo.data.value.settings.captchaShareText) } }, enabled = image != null) { Text("Поделиться") }
                    }
                }
            }
        },
        confirmButton = {
            if (supported) Button(onClick = { submit() }, enabled = text.isNotBlank() && image != null && busy == null) { Text("Отправить") }
            else Button(onClick = { onDismiss(); openVacancy() }) { Text("Открыть вакансию") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Позже") } },
    )
}

/** Сохранить картинку капчи во временный файл и открыть «Поделиться» (например, чтобы сохранить себе). */
private fun shareCaptcha(ctx: android.content.Context, dataUrl: String, text: String) {
    val mime = dataUrl.substringAfter("data:", "").substringBefore(";").ifBlank { "image/png" }
    val bytes = runCatching { Base64.decode(dataUrl.substringAfter("base64,", ""), Base64.DEFAULT) }.getOrNull() ?: return
    val ext = when (mime) { "image/gif" -> "gif"; "image/jpeg" -> "jpg"; "image/webp" -> "webp"; else -> "png" }
    val dir = java.io.File(ctx.cacheDir, "captcha").apply { mkdirs() }
    val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
    val f = java.io.File(dir, "hh_captcha_$stamp.$ext").apply { writeBytes(bytes) }
    ru.fuugft.hhauto.data.FileLog.w("CAPTCHA", "картинка отправлена через «Поделиться»: ${f.name}")
    val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
        .setType(mime)
        .putExtra(android.content.Intent.EXTRA_STREAM, uri)
        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val t = text.trim()
    if (t.isNotEmpty()) {
        // Разные приложения берут подпись из разных полей — кладём во все стандартные.
        send.putExtra(android.content.Intent.EXTRA_TEXT, t)
        send.putExtra(android.content.Intent.EXTRA_SUBJECT, t)
        // И в буфер обмена: если приложение текст не подхватило, его можно вставить.
        ctx.getSystemService(android.content.ClipboardManager::class.java)
            ?.setPrimaryClip(android.content.ClipData.newPlainText("Текст к капче", t))
        android.widget.Toast.makeText(ctx, "Текст скопирован — вставьте, если приложение его не подхватило", android.widget.Toast.LENGTH_LONG).show()
    }
    // ClipData с картинкой — для превью в меню «Поделиться» и доступа к файлу.
    send.clipData = android.content.ClipData.newUri(ctx.contentResolver, "captcha", uri)
    ru.fuugft.hhauto.data.FileLog.w("CAPTCHA", "текст к картинке: " + if (t.isEmpty()) "не задан" else "${t.length} симв.")
    ctx.startActivity(android.content.Intent.createChooser(send, "Картинка капчи").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
}
