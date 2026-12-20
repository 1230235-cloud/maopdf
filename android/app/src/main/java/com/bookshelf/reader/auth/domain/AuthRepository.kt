package com.bookshelf.reader.auth.domain

import kotlinx.coroutines.flow.Flow

data class UserSession(
    val userId: String,
    val email: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochSec: Long
)

sealed interface AuthResult {
    data class Authenticated(val session: UserSession) : AuthResult
    data class ConfirmationRequired(val email: String) : AuthResult
}

interface AuthRepository {
    val sessionFlow: Flow<UserSession?>
    suspend fun signIn(email: String, password: String): Result<UserSession>
    suspend fun signUp(email: String, password: String): Result<AuthResult>
    suspend fun requestPasswordReset(email: String): Result<Unit>
    suspend fun consumeRecoveryDeepLink(uriString: String): Result<Boolean>
    suspend fun updateCurrentUserPassword(newPassword: String): Result<Unit>
    suspend fun getValidAccessToken(): String?
    suspend fun signOut()
}
