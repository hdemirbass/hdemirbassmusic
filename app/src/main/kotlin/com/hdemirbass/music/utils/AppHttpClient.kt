package com.hdemirbassmusic.music.utils

import okhttp3.OkHttpClient

/**
 * Shared base [OkHttpClient] whose connection pool, HTTP/2 sockets, and dispatcher thread pool
 * are inherited by every callsite using [newBuilder]. Avoids spinning up a separate thread and
 * socket pool per service singleton.
 */
object AppHttpClient {
    val shared: OkHttpClient by lazy { OkHttpClient() }

    fun newBuilder(): OkHttpClient.Builder = shared.newBuilder()
}
