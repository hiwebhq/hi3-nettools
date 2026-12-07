package com.hi3.nettools.data

import android.content.Context

/** Simple persisted settings: the engine base URL and the chosen theme. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("nettools", Context.MODE_PRIVATE)

    var baseUrl: String
        get() = sp.getString("base_url", DEFAULT_URL) ?: DEFAULT_URL
        set(v) = sp.edit().putString("base_url", v.trim().trimEnd('/')).apply()

    /** 0 = dark, 1 = light, 2 = stealth. */
    var theme: Int
        get() = sp.getInt("theme", 0)
        set(v) = sp.edit().putInt("theme", v).apply()

    companion object {
        // Engine running in Termux on this device listens here by default.
        const val DEFAULT_URL = "http://127.0.0.1:8787"
    }
}
