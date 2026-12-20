package com.bookshelf.reader.core.network

import android.content.ContentResolver
import android.net.Uri
import com.bookshelf.reader.core.config.AppConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

@Serializable
data class AuthUserDto(
    val id: String,
    val email: String? = null
)

@Serializable
data class AuthTokenResponseDto(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long = 3600,
    val user: AuthUserDto? = null
)

@Serializable
data class SpineStyleDto(
    val texture: String = "leather",
    @SerialName("base_color_hex") val baseColorHex: String = "#4A1C1C",
    @SerialName("foil_color_hex") val foilColorHex: String = "#D4AF37",
    @SerialName("band_style") val bandStyle: String = "classic_ribbed",
    @SerialName("height_ratio") val heightRatio: Float = 1.0f
)

@Serializable
data class RemoteBookDto(
    val id: String,
    @SerialName("drive_file_id") val driveFileId: String,
    @SerialName("file_name") val fileName: String,
    val title: String,
    val author: String = "Unknown Author",
    val synopsis: String? = null,
    val genre: String = "General",
    @SerialName("published_year") val publishedYear: Int? = null,
    @SerialName("page_count") val pageCount: Int? = null,
    @SerialName("cover_url") val coverUrl: String? = null,
    @SerialName("file_size_bytes") val fileSizeBytes: Long? = null,
    @SerialName("spine_style") val spineStyle: SpineStyleDto = SpineStyleDto(),
    @SerialName("series_name") val seriesName: String? = null,
    @SerialName("series_index") val seriesIndex: Double? = null
)

@Serializable
data class RemoteProgressDto(
    @SerialName("user_id") val userId: String,
    @SerialName("book_id") val bookId: String,
    @SerialName("current_page") val currentPage: Int,
    @SerialName("total_pages") val totalPages: Int? = null,
    val status: String = "reading",
    @SerialName("last_read_at") val lastReadAt: String? = null
)

@Serializable
data class StreakSummaryDto(
    @SerialName("current_streak") val currentStreak: Int = 0,
    @SerialName("longest_streak") val longestStreak: Int = 0,
    @SerialName("completed_today") val completedToday: Boolean = false
)

@Serializable
data class RemoteBookmarkDto(
    val id: String,
    @SerialName("user_id") val userId: String,
    @SerialName("book_id") val bookId: String,
    @SerialName("page_number") val pageNumber: Int,
    val label: String? = null,
    @SerialName("created_at") val createdAt: String? = null
)

@Serializable
data class RemoteHighlightDto(
    val id: String,
    @SerialName("user_id") val userId: String,
    @SerialName("book_id") val bookId: String,
    @SerialName("page_number") val pageNumber: Int,
    val mode: String,
    @SerialName("color_hex") val colorHex: String,
    @SerialName("selected_text") val selectedText: String? = null,
    val geometry: JsonElement,
    val note: String? = null,
    @SerialName("created_at") val createdAt: String? = null
)

@Serializable
data class AdminAccountSummaryDto(
    @SerialName("user_id") val userId: String,
    val email: String = "",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("last_sign_in_at") val lastSignInAt: String? = null,
    @SerialName("email_confirmed") val emailConfirmed: Boolean = false,
    @SerialName("current_streak") val currentStreak: Int = 0,
    @SerialName("longest_streak") val longestStreak: Int = 0,
    @SerialName("books_reading") val booksReading: Int = 0,
    @SerialName("books_finished") val booksFinished: Int = 0
)

@Serializable
data class AppReleaseDto(
    val id: String,
    @SerialName("version_code") val versionCode: Int,
    @SerialName("version_name") val versionName: String,
    @SerialName("release_notes") val releaseNotes: String? = null,
    @SerialName("file_size_bytes") val fileSizeBytes: Long? = null
)

@Serializable
data class GitHubReleaseAssetDto(
    val name: String,
    val size: Long = 0L,
    @SerialName("browser_download_url") val browserDownloadUrl: String
)

@Serializable
data class GitHubReleaseDto(
    val id: Long = 0L,
    @SerialName("tag_name") val tagName: String,
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubReleaseAssetDto> = emptyList()
)

@Serializable
data class InitUploadResponseDto(
    @SerialName("upload_url") val uploadUrl: String,
    @SerialName("file_name") val fileName: String
)

@Serializable
data class DriveUploadedFileDto(
    val id: String,
    val name: String? = null,
    val size: String? = null
)

@Serializable
data class DriveSyncResultDto(
    val ok: Boolean = true,
    val scanned: Int = 0,
    val ingested: Int = 0,
    @SerialName("moved_saga") val movedSaga: Int = 0,
    val removed: Int = 0
)

@Serializable
private data class SupabaseErrorDto(
    val msg: String? = null,
    val message: String? = null,
    @SerialName("error_description") val errorDescription: String? = null,
    val error: String? = null
)

class SupabaseHttpClient {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun Request.Builder.applySupabaseHeaders(accessToken: String? = null): Request.Builder {
        header("apikey", AppConfig.supabaseAnonKey)
        if (!accessToken.isNullOrBlank()) {
            header("Authorization", "Bearer $accessToken")
        } else if (AppConfig.supabaseAnonKey.startsWith("eyJ")) {
            header("Authorization", "Bearer ${AppConfig.supabaseAnonKey}")
        }
        return this
    }

    suspend fun signInWithPassword(email: String, password: String): AuthTokenResponseDto =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val bodyJson = buildJsonObject {
                put("email", email.trim())
                put("password", password)
            }.toString()

            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/auth/v1/token?grant_type=password")
                .applySupabaseHeaders()
                .post(bodyJson.toRequestBody(jsonMediaType))
                .build()

            executeJson(req)
        }

    suspend fun signUpWithPassword(email: String, password: String): AuthTokenResponseDto =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val bodyJson = buildJsonObject {
                put("email", email.trim())
                put("password", password)
            }.toString()

            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/auth/v1/signup")
                .applySupabaseHeaders()
                .post(bodyJson.toRequestBody(jsonMediaType))
                .build()

            executeJson(req)
        }

    suspend fun refreshSession(refreshToken: String): AuthTokenResponseDto =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val bodyJson = buildJsonObject {
                put("refresh_token", refreshToken)
            }.toString()

            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/auth/v1/token?grant_type=refresh_token")
                .applySupabaseHeaders()
                .post(bodyJson.toRequestBody(jsonMediaType))
                .build()

            executeJson(req)
        }

    suspend fun requestPasswordRecovery(email: String) =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val bodyJson = buildJsonObject {
                put("email", email.trim())
            }.toString()

            val redirectParam = java.net.URLEncoder.encode("maopdf://reset-password", "UTF-8")
            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/auth/v1/recover?redirect_to=$redirectParam")
                .applySupabaseHeaders()
                .post(bodyJson.toRequestBody(jsonMediaType))
                .build()

            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    throw IOException(extractErrorMessage(res.code, res.body?.string()))
                }
            }
        }

    suspend fun verifyRecoveryTokenHash(tokenHash: String): AuthTokenResponseDto =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val bodyJson = buildJsonObject {
                put("token_hash", tokenHash.trim())
                put("type", "recovery")
            }.toString()

            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/auth/v1/verify")
                .applySupabaseHeaders()
                .post(bodyJson.toRequestBody(jsonMediaType))
                .build()

            executeJson(req)
        }

    suspend fun fetchAuthenticatedUser(accessToken: String): AuthUserDto =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/auth/v1/user")
                .applySupabaseHeaders(accessToken)
                .get()
                .build()

            executeJson(req)
        }

    suspend fun updateUserPassword(accessToken: String, newPassword: String) =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val bodyJson = buildJsonObject {
                put("password", newPassword)
            }.toString()

            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/auth/v1/user")
                .applySupabaseHeaders(accessToken)
                .put(bodyJson.toRequestBody(jsonMediaType))
                .build()

            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    throw IOException(extractErrorMessage(res.code, res.body?.string()))
                }
            }
        }

    suspend fun adminListAccounts(accessToken: String): List<AdminAccountSummaryDto> =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/rest/v1/rpc/admin_list_accounts")
                .applySupabaseHeaders(accessToken)
                .post("{}".toRequestBody(jsonMediaType))
                .build()

            executeJson(req)
        }

    suspend fun fetchBooks(accessToken: String): List<RemoteBookDto> =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/rest/v1/books?select=*&order=title.asc")
                .applySupabaseHeaders(accessToken)
                .get()
                .build()

            executeJson(req)
        }

    suspend fun triggerDriveSync(accessToken: String): DriveSyncResultDto =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/functions/v1/download-book?action=sync_drive")
                .applySupabaseHeaders(accessToken)
                .post("{\"action\":\"sync_drive\"}".toRequestBody(jsonMediaType))
                .build()

            executeJson(req)
        }

    suspend fun fetchReadingProgress(accessToken: String): List<RemoteProgressDto> =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/rest/v1/reading_progress?select=*")
                .applySupabaseHeaders(accessToken)
                .get()
                .build()

            executeJson(req)
        }

    suspend fun upsertReadingProgress(accessToken: String, items: List<RemoteProgressDto>) =
        withContext(Dispatchers.IO) {
            if (items.isEmpty()) return@withContext
            ensureConfigured()
            val payload = json.encodeToString(kotlinx.serialization.builtins.ListSerializer(RemoteProgressDto.serializer()), items)

            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/rest/v1/reading_progress?on_conflict=user_id,book_id")
                .applySupabaseHeaders(accessToken)
                .header("Prefer", "resolution=merge-duplicates,return=minimal")
                .post(payload.toRequestBody(jsonMediaType))
                .build()

            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    throw IOException(extractErrorMessage(res.code, res.body?.string()))
                }
            }
        }

    suspend fun fetchUserStreak(accessToken: String, clientTodayIso: String): StreakSummaryDto =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val bodyJson = buildJsonObject {
                put("p_client_today", clientTodayIso)
            }.toString()

            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/rest/v1/rpc/get_user_streak")
                .applySupabaseHeaders(accessToken)
                .post(bodyJson.toRequestBody(jsonMediaType))
                .build()

            val rows: List<StreakSummaryDto> = executeJson(req)
            rows.firstOrNull() ?: StreakSummaryDto()
        }

    suspend fun recordReadingActivity(
        accessToken: String,
        chunkId: String,
        bookId: String,
        localDateIso: String,
        activeSeconds: Int,
        clientTodayIso: String
    ): StreakSummaryDto = withContext(Dispatchers.IO) {
        ensureConfigured()
        val bodyJson = buildJsonObject {
            put("p_chunk_id", chunkId)
            put("p_book_id", bookId)
            put("p_local_date", localDateIso)
            put("p_active_seconds", activeSeconds)
            put("p_client_today", clientTodayIso)
        }.toString()

        val req = Request.Builder()
            .url("${AppConfig.supabaseUrl}/rest/v1/rpc/record_reading_activity")
            .applySupabaseHeaders(accessToken)
            .post(bodyJson.toRequestBody(jsonMediaType))
            .build()

        val rows: List<StreakSummaryDto> = executeJson(req)
        rows.firstOrNull() ?: StreakSummaryDto()
    }

    suspend fun reportBookPageCount(accessToken: String, bookId: String, pageCount: Int) =
        withContext(Dispatchers.IO) {
            if (pageCount <= 0) return@withContext
            ensureConfigured()
            val bodyJson = buildJsonObject {
                put("p_book_id", bookId)
                put("p_page_count", pageCount)
            }.toString()

            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/rest/v1/rpc/report_book_page_count")
                .applySupabaseHeaders(accessToken)
                .post(bodyJson.toRequestBody(jsonMediaType))
                .build()

            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    throw IOException(extractErrorMessage(res.code, res.body?.string()))
                }
            }
        }

    suspend fun adminUpdateBookFull(
        accessToken: String,
        bookId: String,
        title: String,
        author: String,
        synopsis: String?,
        genre: String,
        publishedYear: Int?,
        pageCount: Int?,
        coverUrl: String?,
        seriesName: String?,
        seriesIndex: Double?,
        spineTexture: String,
        spineBaseColorHex: String,
        spineFoilColorHex: String
    ) = withContext(Dispatchers.IO) {
        ensureConfigured()
        val bodyJson = buildJsonObject {
            put("p_book_id", bookId)
            put("p_title", title.trim())
            put("p_author", author.trim())
            put("p_synopsis", synopsis?.trim()?.takeIf { it.isNotEmpty() })
            put("p_genre", genre.trim().ifEmpty { "General" })
            put("p_published_year", publishedYear)
            put("p_page_count", pageCount)
            put("p_cover_url", coverUrl?.trim()?.takeIf { it.isNotEmpty() })
            put("p_series_name", seriesName?.trim()?.takeIf { it.isNotEmpty() })
            put("p_series_index", seriesIndex)
            put("p_spine_texture", spineTexture)
            put("p_spine_base_color_hex", spineBaseColorHex)
            put("p_spine_foil_color_hex", spineFoilColorHex)
        }.toString()

        val req = Request.Builder()
            .url("${AppConfig.supabaseUrl}/rest/v1/rpc/admin_update_book_full")
            .applySupabaseHeaders(accessToken)
            .post(bodyJson.toRequestBody(jsonMediaType))
            .build()

        httpClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                throw IOException(extractErrorMessage(res.code, res.body?.string()))
            }
        }
    }

    suspend fun adminInitPdfUpload(
        accessToken: String,
        fileName: String,
        seriesName: String?
    ): InitUploadResponseDto = withContext(Dispatchers.IO) {
        ensureConfigured()
        val bodyJson = buildJsonObject {
            put("file_name", fileName.trim())
            put("series_name", seriesName?.trim()?.takeIf { it.isNotEmpty() })
        }.toString()

        val req = Request.Builder()
            .url("${AppConfig.supabaseUrl}/functions/v1/admin-init-upload")
            .applySupabaseHeaders(accessToken)
            .post(bodyJson.toRequestBody(jsonMediaType))
            .build()

        executeJson(req)
    }

    suspend fun uploadPdfStreamToDrive(
        uploadUrl: String,
        contentResolver: ContentResolver,
        pdfUri: Uri,
        totalBytes: Long?,
        onProgress: (Float) -> Unit
    ): DriveUploadedFileDto = withContext(Dispatchers.IO) {
        val pdfMediaType = "application/pdf".toMediaType()
        val knownLength = totalBytes?.takeIf { it > 0L } ?: -1L

        val streamingBody = object : RequestBody() {
            override fun contentType(): MediaType = pdfMediaType
            override fun contentLength(): Long = knownLength

            override fun writeTo(sink: BufferedSink) {
                val input = contentResolver.openInputStream(pdfUri)
                    ?: throw IOException("Unable to read selected PDF file")
                input.use { stream ->
                    val buffer = ByteArray(16 * 1024)
                    var uploaded = 0L
                    var read: Int
                    while (stream.read(buffer).also { read = it } != -1) {
                        sink.write(buffer, 0, read)
                        uploaded += read
                        if (knownLength > 0L) {
                            onProgress((uploaded.toFloat() / knownLength.toFloat()).coerceIn(0.01f, 0.98f))
                        }
                    }
                }
            }
        }

        val req = Request.Builder()
            .url(uploadUrl)
            .put(streamingBody)
            .build()

        val uploadedDto: DriveUploadedFileDto = executeJson(req)
        onProgress(1f)
        uploadedDto
    }

    suspend fun adminRegisterUploadedBook(
        accessToken: String,
        driveFileId: String,
        fileName: String,
        fileSizeBytes: Long?,
        title: String,
        author: String,
        synopsis: String?,
        genre: String,
        publishedYear: Int?,
        pageCount: Int?,
        coverUrl: String?,
        seriesName: String?,
        seriesIndex: Double?,
        spineTexture: String,
        spineBaseColorHex: String,
        spineFoilColorHex: String
    ): String = withContext(Dispatchers.IO) {
        ensureConfigured()
        val bodyJson = buildJsonObject {
            put("p_drive_file_id", driveFileId)
            put("p_file_name", fileName)
            put("p_file_size_bytes", fileSizeBytes)
            put("p_title", title.trim())
            put("p_author", author.trim())
            put("p_synopsis", synopsis?.trim()?.takeIf { it.isNotEmpty() })
            put("p_genre", genre.trim().ifEmpty { "General" })
            put("p_published_year", publishedYear)
            put("p_page_count", pageCount)
            put("p_cover_url", coverUrl?.trim()?.takeIf { it.isNotEmpty() })
            put("p_series_name", seriesName?.trim()?.takeIf { it.isNotEmpty() })
            put("p_series_index", seriesIndex)
            put("p_spine_texture", spineTexture)
            put("p_spine_base_color_hex", spineBaseColorHex)
            put("p_spine_foil_color_hex", spineFoilColorHex)
        }.toString()

        val req = Request.Builder()
            .url("${AppConfig.supabaseUrl}/rest/v1/rpc/admin_register_uploaded_book")
            .applySupabaseHeaders(accessToken)
            .post(bodyJson.toRequestBody(jsonMediaType))
            .build()

        executeJson(req)
    }

    suspend fun fetchBookmarks(accessToken: String, bookId: String): List<RemoteBookmarkDto> =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/rest/v1/bookmarks?book_id=eq.$bookId&select=*&order=page_number.asc")
                .applySupabaseHeaders(accessToken)
                .get()
                .build()

            executeJson(req)
        }

    suspend fun upsertBookmarks(accessToken: String, items: List<RemoteBookmarkDto>) =
        withContext(Dispatchers.IO) {
            if (items.isEmpty()) return@withContext
            ensureConfigured()
            val payload = json.encodeToString(ListSerializer(RemoteBookmarkDto.serializer()), items)

            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/rest/v1/bookmarks?on_conflict=user_id,book_id,page_number")
                .applySupabaseHeaders(accessToken)
                .header("Prefer", "resolution=merge-duplicates,return=minimal")
                .post(payload.toRequestBody(jsonMediaType))
                .build()

            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    throw IOException(extractErrorMessage(res.code, res.body?.string()))
                }
            }
        }

    suspend fun deleteBookmark(accessToken: String, bookmarkId: String) =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/rest/v1/bookmarks?id=eq.$bookmarkId")
                .applySupabaseHeaders(accessToken)
                .delete()
                .build()

            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    throw IOException(extractErrorMessage(res.code, res.body?.string()))
                }
            }
        }

    suspend fun fetchHighlights(accessToken: String, bookId: String): List<RemoteHighlightDto> =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/rest/v1/highlights?book_id=eq.$bookId&select=*&order=page_number.asc")
                .applySupabaseHeaders(accessToken)
                .get()
                .build()

            executeJson(req)
        }

    suspend fun upsertHighlights(accessToken: String, items: List<RemoteHighlightDto>) =
        withContext(Dispatchers.IO) {
            if (items.isEmpty()) return@withContext
            ensureConfigured()
            val payload = json.encodeToString(ListSerializer(RemoteHighlightDto.serializer()), items)

            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/rest/v1/highlights?on_conflict=id")
                .applySupabaseHeaders(accessToken)
                .header("Prefer", "resolution=merge-duplicates,return=minimal")
                .post(payload.toRequestBody(jsonMediaType))
                .build()

            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    throw IOException(extractErrorMessage(res.code, res.body?.string()))
                }
            }
        }

    suspend fun deleteHighlight(accessToken: String, highlightId: String) =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val req = Request.Builder()
                .url("${AppConfig.supabaseUrl}/rest/v1/highlights?id=eq.$highlightId")
                .applySupabaseHeaders(accessToken)
                .delete()
                .build()

            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    throw IOException(extractErrorMessage(res.code, res.body?.string()))
                }
            }
        }

    suspend fun fetchLatestGitHubRelease(repoSlug: String): GitHubReleaseDto? =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$repoSlug/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "maopdf-android")
                .get()
                .build()

            httpClient.newCall(req).execute().use { res ->
                if (res.code == 404) {
                    return@withContext null
                }
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    throw IOException("GitHub release check failed (HTTP ${res.code})")
                }
                json.decodeFromString<GitHubReleaseDto>(raw)
            }
        }

    suspend fun downloadFileFromUrl(
        downloadUrl: String,
        expectedBytes: Long?,
        destinationFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        destinationFile.parentFile?.mkdirs()
        val tempFile = File(destinationFile.parentFile, "${destinationFile.name}.part")

        val req = Request.Builder()
            .url(downloadUrl)
            .header("User-Agent", "maopdf-android")
            .get()
            .build()

        try {
            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    throw IOException("Download failed (HTTP ${res.code})")
                }
                val body = res.body ?: throw IOException("Empty download response body")
                val totalLength = body.contentLength().takeIf { it > 0 } ?: expectedBytes ?: -1L

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var downloaded = 0L
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (totalLength > 0) {
                                onProgress((downloaded.toFloat() / totalLength.toFloat()).coerceIn(0f, 0.99f))
                            }
                        }
                        output.flush()
                    }
                }
            }

            if (destinationFile.exists()) {
                destinationFile.delete()
            }
            if (!tempFile.renameTo(destinationFile)) {
                tempFile.copyTo(destinationFile, overwrite = true)
                tempFile.delete()
            }
            onProgress(1f)
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }
    }

    suspend fun fetchLatestAppRelease(accessToken: String): AppReleaseDto? =
        withContext(Dispatchers.IO) {
            ensureConfigured()
            val req = Request.Builder()
                .url(
                    "${AppConfig.supabaseUrl}/rest/v1/app_releases" +
                        "?is_active=eq.true&select=id,version_code,version_name,release_notes,file_size_bytes" +
                        "&order=version_code.desc&limit=1"
                )
                .applySupabaseHeaders(accessToken)
                .get()
                .build()

            val rows: List<AppReleaseDto> = executeJson(req)
            rows.firstOrNull()
        }

    /**
     * Streams the PDF through the authenticated Supabase Edge Function (`download-book`)
     * into a temporary `.part` file and atomically renames it on completion.
     */
    suspend fun downloadBookPdf(
        accessToken: String,
        bookId: String,
        expectedBytes: Long?,
        destinationFile: File,
        onProgress: (Float) -> Unit
    ) = streamEdgeFunctionToFile(
        accessToken = accessToken,
        queryParam = "book_id=$bookId",
        expectedBytes = expectedBytes,
        destinationFile = destinationFile,
        onProgress = onProgress
    )

    suspend fun downloadReleaseApk(
        accessToken: String,
        releaseId: String,
        expectedBytes: Long?,
        destinationFile: File,
        onProgress: (Float) -> Unit
    ) = streamEdgeFunctionToFile(
        accessToken = accessToken,
        queryParam = "release_id=$releaseId",
        expectedBytes = expectedBytes,
        destinationFile = destinationFile,
        onProgress = onProgress
    )

    suspend fun downloadBookCoverImage(
        accessToken: String,
        bookId: String,
        destinationFile: File
    ): Boolean = withContext(Dispatchers.IO) {
        ensureConfigured()
        destinationFile.parentFile?.mkdirs()
        val tempFile = File(destinationFile.parentFile, "${destinationFile.name}.part")

        val req = Request.Builder()
            .url("${AppConfig.supabaseUrl}/functions/v1/download-book?cover_book_id=$bookId")
            .applySupabaseHeaders(accessToken)
            .get()
            .build()

        try {
            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    tempFile.delete()
                    return@withContext false
                }
                val contentType = res.header("Content-Type").orEmpty()
                if (!contentType.startsWith("image/", ignoreCase = true)) {
                    tempFile.delete()
                    return@withContext false
                }
                val body = res.body ?: return@withContext false
                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output)
                        output.flush()
                    }
                }
            }

            if (tempFile.length() <= 0L) {
                tempFile.delete()
                return@withContext false
            }

            if (destinationFile.exists()) {
                destinationFile.delete()
            }
            if (!tempFile.renameTo(destinationFile)) {
                tempFile.copyTo(destinationFile, overwrite = true)
                tempFile.delete()
            }
            true
        } catch (_: Throwable) {
            tempFile.delete()
            false
        }
    }

    private suspend fun streamEdgeFunctionToFile(
        accessToken: String,
        queryParam: String,
        expectedBytes: Long?,
        destinationFile: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        ensureConfigured()
        destinationFile.parentFile?.mkdirs()
        val tempFile = File(destinationFile.parentFile, "${destinationFile.name}.part")

        val req = Request.Builder()
            .url("${AppConfig.supabaseUrl}/functions/v1/download-book?$queryParam")
            .applySupabaseHeaders(accessToken)
            .get()
            .build()

        try {
            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    throw IOException(extractErrorMessage(res.code, res.body?.string()))
                }
                val body = res.body ?: throw IOException("Empty PDF response body")
                val totalLength = body.contentLength().takeIf { it > 0 } ?: expectedBytes ?: -1L

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var downloaded = 0L
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (totalLength > 0) {
                                onProgress((downloaded.toFloat() / totalLength.toFloat()).coerceIn(0f, 0.99f))
                            }
                        }
                        output.flush()
                    }
                }
            }

            if (destinationFile.exists()) {
                destinationFile.delete()
            }
            if (!tempFile.renameTo(destinationFile)) {
                tempFile.copyTo(destinationFile, overwrite = true)
                tempFile.delete()
            }
            onProgress(1f)
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }
    }

    private inline fun <reified T> executeJson(request: Request): T {
        httpClient.newCall(request).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw IOException(extractErrorMessage(res.code, raw))
            }
            return json.decodeFromString(raw)
        }
    }

    private fun extractErrorMessage(code: Int, rawBody: String?): String {
        if (!rawBody.isNullOrBlank()) {
            runCatching {
                val parsed = json.decodeFromString<SupabaseErrorDto>(rawBody)
                val detail = parsed.errorDescription ?: parsed.msg ?: parsed.message ?: parsed.error
                if (!detail.isNullOrBlank()) {
                    return detail
                }
            }
        }
        return "Request failed (HTTP $code)"
    }

    private fun ensureConfigured() {
        if (!AppConfig.isConfigured) {
            throw IOException(
                "Missing SUPABASE_ANON_KEY in android/local.properties. Add your Supabase anon/publishable key and rebuild."
            )
        }
    }
}
