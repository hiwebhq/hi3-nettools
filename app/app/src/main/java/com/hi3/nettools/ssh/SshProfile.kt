package com.hi3.nettools.ssh

import org.json.JSONArray
import org.json.JSONObject

/**
 * A saved SSH session. Stored locally on the device only (SharedPreferences),
 * including the secret so a saved session reconnects in one tap. Treat the
 * device as you would any machine holding credentials.
 */
data class SshProfile(
    val name: String,
    val host: String,
    val port: Int,
    val user: String,
    val authType: String,   // "password" | "key"
    val secret: String,     // password, or private-key text
    val passphrase: String, // key passphrase, if any
) {
    fun toConfig() = SshTerminal.Config(
        host = host, port = port, user = user,
        password = if (authType == "password") secret else null,
        privateKey = if (authType == "key") secret else null,
        passphrase = if (authType == "key") passphrase else null,
    )

    private fun toJson() = JSONObject().apply {
        put("name", name); put("host", host); put("port", port); put("user", user)
        put("authType", authType); put("secret", secret); put("passphrase", passphrase)
    }

    companion object {
        fun fromConfig(name: String, c: SshTerminal.Config) = SshProfile(
            name = name, host = c.host, port = c.port, user = c.user,
            authType = if (c.privateKey.isNullOrBlank()) "password" else "key",
            secret = (if (c.privateKey.isNullOrBlank()) c.password else c.privateKey).orEmpty(),
            passphrase = c.passphrase.orEmpty(),
        )

        fun listToJson(list: List<SshProfile>): String =
            JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()

        fun listFromJson(s: String): List<SshProfile> = runCatching {
            val a = JSONArray(s)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                SshProfile(
                    name = o.optString("name"),
                    host = o.optString("host"),
                    port = o.optInt("port", 22),
                    user = o.optString("user"),
                    authType = o.optString("authType", "password"),
                    secret = o.optString("secret"),
                    passphrase = o.optString("passphrase"),
                )
            }
        }.getOrDefault(emptyList())
    }
}
