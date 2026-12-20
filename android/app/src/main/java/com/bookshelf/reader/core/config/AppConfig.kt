package com.bookshelf.reader.core.config

import com.bookshelf.reader.BuildConfig

object AppConfig {
    const val ADMIN_EMAIL: String = "jr.lister.2005@gmail.com"
    const val GITHUB_RELEASES_REPO: String = "1230235-cloud/maopdf"

    val supabaseUrl: String = BuildConfig.SUPABASE_URL.trim().trimEnd('/')
    val supabaseAnonKey: String = BuildConfig.SUPABASE_ANON_KEY.trim()

    val isConfigured: Boolean
        get() = supabaseUrl.startsWith("https://") && supabaseAnonKey.isNotBlank()

    fun isAdminEmail(email: String?): Boolean =
        email?.trim()?.lowercase() == ADMIN_EMAIL
}
