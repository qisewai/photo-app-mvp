package com.example.photoapp.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.photoapp.data.model.AdminMeResponse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// 扩展属性：创建 DataStore
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "auth_prefs")

/**
 * 认证数据存储
 */
class AuthDataStore(private val context: Context) {

    companion object {
        private val TOKEN_KEY = stringPreferencesKey("token")
        private val USER_ID_KEY = longPreferencesKey("user_id")
        private val USERNAME_KEY = stringPreferencesKey("username")
        private val IS_ADMIN_KEY = stringPreferencesKey("is_admin")
        private val EXPIRES_AT_KEY = longPreferencesKey("expires_at")
        private val SERVER_URL_KEY = stringPreferencesKey("server_url")
    }

    /**
     * 保存认证信息
     */
    suspend fun saveAuth(token: String, userInfo: AdminMeResponse) {
        context.dataStore.edit { prefs ->
            prefs[TOKEN_KEY] = token
            prefs[USER_ID_KEY] = userInfo.userId
            prefs[USERNAME_KEY] = userInfo.username
            prefs[IS_ADMIN_KEY] = userInfo.isAdmin.toString()
            prefs[EXPIRES_AT_KEY] = userInfo.expiresAt
        }
    }

    /**
     * 清除认证信息
     */
    suspend fun clearAuth() {
        context.dataStore.edit { prefs ->
            prefs.remove(TOKEN_KEY)
            prefs.remove(USER_ID_KEY)
            prefs.remove(USERNAME_KEY)
            prefs.remove(IS_ADMIN_KEY)
            prefs.remove(EXPIRES_AT_KEY)
        }
    }

    /**
     * 获取 Token
     */
    val token: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[TOKEN_KEY]
    }

    /**
     * 获取用户信息
     */
    val userInfo: Flow<UserInfo?> = context.dataStore.data.map { prefs ->
        val userId = prefs[USER_ID_KEY]
        val username = prefs[USERNAME_KEY]
        val isAdmin = prefs[IS_ADMIN_KEY]?.toBoolean()
        val expiresAt = prefs[EXPIRES_AT_KEY]

        if (userId != null && username != null && isAdmin != null && expiresAt != null) {
            UserInfo(userId, username, isAdmin, expiresAt)
        } else {
            null
        }
    }

    /**
     * 是否已登录
     */
    val isLoggedIn: Flow<Boolean> = context.dataStore.data.map { prefs ->
        val token = prefs[TOKEN_KEY]
        val expiresAt = prefs[EXPIRES_AT_KEY]
        val now = System.currentTimeMillis() / 1000
        !token.isNullOrBlank() && expiresAt != null && expiresAt > now
    }

    /**
     * 保存服务器 URL
     */
    suspend fun saveServerUrl(url: String) {
        context.dataStore.edit { prefs ->
            prefs[SERVER_URL_KEY] = url
        }
    }

    /**
     * 获取服务器 URL
     */
    val serverUrl: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[SERVER_URL_KEY]
    }

    /**
     * 用户信息数据类
     */
    data class UserInfo(
        val userId: Long,
        val username: String,
        val isAdmin: Boolean,
        val expiresAt: Long
    )
}
