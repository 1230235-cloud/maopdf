package com.bookshelf.reader.auth.data

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bookshelf.reader.auth.domain.AuthRepository
import com.bookshelf.reader.auth.domain.AuthResult
import com.bookshelf.reader.auth.domain.UserSession
import com.bookshelf.reader.core.network.AuthTokenResponseDto
import com.bookshelf.reader.core.network.SupabaseHttpClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Context.authDataStore by preferencesDataStore(name = "auth_session_store")

class SupabaseAuthRepository(
    private val context: Context,
    private val api: SupabaseHttpClient
) : AuthRepository {

    private val keyUserId = stringPreferencesKey("user_id")
    private val keyEmail = stringPreferencesKey("email")
    private val keyAccessToken = stringPreferencesKey("access_token")
    private val keyRefreshToken = stringPreferencesKey("refresh_token")
    private val keyExpiresAt = longPreferencesKey("expires_at_sec")

    private val refreshMutex = Mutex()

    override val sessionFlow: Flow<UserSession?> = context.authDataStore.data.map { prefs ->
        val userId = prefs[keyUserId]
        val access = prefs[keyAccessToken]
        val refresh = prefs[keyRefreshToken]
        val expiresAt = prefs[keyExpiresAt] ?: 0L
        if (userId.isNullOrBlank() || access.isNullOrBlank() || refresh.isNullOrBlank()) {
            null
        } else {
            UserSession(
                userId = userId,
                email = prefs[keyEmail].orEmpty(),
                accessToken = access,
                refreshToken = refresh,
                expiresAtEpochSec = expiresAt
            )
        }
    }

    override suspend fun signIn(email: String, password: String): Result<UserSession> =
        runCatching {
            val dto = api.signInWithPassword(email, password)
            saveTokenResponse(dto, email)
        }

    override suspend fun signUp(email: String, password: String): Result<AuthResult> =
        runCatching {
            val dto = api.signUpWithPassword(email, password)
            if (!dto.accessToken.isNullOrBlank() && !dto.refreshToken.isNullOrBlank()) {
                AuthResult.Authenticated(saveTokenResponse(dto, email))
            } else {
                AuthResult.ConfirmationRequired(email.trim())
            }
        }

    override suspend fun requestPasswordReset(email: String): Result<Unit> =
        runCatching {
            api.requestPasswordRecovery(email)
        }

    override suspend fun consumeRecoveryDeepLink(uriString: String): Result<Boolean> =
        runCatching {
            val uri = Uri.parse(uriString)

            // 1. Check query parameters (?token_hash=...&type=recovery)
            val queryType = uri.getQueryParameter("type")
            val tokenHash = uri.getQueryParameter("token_hash")
            if (queryType == "recovery" && !tokenHash.isNullOrBlank()) {
                val dto = api.verifyRecoveryTokenHash(tokenHash)
                saveTokenResponse(dto, dto.user?.email.orEmpty())
                return@runCatching true
            }

            // 2. Check URL fragment (#access_token=...&refresh_token=...&type=recovery)
            val fragment = uri.fragment.orEmpty()
            if (fragment.isNotBlank()) {
                val fragUri = Uri.parse("maopdf://fragment?$fragment")
                val fragType = fragUri.getQueryParameter("type")
                val accessToken = fragUri.getQueryParameter("access_token")
                val refreshToken = fragUri.getQueryParameter("refresh_token")
                val expiresIn = fragUri.getQueryParameter("expires_in")?.toLongOrNull() ?: 3600L

                if (fragType == "recovery" && !accessToken.isNullOrBlank() && !refreshToken.isNullOrBlank()) {
                    val user = api.fetchAuthenticatedUser(accessToken)
                    saveTokenResponse(
                        AuthTokenResponseDto(
                            accessToken = accessToken,
                            refreshToken = refreshToken,
                            expiresIn = expiresIn,
                            user = user
                        ),
                        user.email.orEmpty()
                    )
                    return@runCatching true
                }
            }

            false
        }

    override suspend fun updateCurrentUserPassword(newPassword: String): Result<Unit> =
        runCatching {
            val token = getValidAccessToken()
                ?: throw IllegalStateException("Session expired. Request a new recovery link.")
            api.updateUserPassword(token, newPassword)
        }

    override suspend fun getValidAccessToken(): String? = refreshMutex.withLock {
        val current = sessionFlow.first() ?: return null
        val nowSec = System.currentTimeMillis() / 1000L
        if (current.expiresAtEpochSec - 60L > nowSec) {
            return current.accessToken
        }

        return runCatching {
            val refreshed = api.refreshSession(current.refreshToken)
            saveTokenResponse(refreshed, current.email).accessToken
        }.getOrElse {
            current.accessToken
        }
    }

    override suspend fun signOut() {
        context.authDataStore.edit { it.clear() }
    }

    private suspend fun saveTokenResponse(dto: AuthTokenResponseDto, fallbackEmail: String): UserSession {
        val userId = dto.user?.id ?: throw IllegalStateException("Missing user ID in auth response")
        val accessToken = dto.accessToken ?: throw IllegalStateException("Missing access token")
        val refreshToken = dto.refreshToken ?: throw IllegalStateException("Missing refresh token")
        val expiresAt = (System.currentTimeMillis() / 1000L) + dto.expiresIn
        val email = dto.user.email ?: fallbackEmail.trim()

        val session = UserSession(
            userId = userId,
            email = email,
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAtEpochSec = expiresAt
        )

        context.authDataStore.edit { prefs ->
            prefs[keyUserId] = session.userId
            prefs[keyEmail] = session.email
            prefs[keyAccessToken] = session.accessToken
            prefs[keyRefreshToken] = session.refreshToken
            prefs[keyExpiresAt] = session.expiresAtEpochSec
        }

        return session
    }
}
