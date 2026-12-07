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
 * Home Assistant integration manager.
 * Handles authentication and control of Home Assistant entities/scenes.
 */
class HomeAssistant(context: Context) {
    private val preferences: SharedPreferences = context.getSharedPreferences("home_assistant", Context.MODE_PRIVATE)
    private val client = OkHttpClient()

    var url: String?
        get() = preferences.getString("ha_url", null)
        set(value) { preferences.edit().putString("ha_url", value).apply() }

    var token: String?
        get() = preferences.getString("ha_token", null)
        set(value) { preferences.edit().putString("ha_token", value).apply() }

    val isSignedIn: Boolean
        get() = !url.isNullOrBlank() && !token.isNullOrBlank()

    fun signIn(url: String, token: String) {
        this.url = url.trimEnd('/')
        this.token = token
    }

    fun signOut() {
        url = null
        token = null
    }

    private fun request(path: String, method: String = "GET", body: String? = null): Request {
        val requestBuilder = Request.Builder()
            .url("${url}$path")
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json")

        when (method) {
            "POST" -> requestBuilder.post((body ?: "{}").toRequestBody("application/json".toMediaType()))
            "PUT" -> requestBuilder.put((body ?: "{}").toRequestBody("application/json".toMediaType()))
        }
        return requestBuilder.build()
    }

    fun getStates(callback: (List<HomeAssistantEntity>) -> Unit) {
        if (!isSignedIn) { callback(emptyList()); return }
        client.newCall(request("/api/states")).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { callback(emptyList()) }
            override fun onResponse(call: Call, response: Response) {
                val body = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val entities = mutableListOf<HomeAssistantEntity>()
                    val array = JSONArray(body)
                    for (i in 0 until array.length()) {
                        val obj = array.getJSONObject(i)
                        entities.add(HomeAssistantEntity(
                            id = obj.getString("entity_id"),
                            state = obj.getString("state"),
                            name = obj.optJSONObject("attributes")?.optString("friendly_name") ?: obj.getString("entity_id"),
                            attributes = obj.optJSONObject("attributes")
                        ))
                    }
                    callback(entities.filter { it.isControllable })
                } else {
                    callback(emptyList())
                }
            }
        })
    }

    fun getScenes(callback: (List<HomeAssistantEntity>) -> Unit) {
        if (!isSignedIn) { callback(emptyList()); return }
        client.newCall(request("/api/states")).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { callback(emptyList()) }
            override fun onResponse(call: Call, response: Response) {
                val body = response.body?.string() ?: ""
                if (response.isSuccessful) {
                    val entities = mutableListOf<HomeAssistantEntity>()
                    val array = JSONArray(body)
                    for (i in 0 until array.length()) {
                        val obj = array.getJSONObject(i)
                        val entityId = obj.getString("entity_id")
                        if (entityId.startsWith("scene.")) {
                            entities.add(HomeAssistantEntity(
                                id = entityId,
                                state = obj.getString("state"),
                                name = obj.optJSONObject("attributes")?.optString("friendly_name") ?: entityId,
                                attributes = obj.optJSONObject("attributes")
                            ))
                        }
                    }
                    callback(entities)
                } else {
                    callback(emptyList())
                }
            }
        })
    }

    fun toggleEntity(entityId: String, callback: (Boolean) -> Unit = {}) {
        if (!isSignedIn) { callback(false); return }
        val domain = entityId.substringBefore(".")
        val service = "toggle"
        val body = JSONObject().put("entity_id", entityId).toString()
        client.newCall(request("/api/services/$domain/$service", "POST", body)).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { callback(false) }
            override fun onResponse(call: Call, response: Response) { callback(response.isSuccessful) }
        })
    }

    fun turnOn(entityId: String, callback: (Boolean) -> Unit = {}) {
        if (!isSignedIn) { callback(false); return }
        val domain = entityId.substringBefore(".")
        val body = JSONObject().put("entity_id", entityId).toString()
        client.newCall(request("/api/services/$domain/turn_on", "POST", body)).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { callback(false) }
            override fun onResponse(call: Call, response: Response) { callback(response.isSuccessful) }
        })
    }

    fun turnOff(entityId: String, callback: (Boolean) -> Unit = {}) {
        if (!isSignedIn) { callback(false); return }
        val domain = entityId.substringBefore(".")
        val body = JSONObject().put("entity_id", entityId).toString()
        client.newCall(request("/api/services/$domain/turn_off", "POST", body)).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { callback(false) }
            override fun onResponse(call: Call, response: Response) { callback(response.isSuccessful) }
        })
    }

    fun triggerScene(sceneId: String, callback: (Boolean) -> Unit = {}) {
        if (!isSignedIn) { callback(false); return }
        val body = JSONObject().put("entity_id", sceneId).toString()
        client.newCall(request("/api/services/scene/turn_on", "POST", body)).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { callback(false) }
            override fun onResponse(call: Call, response: Response) { callback(response.isSuccessful) }
        })
    }
}

data class HomeAssistantEntity(
    val id: String,
    val state: String,
    val name: String,
    val attributes: JSONObject?
) {
    val isControllable: Boolean
        get() {
            val domain = id.substringBefore(".")
            return domain in setOf("light", "switch", "fan", "cover", "climate", "media_player", "lock", "input_boolean", "script", "automation")
        }

    val isOn: Boolean
        get() = state in setOf("on", "open", "playing", "unlocked")

    val icon: String
        get() {
            val domain = id.substringBefore(".")
            return when (domain) {
                "light" -> "💡"
                "switch" -> "🔌"
                "fan" -> "🌀"
                "cover" -> "🪟"
                "climate" -> "🌡️"
                "media_player" -> "🔊"
                "lock" -> "🔒"
                "input_boolean" -> "⬜"
                "script" -> "📜"
                "automation" -> "⚙️"
                "scene" -> "🎬"
                else -> "📱"
            }
        }
}