package com.kaaldhwani.antar

import android.content.Context
import androidx.core.content.edit
import com.kaaldhwani.antar.engine.Engine
import com.kaaldhwani.antar.models.ModelProfile

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("antar", Context.MODE_PRIVATE)

    var modelId: String?
        get() = prefs.getString("model", null)
        set(value) = prefs.edit { putString("model", value) }

    /** The chosen profile's name for a model or, without one, for the phone; null is the built-in one. */
    fun profile(model: ModelProfile?): String? = prefs.getString(key(model), null)

    fun chooseProfile(model: ModelProfile?, name: String?) = prefs.edit { putString(key(model), name) }

    private fun key(model: ModelProfile?) = "profile.${model?.id ?: "phone"}"

    /**
     * Antar 1.0 brings what the full test found for this phone in its own profiles, so it starts with those, once.
     * Uploaded ones stay in the list; what was chosen by hand stays chosen, except for the engine. Returns the names of those that were in use.
     */
    fun startWithBuiltIn(): List<String> {
        if (prefs.getInt("built_in_since", 0) >= 1) return emptyList()
        val chosen = prefs.all.filter { (key, value) -> key.startsWith("profile.") && value is String }
        prefs.edit(commit = true) {
            chosen.keys.forEach(::remove)
            // Chosen among other engines than there are now.
            prefs.all.keys.filter { it.startsWith("own/") && it.endsWith("/engine") }.forEach(::remove)
            remove("engine")
            remove("extra_cache")
            putInt("built_in_since", 1)
        }
        return chosen.values.map { "$it" }
    }

    /** Whether the files with the engine's memory of a chat were proven right on this phone; see StateTrust. */
    var stateTrust: String?
        get() = prefs.getString("state_trust", null)
        set(value) = prefs.edit(commit = true) { putString("state_trust", value) }

    /** Off until the person turns it on. */
    var internet: Boolean
        get() = prefs.getBoolean("internet", false)
        set(value) = prefs.edit { putBoolean("internet", value) }

    /** The person's own key for web search. It goes only to the search service, and never into a report. */
    var searchKey: String?
        get() = prefs.getString("search_key", null)
        set(value) = prefs.edit { putString("search_key", value) }

    /** How long new chats think: a level's id, or null for not at all. */
    var thinking: String?
        get() = prefs.getString("thinking", null)
        set(value) = prefs.edit { putString("thinking", value) }

    var style: String?
        get() = prefs.getString("style", null)
        set(value) = prefs.edit { putString("style", value) }

    /** How the person wants every answer, in their own words. */
    var wishes: String
        get() = prefs.getString("wishes", null).orEmpty()
        set(value) = prefs.edit { putString("wishes", value) }

    /** Tokens a chat may hold, if the model offers a choice; 0 is its usual. */
    var context: Int
        get() = prefs.getInt("context", 0)
        set(value) = prefs.edit { putInt("context", value) }

    /** The engine that the full test found better on this phone. Null until it has run to its end. */
    var engine: Engine?
        get() = Engine.entries.find { it.name == prefs.getString("engine", null) }
        set(value) = prefs.edit { putString("engine", value?.name) }

    /** The person's own choices on the Controls page, by control: those for [model], for the phone and for the app. */
    fun own(model: ModelProfile): Map<String, String> = prefs.all.mapNotNull { (key, value) ->
        val id = listOf(ownKey(null), ownKey(model)).firstNotNullOfOrNull { start ->
            key.removePrefix(start).takeIf { it != key }
        }
        if (id != null && value is String) id to value else null
    }.toMap()

    /** [model]: the one the choice is for, or null when it is for the phone or the app. Null takes the choice back. */
    fun setOwn(model: ModelProfile?, control: String, value: String?) =
        prefs.edit { if (value == null) remove(ownKey(model) + control) else putString(ownKey(model) + control, value) }

    private fun ownKey(model: ModelProfile?) = "own/${model?.id.orEmpty()}/"

    var allowMobileData: Boolean
        get() = prefs.getBoolean("mobile", false)
        set(value) = prefs.edit { putBoolean("mobile", value) }

    /** Expert cache on top of the plan, earned by replies that left memory to spare. */
    var extraCacheMb: Int
        get() = prefs.getInt("extra_cache", 0)
        set(value) = prefs.edit { putInt("extra_cache", value) }
}
