package com.example.academic

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/** Shared by provider, scientific discovery and open-access HTTP clients, before DNS. */
object NetworkBoundary : Interceptor {
    @Volatile var offline: Boolean = false
        private set
    private val active = mutableSetOf<okhttp3.Call>()

    @Synchronized fun select(mode: IntelligenceMode) {
        offline = mode == IntelligenceMode.OFFLINE
        if (offline) active.toList().forEach { it.cancel() }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        synchronized(this) {
            if (offline) throw IOException("Offline mode")
            active.add(chain.call())
        }
        return try { chain.proceed(chain.request()) }
        finally { synchronized(this) { active.remove(chain.call()) } }
    }
}
