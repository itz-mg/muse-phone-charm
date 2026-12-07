package dev.cameronpak.muser1

import android.content.Context
import android.content.SharedPreferences
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Home Assistant REST integration.
 *
 * The UI always renders confirmed state from /api/states. Commands use explicit
 * turn_on/turn_off services (never toggle), then the screen refreshes the state.
 */
class HomeAssistant(context: Context) {
    private val preferences: SharedPreferences =
        context.getSharedPreferences("home_assistant", Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder()
        .callTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    var url: String?
        get() = preferences.getString("ha_url", null)
        set(value) { preferences.edit().putString("ha_url", value).apply() }

    var token: String?
        get() = preferences.getString("ha_token", null)
        set(value) { preferences.edit().putString("ha_token", value).apply() }

    val isSignedIn: Boolean
        get() = !url.isNullOrBlank() && !token.isNullOrBlank()

    val selectedEntityIds: Set<String>
        get() = preferences.getStringSet("selected_entity_ids", emptySet())?.toSet() ?: emptySet()

    fun saveSelectedEntities(ids: Set<String>) {
        preferences.edit().putStringSet("selected_entity_ids", ids.toSet()).apply()
    }

    fun signIn(url: String, token: String) {
        this.url = url.trim().trimEnd('/')
        this.token = token.trim()
    }

    fun signOut() {
        url = null
        token = null
        saveSelectedEntities(emptySet())
    }

    private fun request(path: String, method: String = "GET", body: String? = null): Request {
        val base = url?.trimEnd('/') ?: throw IllegalStateException("Home Assistant URL is missing")
        val parsed = android.net.Uri.parse(base)
        val scheme = parsed.scheme?.lowercase()
        val host = parsed.host?.lowercase().orEmpty()
        val secondOctet = host.split(".").getOrNull(1)?.toIntOrNull()
        val privateHost = host == "localhost" || host == "127.0.0.1" || host.startsWith("127.") ||
            host.endsWith(".local") || host.startsWith("10.") || host.startsWith("192.168.") ||
            (host.startsWith("172.") && secondOctet?.let { it in 16..31 } == true)
        require(scheme == "https" || (scheme == "http" && privateHost)) {
            "Use HTTPS, or HTTP only for a trusted local Home Assistant address."
        }
        val accessToken = token?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Home Assistant token is missing")
        val builder = Request.Builder()
            .url("$base$path")
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
        when (method) {
            "POST" -> builder.post((body ?: "{}").toRequestBody("application/json".toMediaType()))
            "PUT" -> builder.put((body ?: "{}").toRequestBody("application/json".toMediaType()))
        }
        return builder.build()
    }

    fun testConnection(callback: (Result<Unit>) -> Unit) {
        if (!isSignedIn) {
            callback(Result.failure(IllegalStateException("Sign in to Home Assistant first")))
            return
        }
        val call = try { client.newCall(request("/api/")) } catch (error: Exception) {
            callback(Result.failure(error))
            return
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = callback(Result.failure(e))
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (it.isSuccessful) callback(Result.success(Unit))
                    else callback(Result.failure(IOException("Home Assistant returned HTTP ${it.code}")))
                }
            }
        })
    }

    /** Fetches the authoritative current state of every entity supported by the phone UI. */
    fun getStates(callback: (Result<List<HomeAssistantEntity>>) -> Unit) {
        if (!isSignedIn) {
            callback(Result.failure(IllegalStateException("Not signed in to Home Assistant")))
            return
        }
        val call = try { client.newCall(request("/api/states")) } catch (error: Exception) {
            callback(Result.failure(error))
            return
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = callback(Result.failure(e))
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!it.isSuccessful) {
                        callback(Result.failure(IOException("Home Assistant returned HTTP ${it.code}")))
                        return
                    }
                    try {
                        val array = JSONArray(it.body?.string().orEmpty())
                        val entities = buildList {
                            for (i in 0 until array.length()) {
                                val obj = array.getJSONObject(i)
                                val entity = HomeAssistantEntity.fromJson(obj)
                                if (entity.isSelectable) add(entity)
                            }
                        }.sortedWith(compareBy<HomeAssistantEntity>({ it.name.lowercase() }, { it.id }))
                        callback(Result.success(entities))
                    } catch (error: Exception) {
                        callback(Result.failure(error))
                    }
                }
            }
        })
    }

    /**
     * Execute an explicit state command. desiredOn is null for one-shot actions
     * such as automations, scenes, scripts and button entities.
     */
    fun controlEntity(entityId: String, desiredOn: Boolean?, callback: (Result<Unit>) -> Unit) {
        if (!isSignedIn) {
            callback(Result.failure(IllegalStateException("Not signed in to Home Assistant")))
            return
        }
        val domain = entityId.substringBefore('.')
        val service = when (domain) {
            "scene" -> "scene/turn_on"
            "automation" -> if (desiredOn == null) "automation/trigger" else if (desiredOn) "automation/turn_on" else "automation/turn_off"
            "script" -> "script/turn_on"
            "button", "input_button" -> "$domain/press"
            "cover" -> if (desiredOn == true) "cover/open_cover" else "cover/close_cover"
            "lock" -> if (desiredOn == true) "lock/unlock" else "lock/lock"
            "media_player" -> if (desiredOn == true) "media_player/media_play" else "media_player/media_pause"
            "climate" -> if (desiredOn == true) "climate/turn_on" else "climate/turn_off"
            "vacuum" -> if (desiredOn == true) "vacuum/start" else "vacuum/return_to_base"
            "fan", "humidifier", "light", "switch", "input_boolean", "siren", "water_heater", "remote" ->
                if (desiredOn == true) "$domain/turn_on" else "$domain/turn_off"
            else -> {
                callback(Result.failure(IllegalArgumentException("Unsupported Home Assistant entity: $entityId")))
                return
            }
        }
        val body = JSONObject().put("entity_id", entityId).toString()
        val call = try { client.newCall(request("/api/services/$service", "POST", body)) } catch (error: Exception) {
            callback(Result.failure(error))
            return
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = callback(Result.failure(e))
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (it.isSuccessful) callback(Result.success(Unit))
                    else callback(Result.failure(IOException("Home Assistant returned HTTP ${it.code}")))
                }
            }
        })
    }
}

data class HomeAssistantEntity(
    val id: String,
    val state: String,
    val name: String,
    val attributes: JSONObject?
) {
    val domain: String get() = id.substringBefore('.')

    val isSelectable: Boolean
        get() = domain in setOf(
            "light", "switch", "fan", "cover", "climate", "media_player", "lock",
            "input_boolean", "script", "automation", "scene", "button", "input_button", "vacuum",
            "humidifier", "siren", "water_heater", "remote"
        )

    /** Entities with a two-state control get a switch; automations/scenes are Run actions. */
    val hasSwitch: Boolean
        get() = domain in setOf(
            "light", "switch", "fan", "cover", "climate", "media_player", "lock",
            "input_boolean", "humidifier", "siren", "water_heater", "remote", "vacuum", "automation"
        )

    val desiredOn: Boolean
        get() = when (domain) {
            "lock" -> state == "unlocked"
            "cover" -> state in setOf("open", "opening")
            "media_player" -> state in setOf("on", "playing", "paused", "buffering")
            "climate" -> state !in setOf("off", "unknown", "unavailable")
            "vacuum" -> state in setOf("cleaning", "returning", "paused")
            else -> state in setOf("on", "open", "opening", "playing", "unlocked")
        }

    val displayState: String
        get() = when (state) {
            "on" -> if (domain == "automation") "Enabled" else "On"
            "off" -> if (domain == "automation") "Disabled" else "Off"
            "unknown" -> "Unknown"
            "unavailable" -> "Unavailable"
            else -> state.replace('_', ' ').replaceFirstChar { it.uppercase() }
        }

    val icon: String
        get() = when (domain) {
            "light" -> "☼"
            "switch" -> "⏻"
            "fan" -> "✣"
            "cover" -> "▤"
            "climate" -> "♨"
            "media_player" -> "♫"
            "lock" -> "⌑"
            "input_boolean" -> "◉"
            "script" -> "⌘"
            "automation" -> "↗"
            "input_button" -> "●"
            "scene" -> "◈"
            "button" -> "●"
            "vacuum" -> "⌁"
            "humidifier" -> "≋"
            "siren" -> "♢"
            "water_heater" -> "♨"
            "remote" -> "⌁"
            else -> "•"
        }

    companion object {
        fun fromJson(obj: JSONObject): HomeAssistantEntity {
            val id = obj.getString("entity_id")
            val attributes = obj.optJSONObject("attributes")
            val friendlyName = attributes?.optString("friendly_name")?.takeIf { it.isNotBlank() && it != "null" }
            return HomeAssistantEntity(
                id = id,
                state = obj.optString("state", "unknown"),
                name = friendlyName ?: id,
                attributes = attributes
            )
        }
    }
}
