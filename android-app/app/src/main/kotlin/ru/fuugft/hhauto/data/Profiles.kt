package ru.fuugft.hhauto.data

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Профили аккаунтов hh.ru. У каждого — свой вход (отдельный профиль WebView: cookies и хранилище),
 * свои настройки, список, журнал. Устройство, заголовки и сеть у всех профилей одни и те же, настоящие.
 */
@Serializable
data class Profile(val id: String, val name: String)

@Serializable
data class ProfilesState(
    val list: List<Profile> = listOf(Profile(MAIN, "Основной")),
    val activeId: String = MAIN,
) {
    val active: Profile get() = list.firstOrNull { it.id == activeId } ?: list.first()
}

const val MAIN = "main"

object WebProfiles {
    fun supported(): Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    /** «Основной» использует стандартный профиль WebView — прежний вход сохраняется. */
    private fun webName(id: String) = "hh_$id"

    /** Назначить WebView профиль аккаунта. Вызывать сразу после создания WebView, до любых других вызовов. */
    fun apply(w: WebView, id: String) {
        if (id == MAIN || !supported()) return
        ProfileStore.getInstance().getOrCreateProfile(webName(id))
        WebViewCompat.setProfile(w, webName(id))
    }

    fun cookies(id: String): CookieManager =
        if (id == MAIN || !supported()) CookieManager.getInstance()
        else ProfileStore.getInstance().getOrCreateProfile(webName(id)).cookieManager

    /** Удалить данные профиля WebView (его WebView к этому моменту должны быть уничтожены). */
    fun delete(id: String) {
        if (id == MAIN || !supported()) return
        runCatching { ProfileStore.getInstance().deleteProfile(webName(id)) }
            .onFailure { FileLog.w("PROFILE", "не удалось удалить профиль WebView $id: $it") }
    }
}

class ProfilesStore(context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val file = File(context.filesDir, "profiles.json")
    private val _state = MutableStateFlow(load())
    val state: StateFlow<ProfilesState> = _state
    val activeId: String get() = _state.value.activeId

    private fun load(): ProfilesState = runCatching {
        if (file.exists()) json.decodeFromString(ProfilesState.serializer(), file.readText()) else ProfilesState()
    }.getOrElse { ProfilesState() }.let { s -> if (s.list.none { it.id == s.activeId }) s.copy(activeId = s.list.first().id) else s }

    @Synchronized
    private fun save(s: ProfilesState) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(ProfilesState.serializer(), s))
        tmp.renameTo(file)
    }

    private fun set(f: (ProfilesState) -> ProfilesState) { _state.update(f); save(_state.value) }

    fun add(name: String): Profile {
        val p = Profile(java.util.UUID.randomUUID().toString().take(8), name.trim().ifBlank { "Аккаунт ${_state.value.list.size + 1}" })
        set { it.copy(list = it.list + p) }
        return p
    }

    fun rename(id: String, name: String) = set { s -> s.copy(list = s.list.map { if (it.id == id) it.copy(name = name.trim().ifBlank { it.name }) else it }) }
    fun remove(id: String) = set { s -> s.copy(list = s.list.filterNot { it.id == id }) }
    fun activate(id: String) = set { it.copy(activeId = id) }
}
