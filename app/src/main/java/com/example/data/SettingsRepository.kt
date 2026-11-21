package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ml.AntiSpoofConfig
import com.example.model.AmanSettings
import com.example.model.AppLanguage
import com.example.model.MicTestStatus
import com.example.model.SensitivityLevel
import com.example.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.amanDataStore: DataStore<Preferences> by preferencesDataStore(name = "aman_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val LANGUAGE = stringPreferencesKey("language")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val FAMILY_SAFE_WORD = stringPreferencesKey("family_safe_word")
        val SENSITIVITY = stringPreferencesKey("sensitivity")
        val LIVE_NOTES_ENABLED = booleanPreferencesKey("live_notes_enabled")
        val AI_CONSENT_GRANTED = booleanPreferencesKey("ai_consent_granted")
        val MIC_TEST_STATUS = stringPreferencesKey("mic_test_status")
        val FIRST_RUN_DISMISSED = booleanPreferencesKey("first_run_dismissed")
        val ANTI_SPOOF_THRESHOLD = stringPreferencesKey("anti_spoof_threshold")
    }

    val settingsFlow: Flow<AmanSettings> = context.amanDataStore.data.map { prefs ->
        val rawThr = prefs[Keys.ANTI_SPOOF_THRESHOLD]
        val parsedThr = rawThr?.takeIf { it.isNotBlank() }?.toFloatOrNull()
        AntiSpoofConfig.calibratedThreshold = parsedThr

        AmanSettings(
            language = AppLanguage.fromCode(prefs[Keys.LANGUAGE]),
            themeMode = ThemeMode.fromKey(prefs[Keys.THEME_MODE]),
            familySafeWord = prefs[Keys.FAMILY_SAFE_WORD] ?: "",
            sensitivity = SensitivityLevel.fromKey(prefs[Keys.SENSITIVITY]),
            liveNotesEnabled = prefs[Keys.LIVE_NOTES_ENABLED] ?: true,
            aiConsentGranted = prefs[Keys.AI_CONSENT_GRANTED] ?: true,
            micTestStatus = MicTestStatus.fromKey(prefs[Keys.MIC_TEST_STATUS]),
            firstRunBannerDismissed = prefs[Keys.FIRST_RUN_DISMISSED] ?: false,
            antiSpoofThreshold = parsedThr
        )
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.amanDataStore.edit { it[Keys.LANGUAGE] = language.code }
    }

    suspend fun setThemeMode(themeMode: ThemeMode) {
        context.amanDataStore.edit { it[Keys.THEME_MODE] = themeMode.key }
    }

    suspend fun setFamilySafeWord(word: String) {
        context.amanDataStore.edit { it[Keys.FAMILY_SAFE_WORD] = word.trim() }
    }

    suspend fun setSensitivity(sensitivity: SensitivityLevel) {
        context.amanDataStore.edit { it[Keys.SENSITIVITY] = sensitivity.key }
    }

    suspend fun setLiveNotesEnabled(enabled: Boolean) {
        context.amanDataStore.edit { it[Keys.LIVE_NOTES_ENABLED] = enabled }
    }

    suspend fun setAiConsentGranted(granted: Boolean) {
        context.amanDataStore.edit { it[Keys.AI_CONSENT_GRANTED] = granted }
    }

    suspend fun setMicTestStatus(status: MicTestStatus) {
        context.amanDataStore.edit { it[Keys.MIC_TEST_STATUS] = status.key }
    }

    suspend fun dismissFirstRunBanner() {
        context.amanDataStore.edit { it[Keys.FIRST_RUN_DISMISSED] = true }
    }

    suspend fun setAntiSpoofThreshold(threshold: Float?) {
        AntiSpoofConfig.calibratedThreshold = threshold
        context.amanDataStore.edit { prefs ->
            if (threshold == null) {
                prefs.remove(Keys.ANTI_SPOOF_THRESHOLD)
            } else {
                prefs[Keys.ANTI_SPOOF_THRESHOLD] = threshold.toString()
            }
        }
    }
}
