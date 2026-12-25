package com.touchpadmapper.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import com.touchpadmapper.model.MappingProfile

class ProfileRepository(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    fun loadProfiles(): MutableList<MappingProfile> {
        val raw = prefs.getString(KEY_PROFILES, null)
        if (raw.isNullOrBlank()) {
            val defaults = mutableListOf(MappingProfile.createDefault3DActionPreset())
            saveProfiles(defaults)
            setActiveProfileId(defaults.first().id)
            return defaults
        }
        return try {
            val type = object : TypeToken<MutableList<MappingProfile>>() {}.type
            val list: MutableList<MappingProfile> = gson.fromJson(raw, type) ?: mutableListOf()
            if (list.isEmpty()) {
                val preset = MappingProfile.createDefault3DActionPreset()
                list.add(preset)
                saveProfiles(list)
                setActiveProfileId(preset.id)
            }
            list
        } catch (_: Exception) {
            val defaults = mutableListOf(MappingProfile.createDefault3DActionPreset())
            saveProfiles(defaults)
            setActiveProfileId(defaults.first().id)
            defaults
        }
    }

    fun saveProfiles(profiles: List<MappingProfile>) {
        prefs.edit().putString(KEY_PROFILES, gson.toJson(profiles)).apply()
    }

    fun getActiveProfile(): MappingProfile {
        val profiles = loadProfiles()
        val activeId = prefs.getString(KEY_ACTIVE_ID, null)
        return profiles.firstOrNull { it.id == activeId } ?: profiles.first()
    }

    fun setActiveProfileId(id: String) {
        prefs.edit().putString(KEY_ACTIVE_ID, id).apply()
    }

    fun saveProfile(updated: MappingProfile) {
        val profiles = loadProfiles()
        val idx = profiles.indexOfFirst { it.id == updated.id }
        if (idx >= 0) {
            profiles[idx] = updated
        } else {
            profiles.add(updated)
        }
        saveProfiles(profiles)
    }

    fun deleteProfile(id: String): MutableList<MappingProfile> {
        val profiles = loadProfiles()
        if (profiles.size <= 1) return profiles
        profiles.removeAll { it.id == id }
        saveProfiles(profiles)
        if (prefs.getString(KEY_ACTIVE_ID, null) == id) {
            setActiveProfileId(profiles.first().id)
        }
        return profiles
    }

    fun toJson(profile: MappingProfile): String = gson.toJson(profile)

    fun fromJson(json: String): MappingProfile? {
        return try {
            gson.fromJson(json, MappingProfile::class.java)
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val PREFS_NAME = "touchpad_mapper_profiles"
        private const val KEY_PROFILES = "profiles_json"
        private const val KEY_ACTIVE_ID = "active_profile_id"
    }
}
