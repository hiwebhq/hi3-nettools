package com.hi3.nettools.data

import android.content.Context
import com.hi3.nettools.ssh.SshProfile

/** Simple persisted settings: the engine base URL and the chosen theme. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("nettools", Context.MODE_PRIVATE)

    /** Saved SSH sessions, kept on this device only (includes secrets). */
    var sshProfiles: List<SshProfile>
        get() = SshProfile.listFromJson(sp.getString("ssh_profiles", "") ?: "")
        set(v) = sp.edit().putString("ssh_profiles", SshProfile.listToJson(v)).apply()

    /** When on, opening the SSH Terminal reconnects the last session automatically. */
    var sshAutoConnect: Boolean
        get() = sp.getBoolean("ssh_autoconnect", false)
        set(v) = sp.edit().putBoolean("ssh_autoconnect", v).apply()

    /** The last SSH session connected, so auto-connect can reopen it. */
    var lastSshSession: SshProfile?
        get() = SshProfile.fromJsonString(sp.getString("ssh_last", "") ?: "")
        set(v) = sp.edit().putString("ssh_last",
            if (v == null) "" else SshProfile.toJsonString(v)).apply()

    /** Saved per-tool parameter presets, kept on this device only. */
    var paramPresets: List<ParamPreset>
        get() = ParamPreset.listFromJson(sp.getString("param_presets", "") ?: "")
        set(v) = sp.edit().putString("param_presets", ParamPreset.listToJson(v)).apply()

    /** Saved run history (most recent first), kept on this device only. */
    var history: List<HistoryEntry>
        get() = HistoryEntry.listFromJson(sp.getString("run_history", "") ?: "")
        set(v) = sp.edit().putString("run_history",
            HistoryEntry.listToJson(v.take(HistoryEntry.MAX_ENTRIES))).apply()

    /** The accumulating network map: hosts learned across tool runs this session. */
    var networkHosts: List<NetworkHost>
        get() = NetworkHost.listFromJson(sp.getString("network_hosts", "") ?: "")
        set(v) = sp.edit().putString("network_hosts", NetworkHost.listToJson(v)).apply()

    /** Pinned tool ids, shown in a Favorites group at the top of the home grid. */
    var favorites: List<String>
        get() = (sp.getString("favorites", "") ?: "")
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("favorites", v.joinToString(",")).apply()

    /** Recently opened tool ids, most recent first (capped), for quick re-access. */
    var recents: List<String>
        get() = (sp.getString("recents", "") ?: "")
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("recents", v.take(RECENTS_CAP).joinToString(",")).apply()

    var baseUrl: String
        get() = sp.getString("base_url", DEFAULT_URL) ?: DEFAULT_URL
        set(v) = sp.edit().putString("base_url", v.trim().trimEnd('/')).apply()

    /** Last host/IP list used by Latency Watch, so a new run prefills them. */
    var latencyTargets: List<String>
        get() = (sp.getString("latency_targets", "") ?: "")
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("latency_targets", v.joinToString(",")).apply()

    /** Last Latency Watch interval, in milliseconds. */
    var latencyIntervalMs: Long
        get() = sp.getLong("latency_interval_ms", 5000L)
        set(v) = sp.edit().putLong("latency_interval_ms", v).apply()

    /** 0 = dark, 1 = light, 2 = stealth. */
    var theme: Int
        get() = sp.getInt("theme", 0)
        set(v) = sp.edit().putInt("theme", v).apply()

    /** true = standalone native on-device engine; false = network engine (API). */
    var standalone: Boolean
        get() = sp.getBoolean("standalone", false)
        set(v) = sp.edit().putBoolean("standalone", v).apply()

    /** Anthropic API key for the on-device `assess` tool. Stored locally only. */
    var anthropicApiKey: String
        get() = sp.getString("anthropic_api_key", "") ?: ""
        set(v) = sp.edit().putString("anthropic_api_key", v.trim()).apply()

    /** Default model the `assess` tool uses when its own field is blank. */
    var assessModel: String
        get() = sp.getString("assess_model", DEFAULT_ASSESS_MODEL) ?: DEFAULT_ASSESS_MODEL
        set(v) = sp.edit().putString("assess_model", v).apply()

    /** Master switch for the AI features (Ask bar, Explain, AI Assess). On by default. */
    var aiEnabled: Boolean
        get() = sp.getBoolean("ai_enabled", true)
        set(v) = sp.edit().putBoolean("ai_enabled", v).apply()

    /** Whether the first-run "start here" card on the home grid has been dismissed. */
    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) = sp.edit().putBoolean("onboarded", v).apply()

    companion object {
        // Engine running in Termux on this device listens here by default.
        const val DEFAULT_URL = "http://127.0.0.1:8787"
        const val DEFAULT_ASSESS_MODEL = "claude-haiku-5-5"
        const val RECENTS_CAP = 6
    }
}
