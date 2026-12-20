package com.example.learnitall.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Profiles: seven shelf profiles ship as defaults (mockup page 3), plus
 * user-added profiles. The active profile drives shelf filtering, My Shelf
 * and per-profile progress.
 */
class ProfileStore(context: Context) {

    private val prefs = context.getSharedPreferences("wondershelf_profiles", Context.MODE_PRIVATE)
    private val content = ContentRepository

    var activeId: String
        get() = prefs.getString(KEY_ACTIVE, "") ?: ""
        private set(value) = prefs.edit().putString(KEY_ACTIVE, value).apply()

    var profiles: List<Profile> = emptyList()
        private set

    init {
        load()
    }

    fun active(): Profile =
        profiles.firstOrNull { it.id == activeId } ?: profiles.first()

    fun byId(id: String): Profile? = profiles.firstOrNull { it.id == id }

    fun byShelf(shelfId: String): Profile? = profiles.firstOrNull { it.id == shelfId }

    fun reload() = load()

    private fun load() {
        val stored = prefs.getString(KEY_LIST, null)
        val list = if (stored == null) defaults() else parse(stored)
        profiles = list
        if (list.none { it.id == activeId }) {
            activeId = list.first().id
        }
    }

    fun setActive(profile: Profile) {
        activeId = profile.id
    }

    fun addCustom(name: String, age: Int, language: String, pin: String?): Profile {
        val stage = content.stageForAge(age)
        val shelf = content.shelves.firstOrNull { it.stage == stage } ?: content.shelves.first()
        val profile = Profile(
            id = "p${System.currentTimeMillis()}",
            name = name.trim().ifEmpty { "Learner" },
            letter = name.trim().take(1).uppercase().ifEmpty { "L" },
            age = age,
            stage = stage,
            language = language.trim().uppercase().ifEmpty { "EN" },
            secondLanguage = null,
            pin = pin?.takeIf { it.isNotBlank() },
            custom = true,
        )
        profiles = profiles + profile
        save()
        activeId = profile.id
        return profile
    }

    /** Set / clear a PIN on a shelf profile (grown-ups guard teen/adult shelves). */
    fun setPin(profileId: String, pin: String?) {
        val updated = profiles.map {
            if (it.id == profileId) it.copy(pin = pin?.takeIf { p -> p.isNotBlank() }) else it
        }
        profiles = updated
        save()
    }

    /** One default profile per shelf — the seven doors of the age picker. */
    private fun defaults(): List<Profile> = content.shelves.map { shelf ->
        Profile(
            id = shelf.id,
            name = shelf.profileName,
            letter = shelf.profileLetter,
            age = shelf.ageMin,
            stage = shelf.stage,
            language = "EN",
            secondLanguage = "ES",
            pin = null,
            custom = false,
        )
    }

    private fun save() {
        val array = JSONArray()
        for (p in profiles) {
            array.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("letter", p.letter)
                    .put("age", p.age)
                    .put("stage", p.stage)
                    .put("language", p.language)
                    .put("secondLanguage", p.secondLanguage ?: JSONObject.NULL)
                    .put("pin", p.pin ?: JSONObject.NULL)
                    .put("custom", p.custom)
            )
        }
        prefs.edit().putString(KEY_LIST, array.toString()).apply()
    }

    private fun parse(json: String): List<Profile> {
        val array = JSONArray(json)
        val list = mutableListOf<Profile>()
        for (i in 0 until array.length()) {
            val o = array.getJSONObject(i)
            val second = o.optString("secondLanguage").ifEmpty { null }
            val pin = o.optString("pin").ifEmpty { null }
            list.add(
                Profile(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    letter = o.getString("letter"),
                    age = o.getInt("age"),
                    stage = o.getInt("stage"),
                    language = o.getString("language"),
                    secondLanguage = second,
                    pin = pin,
                    custom = o.optBoolean("custom", false),
                )
            )
        }
        return list.ifEmpty { defaults() }
    }

    companion object {
        private const val KEY_LIST = "list"
        private const val KEY_ACTIVE = "active"
    }
}
