package dev.musictv.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "settings")

enum class AudioQualitySetting { HIGH, MEDIUM, LOW }

/** What happens to playback when the user leaves the app with the Home button. */
enum class HomeKeyBehavior { CONTINUE, PAUSE, STOP }

data class Settings(
    val audioQuality: AudioQualitySetting = AudioQualitySetting.HIGH,
    val autoplayRadio: Boolean = true,
    val contentLanguage: String? = null, // null = system
    val contentCountry: String? = null, // null = system
    val homeKeyBehavior: HomeKeyBehavior = HomeKeyBehavior.CONTINUE,
)

class SettingsStore(private val context: Context) {
    private object Keys {
        val quality = stringPreferencesKey("audio_quality")
        val autoplay = booleanPreferencesKey("autoplay_radio")
        val hl = stringPreferencesKey("content_language")
        val gl = stringPreferencesKey("content_country")
        val homeKey = stringPreferencesKey("home_key_behavior")
    }

    val settings: Flow<Settings> = context.settingsDataStore.data.map { p ->
        Settings(
            audioQuality = p[Keys.quality]?.let { runCatching { AudioQualitySetting.valueOf(it) }.getOrNull() } ?: AudioQualitySetting.HIGH,
            autoplayRadio = p[Keys.autoplay] ?: true,
            contentLanguage = p[Keys.hl],
            contentCountry = p[Keys.gl],
            homeKeyBehavior = p[Keys.homeKey]?.let { runCatching { HomeKeyBehavior.valueOf(it) }.getOrNull() } ?: HomeKeyBehavior.CONTINUE,
        )
    }

    suspend fun setAudioQuality(q: AudioQualitySetting) = context.settingsDataStore.edit { it[Keys.quality] = q.name }
    suspend fun setAutoplayRadio(v: Boolean) = context.settingsDataStore.edit { it[Keys.autoplay] = v }
    suspend fun setContentLanguage(v: String?) = context.settingsDataStore.edit { if (v == null) it.remove(Keys.hl) else it[Keys.hl] = v }
    suspend fun setContentCountry(v: String?) = context.settingsDataStore.edit { if (v == null) it.remove(Keys.gl) else it[Keys.gl] = v }
    suspend fun setHomeKeyBehavior(v: HomeKeyBehavior) = context.settingsDataStore.edit { it[Keys.homeKey] = v.name }
}
