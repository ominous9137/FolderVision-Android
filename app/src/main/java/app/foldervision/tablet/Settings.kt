package app.foldervision.tablet

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import org.json.JSONArray

/** Bewaart je keuzes, enkel op de tablet zelf. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var favorites: List<String>
        get() = JSONArray(prefs.getString("favorites", "[]")).let { array ->
            List(array.length()) { array.getString(it) }
        }
        set(value) = prefs.edit { putString("favorites", JSONArray(value).toString()) }

    var root: String?
        get() = prefs.getString("root", null)
        set(value) = prefs.edit { putString("root", value) }

    var selected: String?
        get() = prefs.getString("selected", null)
        set(value) = prefs.edit { putString("selected", value) }

    var sidebarWidth: Float
        get() = prefs.getFloat("sidebarWidth", 320f)
        set(value) = prefs.edit { putFloat("sidebarWidth", value) }

    var thumbnailSize: Int
        get() = prefs.getInt("thumbnailSize", 200)
        set(value) = prefs.edit { putInt("thumbnailSize", value) }

    var listView: Boolean
        get() = prefs.getBoolean("listView", false)
        set(value) = prefs.edit { putBoolean("listView", value) }

    var columns: Set<DetailColumn>
        get() = prefs.getStringSet("columns", null)
            ?.let { names -> DetailColumn.entries.filter { it.name in names }.toSet() + DetailColumn.Name }
            // Wie de kolommen koos voor er sterren waren, krijgt die kolom er gewoon bij.
            ?.let { if (prefs.getBoolean("ratingColumnKnown", false)) it else it + DetailColumn.Rating }
            ?: DetailColumn.defaultVisible
        set(value) = prefs.edit {
            putStringSet("columns", value.map { it.name }.toSet())
            putBoolean("ratingColumnKnown", true)
        }

    /** De vraag om zonder bevestiging sterren te geven, stellen we één keer. */
    var manageMediaAsked: Boolean
        get() = prefs.getBoolean("manageMediaAsked", false)
        set(value) = prefs.edit { putBoolean("manageMediaAsked", value) }

    var sortOrder: SortOrder
        get() = SortOrder(
            DetailColumn.entries.find { it.name == prefs.getString("sortColumn", null) } ?: DetailColumn.Name,
            prefs.getBoolean("sortDescending", false),
        )
        set(value) = prefs.edit {
            putString("sortColumn", value.column.name)
            putBoolean("sortDescending", value.descending)
        }

    var renameSettings: RenameSettings
        get() = read("renameSettings") ?: RenameSettings()
        set(value) = prefs.edit { putString("renameSettings", Json.encodeToString(value)) }

    var renamePresets: List<RenamePreset>
        get() = read("renamePresets") ?: emptyList()
        set(value) = prefs.edit { putString("renamePresets", Json.encodeToString(value)) }

    /** Namen van voor het hernoemen, per bestand in de mediabibliotheek. */
    var originalNames: Map<String, String>
        get() = read("originalNames") ?: emptyMap()
        set(value) = prefs.edit { putString("originalNames", Json.encodeToString(value)) }

    private inline fun <reified T> read(key: String): T? =
        prefs.getString(key, null)?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
