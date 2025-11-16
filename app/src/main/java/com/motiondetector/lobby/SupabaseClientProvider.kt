package com.motiondetector.lobby

import com.motiondetector.BuildConfig
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.logging.LogLevel
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime

object SupabaseClientProvider {

    val client: SupabaseClient by lazy {
        val url = BuildConfig.SUPABASE_URL
        val key = BuildConfig.SUPABASE_ANON_KEY

        require(url.isNotBlank() && key.isNotBlank()) {
            "Supabase credentials are missing. Please set supabase.url and supabase.anon.key in local.properties"
        }

        createSupabaseClient(
            supabaseUrl = url,
            supabaseKey = key
        ) {
            defaultLogLevel = LogLevel.INFO

            install(Auth)
            install(Postgrest)
            install(Realtime)
        }
    }
}



