package com.autoledger.suiji.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.autoledger.suiji.data.model.AiSettings
import com.autoledger.suiji.data.model.AppSettings
import com.autoledger.suiji.data.model.ThemeMode
import com.autoledger.suiji.data.model.WebDavSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "suiji_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val AUTO_CAPTURE = booleanPreferencesKey("auto_capture_enabled")
        val BUBBLE_ENABLED = booleanPreferencesKey("bubble_enabled")
        val BUBBLE_DURATION = intPreferencesKey("bubble_duration_seconds")
        val BUBBLE_OFFSET_Y_DP = intPreferencesKey("bubble_offset_y_dp")
        val AUTO_CONFIRM_ON_TIMEOUT = booleanPreferencesKey("auto_confirm_on_timeout")
        val NOTIFICATION_FALLBACK = booleanPreferencesKey("notification_fallback_enabled")
        val AUTO_CHANNEL_TAGS = booleanPreferencesKey("auto_channel_tags_enabled")
        val KEEP_ALIVE_SERVICE = booleanPreferencesKey("keep_alive_service_enabled")
        val EXCLUDE_FROM_RECENTS = booleanPreferencesKey("exclude_from_recents_enabled")
        val ONBOARDING_DISMISSED = booleanPreferencesKey("onboarding_dismissed")
        val MONTHLY_BUDGET_CENTS = longPreferencesKey("monthly_budget_cents")

        val AI_ENABLED = booleanPreferencesKey("ai_enabled")
        val AI_BASE_URL = stringPreferencesKey("ai_base_url")
        val AI_MODEL = stringPreferencesKey("ai_model")
        val AI_API_KEY = stringPreferencesKey("ai_api_key")
        val AI_VISION_BASE_URL = stringPreferencesKey("ai_vision_base_url")
        val AI_VISION_MODEL = stringPreferencesKey("ai_vision_model")
        val AI_VISION_API_KEY = stringPreferencesKey("ai_vision_api_key")

        val WEBDAV_ENABLED = booleanPreferencesKey("webdav_enabled")
        val WEBDAV_URL = stringPreferencesKey("webdav_url")
        val WEBDAV_USER = stringPreferencesKey("webdav_username")
        val WEBDAV_PASS = stringPreferencesKey("webdav_password")
        val WEBDAV_WIFI_ONLY = booleanPreferencesKey("webdav_wifi_only")
        val WEBDAV_LAST_SYNC = longPreferencesKey("webdav_last_sync")
        val WEBDAV_LAST_MSG = stringPreferencesKey("webdav_last_msg")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        val mode = runCatching {
            ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name)
        }.getOrDefault(ThemeMode.SYSTEM)
        AppSettings(
            themeMode = mode,
            autoCaptureEnabled = prefs[Keys.AUTO_CAPTURE] ?: true,
            bubbleEnabled = prefs[Keys.BUBBLE_ENABLED] ?: true,
            bubbleDurationSeconds = prefs[Keys.BUBBLE_DURATION] ?: 5,
            bubbleOffsetYDp = prefs[Keys.BUBBLE_OFFSET_Y_DP] ?: -1,
            autoConfirmOnTimeout = prefs[Keys.AUTO_CONFIRM_ON_TIMEOUT] ?: true,
            notificationFallbackEnabled = prefs[Keys.NOTIFICATION_FALLBACK] ?: true,
            autoChannelTagsEnabled = prefs[Keys.AUTO_CHANNEL_TAGS] ?: false,
            keepAliveServiceEnabled = prefs[Keys.KEEP_ALIVE_SERVICE] ?: true,
            excludeFromRecentsEnabled = prefs[Keys.EXCLUDE_FROM_RECENTS] ?: true,
            onboardingDismissed = prefs[Keys.ONBOARDING_DISMISSED] ?: false,
            monthlyBudgetCents = prefs[Keys.MONTHLY_BUDGET_CENTS] ?: 0L,
            ai = AiSettings(
                enabled = prefs[Keys.AI_ENABLED] ?: false,
                baseUrl = prefs[Keys.AI_BASE_URL] ?: "https://api.deepseek.com/v1",
                model = prefs[Keys.AI_MODEL] ?: "deepseek-chat",
                apiKey = prefs[Keys.AI_API_KEY] ?: "",
                visionBaseUrl = prefs[Keys.AI_VISION_BASE_URL] ?: "",
                visionModel = prefs[Keys.AI_VISION_MODEL] ?: "",
                visionApiKey = prefs[Keys.AI_VISION_API_KEY] ?: ""
            ),
            webDav = WebDavSettings(
                enabled = prefs[Keys.WEBDAV_ENABLED] ?: false,
                url = prefs[Keys.WEBDAV_URL] ?: "",
                username = prefs[Keys.WEBDAV_USER] ?: "",
                password = prefs[Keys.WEBDAV_PASS] ?: "",
                wifiOnly = prefs[Keys.WEBDAV_WIFI_ONLY] ?: true,
                lastSyncMillis = prefs[Keys.WEBDAV_LAST_SYNC] ?: 0L,
                lastSyncMessage = prefs[Keys.WEBDAV_LAST_MSG] ?: "尚未同步"
            )
        )
    }

    suspend fun current(): AppSettings = settingsFlow.first()

    suspend fun updateCapturePrefs(
        autoCapture: Boolean,
        bubbleEnabled: Boolean,
        bubbleDurationSec: Int,
        autoConfirmOnTimeout: Boolean = true,
        notificationFallbackEnabled: Boolean = true,
        autoChannelTagsEnabled: Boolean = false,
        keepAliveServiceEnabled: Boolean = true,
        excludeFromRecentsEnabled: Boolean = true
    ) {
        context.dataStore.edit {
            it[Keys.AUTO_CAPTURE] = autoCapture
            it[Keys.BUBBLE_ENABLED] = bubbleEnabled
            it[Keys.BUBBLE_DURATION] = bubbleDurationSec.coerceIn(3, 15)
            it[Keys.AUTO_CONFIRM_ON_TIMEOUT] = autoConfirmOnTimeout
            it[Keys.NOTIFICATION_FALLBACK] = notificationFallbackEnabled
            it[Keys.AUTO_CHANNEL_TAGS] = autoChannelTagsEnabled
            it[Keys.KEEP_ALIVE_SERVICE] = keepAliveServiceEnabled
            it[Keys.EXCLUDE_FROM_RECENTS] = excludeFromRecentsEnabled
        }
    }

    suspend fun updateBubbleOffsetYDp(offsetYDp: Int) {
        context.dataStore.edit {
            it[Keys.BUBBLE_OFFSET_Y_DP] = offsetYDp
        }
    }

    suspend fun updateThemeMode(mode: ThemeMode) {
        context.dataStore.edit {
            it[Keys.THEME_MODE] = mode.name
        }
    }

    suspend fun dismissOnboarding() {
        context.dataStore.edit {
            it[Keys.ONBOARDING_DISMISSED] = true
        }
    }

    suspend fun updateMonthlyBudget(cents: Long) {
        context.dataStore.edit {
            it[Keys.MONTHLY_BUDGET_CENTS] = cents.coerceAtLeast(0L)
        }
    }

    suspend fun updateAiSettings(ai: AiSettings) {
        context.dataStore.edit {
            it[Keys.AI_ENABLED] = ai.enabled
            it[Keys.AI_BASE_URL] = ai.baseUrl.trim()
            it[Keys.AI_MODEL] = ai.model.trim()
            it[Keys.AI_API_KEY] = ai.apiKey.trim()
            it[Keys.AI_VISION_BASE_URL] = ai.visionBaseUrl.trim()
            it[Keys.AI_VISION_MODEL] = ai.visionModel.trim()
            it[Keys.AI_VISION_API_KEY] = ai.visionApiKey.trim()
        }
    }

    suspend fun updateWebDavSettings(webDav: WebDavSettings) {
        context.dataStore.edit {
            it[Keys.WEBDAV_ENABLED] = webDav.enabled
            it[Keys.WEBDAV_URL] = webDav.url.trim()
            it[Keys.WEBDAV_USER] = webDav.username.trim()
            it[Keys.WEBDAV_PASS] = webDav.password
            it[Keys.WEBDAV_WIFI_ONLY] = webDav.wifiOnly
        }
    }

    suspend fun updateWebDavSyncResult(syncMillis: Long, message: String) {
        context.dataStore.edit {
            it[Keys.WEBDAV_LAST_SYNC] = syncMillis
            it[Keys.WEBDAV_LAST_MSG] = message
        }
    }
}
