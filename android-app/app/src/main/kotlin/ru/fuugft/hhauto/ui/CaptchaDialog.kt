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
                    TextButton(onClick = { text = ""; app.actions.loadCaptchaImage() }, enabled = busy == null) { Text("Другая картинка") }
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
