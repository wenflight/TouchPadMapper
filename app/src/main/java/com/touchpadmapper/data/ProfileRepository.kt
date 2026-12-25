package com.touchpadmapper.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import com.touchpadmapper.model.DeviceBinding
import com.touchpadmapper.model.GameEntry
import com.touchpadmapper.model.MappingProfile

class ProfileRepository(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    // region Profiles

    fun loadProfiles(): MutableList<MappingProfile> {
        val raw = prefs.getString(KEY_PROFILES, null)
        if (raw.isNullOrBlank()) {
            val defaults = mutableListOf(
                MappingProfile.createDefault3DActionPreset(),
                MappingProfile.createDefaultKeyboardMousePreset()
            )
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
            val defaults = mutableListOf(
                MappingProfile.createDefault3DActionPreset(),
                MappingProfile.createDefaultKeyboardMousePreset()
            )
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

    fun getProfileById(id: String?): MappingProfile? {
        if (id.isNullOrBlank()) return null
        return loadProfiles().firstOrNull { it.id == id }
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

    fun cloneProfile(
        source: MappingProfile,
        newName: String,
        gamePackageName: String? = null,
        deviceTag: String? = null
    ): MappingProfile {
        val copy = source.deepCopy(
            newName = newName,
            newGamePackageName = gamePackageName,
            newDeviceTag = deviceTag
        )
        saveProfile(copy)
        return copy
    }

    fun deleteProfile(id: String): MutableList<MappingProfile> {
        val profiles = loadProfiles()
        if (profiles.size <= 1) return profiles
        profiles.removeAll { it.id == id }
        saveProfiles(profiles)
        if (prefs.getString(KEY_ACTIVE_ID, null) == id) {
            setActiveProfileId(profiles.first().id)
        }

        // Clean up references inside game library
        val games = loadGames()
        var gamesChanged = false
        for (game in games) {
            if (game.profileIds.removeAll { it == id }) gamesChanged = true
            if (game.deviceBindings.removeAll { it.profileId == id }) gamesChanged = true
            if (game.defaultProfileId == id) {
                game.defaultProfileId = game.profileIds.firstOrNull()
                gamesChanged = true
            }
        }
        if (gamesChanged) {
            saveGames(games)
        }
        return profiles
    }

    fun toJson(profile: MappingProfile): String = gson.toJson(profile)

    // endregion

    // region Games & Device Memory

    fun loadGames(): MutableList<GameEntry> {
        val raw = prefs.getString(KEY_GAMES, null)
        if (raw.isNullOrBlank()) return mutableListOf()
        return try {
            val type = object : TypeToken<MutableList<GameEntry>>() {}.type
            val list: MutableList<GameEntry> = gson.fromJson(raw, type) ?: mutableListOf()
            list.sortedByDescending { it.lastLaunchedAt }.toMutableList()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun saveGames(games: List<GameEntry>) {
        prefs.edit().putString(KEY_GAMES, gson.toJson(games)).apply()
    }

    fun getGame(packageName: String?): GameEntry? {
        if (packageName.isNullOrBlank()) return null
        return loadGames().firstOrNull { it.packageName == packageName }
    }

    fun saveGame(updated: GameEntry) {
        val games = loadGames()
        val idx = games.indexOfFirst { it.packageName == updated.packageName }
        if (idx >= 0) {
            games[idx] = updated
        } else {
            games.add(0, updated)
        }
        saveGames(games)
    }

    fun removeGame(packageName: String) {
        val games = loadGames()
        games.removeAll { it.packageName == packageName }
        saveGames(games)
        if (getActiveGamePackage() == packageName) {
            setActiveGamePackage(games.firstOrNull()?.packageName)
        }
    }

    fun getActiveGamePackage(): String? = prefs.getString(KEY_ACTIVE_GAME_PKG, null)

    fun setActiveGamePackage(packageName: String?) {
        prefs.edit().apply {
            if (packageName.isNullOrBlank()) remove(KEY_ACTIVE_GAME_PKG)
            else putString(KEY_ACTIVE_GAME_PKG, packageName)
        }.apply()
    }

    fun getActiveGame(): GameEntry? = getGame(getActiveGamePackage())

    fun attachProfileToGame(packageName: String, profileId: String, setAsDefault: Boolean = false) {
        val game = getGame(packageName) ?: return
        if (!game.profileIds.contains(profileId)) {
            game.profileIds.add(profileId)
        }
        if (setAsDefault || game.defaultProfileId.isNullOrBlank()) {
            game.defaultProfileId = profileId
        }
        saveGame(game)

        val profile = getProfileById(profileId)
        if (profile != null && profile.gamePackageName.isNullOrBlank()) {
            profile.gamePackageName = packageName
            saveProfile(profile)
        }
    }

    fun bindProfileToGameDevice(
        packageName: String,
        deviceKey: String,
        deviceLabel: String,
        screenKey: String,
        profileId: String
    ) {
        val game = getGame(packageName) ?: return
        if (!game.profileIds.contains(profileId)) {
            game.profileIds.add(profileId)
        }
        if (game.defaultProfileId.isNullOrBlank()) {
            game.defaultProfileId = profileId
        }
        val existingIdx = game.deviceBindings.indexOfFirst { it.deviceKey == deviceKey }
        if (existingIdx >= 0) {
            game.deviceBindings[existingIdx].deviceLabel = deviceLabel
            game.deviceBindings[existingIdx].profileId = profileId
            game.deviceBindings[existingIdx].screenKey = screenKey
        } else {
            game.deviceBindings.add(
                DeviceBinding(
                    deviceKey = deviceKey,
                    deviceLabel = deviceLabel,
                    profileId = profileId,
                    screenKey = screenKey
                )
            )
        }
        saveGame(game)

        val profile = getProfileById(profileId)
        if (profile != null) {
            if (profile.gamePackageName.isNullOrBlank()) {
                profile.gamePackageName = packageName
            }
            profile.deviceTag = deviceLabel
            saveProfile(profile)
        }
    }

    fun removeGameDeviceBinding(packageName: String, deviceKey: String) {
        val game = getGame(packageName) ?: return
        game.deviceBindings.removeAll { it.deviceKey == deviceKey }
        saveGame(game)
    }

    fun getProfilesForGame(game: GameEntry): List<MappingProfile> {
        val all = loadProfiles()
        val byId = all.associateBy { it.id }
        val result = mutableListOf<MappingProfile>()
        val seen = mutableSetOf<String>()

        for (id in game.profileIds) {
            val p = byId[id]
            if (p != null && seen.add(p.id)) {
                result.add(p)
            }
        }
        for (binding in game.deviceBindings) {
            val p = byId[binding.profileId]
            if (p != null && seen.add(p.id)) {
                result.add(p)
            }
        }
        for (p in all) {
            if (p.gamePackageName == game.packageName && seen.add(p.id)) {
                result.add(p)
            }
        }
        return result
    }

    fun resolveBindingForGame(
        game: GameEntry,
        currentDeviceKey: String,
        currentScreenKey: String
    ): Pair<MappingProfile, String>? {
        val all = loadProfiles().associateBy { it.id }

        // 1. Exact screen + controller match
        val exact = game.deviceBindings.firstOrNull {
            it.deviceKey == currentDeviceKey && all.containsKey(it.profileId)
        }
        if (exact != null) {
            return all[exact.profileId]!! to "命中设备记忆：${exact.deviceLabel}"
        }

        // 2. Generic external screen + same controller match (e.g. ext|gamesir_x5 matching ext:1920x1080|gamesir_x5)
        val inputPart = currentDeviceKey.substringAfter('|', missingDelimiterValue = "default")
        if (currentScreenKey.startsWith("ext")) {
            val genericExtExact = game.deviceBindings.firstOrNull {
                it.deviceKey == "ext|$inputPart" && all.containsKey(it.profileId)
            }
            if (genericExtExact != null) {
                return all[genericExtExact.profileId]!! to "命中副屏设备记忆：${genericExtExact.deviceLabel}"
            }
        }

        // 3. Screen-only fallback (e.g. main|* or ext:1920x1080|*)
        val screenWildcardKey = "$currentScreenKey|*"
        val screenWildcard = game.deviceBindings.firstOrNull {
            it.deviceKey == screenWildcardKey && all.containsKey(it.profileId)
        }
        if (screenWildcard != null) {
            return all[screenWildcard.profileId]!! to "命中屏幕记忆：${screenWildcard.deviceLabel}"
        }

        // 4. Generic external screen wildcard (ext|*)
        if (currentScreenKey.startsWith("ext")) {
            val genericExtWildcard = game.deviceBindings.firstOrNull {
                it.deviceKey == "ext|*" && all.containsKey(it.profileId)
            }
            if (genericExtWildcard != null) {
                return all[genericExtWildcard.profileId]!! to "命中副屏记忆：${genericExtWildcard.deviceLabel}"
            }
        }

        // 5. Any binding on the same screenKey
        val sameScreen = game.deviceBindings.firstOrNull {
            it.screenKey == currentScreenKey && all.containsKey(it.profileId)
        }
        if (sameScreen != null) {
            return all[sameScreen.profileId]!! to "同屏记忆：${sameScreen.deviceLabel}"
        }

        // 6. Game default profile
        val defId = game.defaultProfileId
        if (!defId.isNullOrBlank() && all.containsKey(defId)) {
            return all[defId]!! to "游戏默认配置"
        }

        // 7. First profile attached to the game
        for (pid in game.profileIds) {
            val p = all[pid]
            if (p != null) {
                return p to "游戏关联配置"
            }
        }

        return null
    }

    fun describeProfileMemories(profileId: String): List<String> {
        val games = loadGames()
        val lines = mutableListOf<String>()
        for (game in games) {
            val bindings = game.deviceBindings.filter { it.profileId == profileId }
            if (bindings.isNotEmpty()) {
                for (b in bindings) {
                    lines.add("${game.appName} @ ${b.deviceLabel}")
                }
            } else if (game.defaultProfileId == profileId) {
                lines.add("${game.appName}（默认）")
            } else if (game.profileIds.contains(profileId)) {
                lines.add(game.appName)
            }
        }
        return lines
    }

    // endregion

    companion object {
        private const val PREFS_NAME = "touchpad_mapper_profiles"
        private const val KEY_PROFILES = "profiles_json"
        private const val KEY_ACTIVE_ID = "active_profile_id"
        private const val KEY_GAMES = "games_json"
        private const val KEY_ACTIVE_GAME_PKG = "active_game_pkg"
    }
}
