package app.foldervision.tablet

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import org.json.JSONArray

/** Een scherm dat te smal is om mappen en foto's naast elkaar te zetten. */
val Context.isPhone get() = resources.configuration.smallestScreenWidthDp < 600

/** Bewaart je keuzes, enkel op het toestel zelf. */
class Settings private constructor(private val prefs: SharedPreferences, private val phone: Boolean, private var pane: String) {
    constructor(context: Context) : this(context.getSharedPreferences("settings", Context.MODE_PRIVATE), context.isPhone, "")

    /** De instellingen van het tweede venster. De map en de weergave zijn apart, de rest is gedeeld. */
    fun second() = Settings(prefs, phone, "second.")

    fun copyPaneFrom(other: Settings) = prefs.edit {
        val all = prefs.all
        paneKeys.forEach { key ->
            when (val value = all[other.pane + key]) {
                is String -> putString(pane + key, value)
                is Boolean -> putBoolean(pane + key, value)
                is Int -> putInt(pane + key, value)
                is Float -> putFloat(pane + key, value)
                is Set<*> -> putStringSet(pane + key, value.filterIsInstance<String>().toSet())
                else -> remove(pane + key)
            }
        }
    }

    /** Van twee vensters blijft enkel dit over. */
    fun becomeFirst() {
        if (pane.isEmpty()) return
        Settings(prefs, phone, "").copyPaneFrom(this)
        pane = ""
    }

    var split: Boolean
        get() = prefs.getBoolean("split", false)
        set(value) = prefs.edit { putBoolean("split", value) }

    var splitFraction: Float
        get() = prefs.getFloat("splitFraction", 0.5f)
        set(value) = prefs.edit { putFloat("splitFraction", value) }

    var favorites: List<String>
        get() = JSONArray(prefs.getString("favorites", "[]")).let { array ->
            List(array.length()) { array.getString(it) }
        }
        set(value) = prefs.edit { putString("favorites", JSONArray(value).toString()) }

    var root: String?
        get() = prefs.getString(pane + "root", null)
        set(value) = prefs.edit { putString(pane + "root", value) }

    var selected: String?
        get() = prefs.getString(pane + "selected", null)
        set(value) = prefs.edit { putString(pane + "selected", value) }

    var sidebarWidth: Float
        get() = prefs.getFloat(pane + "sidebarWidth", 320f)
        set(value) = prefs.edit { putFloat(pane + "sidebarWidth", value) }

    var splitSidebarWidth: Float
        get() = prefs.getFloat(pane + "splitSidebarWidth", 240f)
        set(value) = prefs.edit { putFloat(pane + "splitSidebarWidth", value) }

    var thumbnailSize: Int
        get() = prefs.getInt(pane + "thumbnailSize", if (phone) 120 else 200)
        set(value) = prefs.edit { putInt(pane + "thumbnailSize", value) }

    var listView: Boolean
        get() = prefs.getBoolean(pane + "listView", false)
        set(value) = prefs.edit { putBoolean(pane + "listView", value) }

    /** Of ook bestanden die geen foto of video zijn getoond worden, als Android ze laat zien. */
    var showOthers: Boolean
        get() = prefs.getBoolean(pane + "showOthers", true)
        set(value) = prefs.edit { putBoolean(pane + "showOthers", value) }

    var columns: Set<DetailColumn>
        get() = prefs.getStringSet(pane + "columns", null)
            ?.let { names -> DetailColumn.entries.filter { it.name in names }.toSet() + DetailColumn.Name }
            // Wie de kolommen koos voor er sterren waren, krijgt die kolom er gewoon bij.
            ?.let { if (prefs.getBoolean(pane + "ratingColumnKnown", false)) it else it + DetailColumn.Rating }
            ?: DetailColumn.defaultVisible
        set(value) = prefs.edit {
            putStringSet(pane + "columns", value.map { it.name }.toSet())
            putBoolean(pane + "ratingColumnKnown", true)
        }

    /** De vraag om zonder bevestiging sterren te geven, stellen we één keer. */
    var manageMediaAsked: Boolean
        get() = prefs.getBoolean("manageMediaAsked", false)
        set(value) = prefs.edit { putBoolean("manageMediaAsked", value) }

    /** Hoelang elke foto blijft staan in de diavoorstelling, in seconden. */
    var slideSeconds: Int
        get() = prefs.getInt("slideSeconds", 5)
        set(value) = prefs.edit { putInt("slideSeconds", value) }

    var slideShuffle: Boolean
        get() = prefs.getBoolean("slideShuffle", false)
        set(value) = prefs.edit { putBoolean("slideShuffle", value) }

    /** Wat je de vorige keer wiste bij het delen. De eerste keer staat de locatie aangevinkt. */
    var shareRemoves: Set<Personal>
        get() = prefs.getStringSet("shareRemoves", null)?.let { names -> Personal.entries.filter { it.name in names }.toSet() }
            ?: setOf(Personal.Location)
        set(value) = prefs.edit { putStringSet("shareRemoves", value.map { it.name }.toSet()) }

    var showInfo: Boolean
        get() = prefs.getBoolean(pane + "showInfo", false)
        set(value) = prefs.edit { putBoolean(pane + "showInfo", value) }

    var sortOrder: SortOrder
        get() = SortOrder(
            DetailColumn.entries.find { it.name == prefs.getString(pane + "sortColumn", null) } ?: DetailColumn.Name,
            prefs.getBoolean(pane + "sortDescending", false),
        )
        set(value) = prefs.edit {
            putString(pane + "sortColumn", value.column.name)
            putBoolean(pane + "sortDescending", value.descending)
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

        /** Wat elk venster apart onthoudt. */
        val paneKeys = listOf(
            "root", "selected", "sidebarWidth", "splitSidebarWidth", "thumbnailSize", "listView",
            "columns", "ratingColumnKnown", "sortColumn", "sortDescending",
            "showInfo", "showOthers",
        )
    }
}
