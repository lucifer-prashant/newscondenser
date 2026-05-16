package com.condense.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.dataStore by preferencesDataStore(name = "condense_prefs")

enum class ThemeMode { SYSTEM, LIGHT, DARK }

object Prefs {
    private val KEY_THEME = stringPreferencesKey("theme")
    private val KEY_DEFAULT_MODE = stringPreferencesKey("default_mode")

    fun theme(ctx: Context): Flow<ThemeMode> =
        ctx.dataStore.data.map { runCatching { ThemeMode.valueOf(it[KEY_THEME] ?: ThemeMode.SYSTEM.name) }.getOrDefault(ThemeMode.SYSTEM) }

    suspend fun setTheme(ctx: Context, mode: ThemeMode) {
        ctx.dataStore.edit { it[KEY_THEME] = mode.name }
    }

    fun defaultMode(ctx: Context): Flow<SummaryMode> =
        ctx.dataStore.data.map { runCatching { SummaryMode.valueOf(it[KEY_DEFAULT_MODE] ?: SummaryMode.NUKE.name) }.getOrDefault(SummaryMode.NUKE) }

    suspend fun setDefaultMode(ctx: Context, mode: SummaryMode) {
        ctx.dataStore.edit { it[KEY_DEFAULT_MODE] = mode.name }
    }
}
