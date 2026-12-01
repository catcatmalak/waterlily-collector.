package ru.waterlily.collector

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CollectorRoute(val id: Long, val character: String, val path: String, val revelationMax: Boolean)
data class ArchiveCounts(val routes: Int, val scenes: Int, val choices: Int, val characters: Int, val pendingReview: Int)
data class CollectorEpisode(val season: Int, val episode: Int, val status: String)
data class CollectorScene(val id: Long, val key: String, val title: String, val type: String, val summary: String, val assetNote: String)
data class CollectorChoice(val id: Long, val prompt: String, val selected: String, val consequence: String, val options: List<CollectorOption>)
data class CollectorOption(val id: Long, val text: String, val consequence: String)
data class CollectorCondition(val id: Long, val text: String, val verified: Boolean)
data class CollectorCharacter(val id: Long, val name: String, val description: String)

/** Local-only archive with transactional SQLite writes and explicit version snapshots. */
class CollectorDatabase(context: Context) : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {
    private val appContext = context.applicationContext

    init { setWriteAheadLoggingEnabled(true) }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE routes (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            character_name TEXT NOT NULL,
            path_name TEXT NOT NULL CHECK(path_name IN ('Импульс','Контроль')),
            revelation_max INTEGER NOT NULL DEFAULT 1,
            created_at INTEGER NOT NULL,
            UNIQUE(character_name, path_name))""")
        db.execSQL("""CREATE TABLE episodes (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            route_id INTEGER NOT NULL REFERENCES routes(id) ON DELETE CASCADE,
            season_number INTEGER NOT NULL,
            episode_number INTEGER NOT NULL,
            status TEXT NOT NULL DEFAULT 'not_started',
            reviewed_at INTEGER,
            UNIQUE(route_id, season_number, episode_number))""")
        db.execSQL("""CREATE TABLE characters (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            name TEXT NOT NULL UNIQUE,
            description TEXT DEFAULT '')""")
        db.execSQL("""CREATE TABLE scenes (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            route_id INTEGER REFERENCES routes(id) ON DELETE SET NULL,
            season_number INTEGER NOT NULL,
            episode_number INTEGER NOT NULL,
            scene_key TEXT NOT NULL,
            title TEXT DEFAULT '',
            scene_type TEXT NOT NULL DEFAULT 'story',
            summary TEXT DEFAULT '',
            asset_note TEXT DEFAULT '',
            source_label TEXT DEFAULT '',
            created_at INTEGER NOT NULL,
            UNIQUE(route_id, season_number, episode_number, scene_key))""")
        db.execSQL("""CREATE TABLE choices (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            scene_id INTEGER NOT NULL REFERENCES scenes(id) ON DELETE CASCADE,
            prompt TEXT NOT NULL,
            selected_option TEXT DEFAULT '',
            consequence_note TEXT DEFAULT '')""")
        db.execSQL("""CREATE TABLE choice_options (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            choice_id INTEGER NOT NULL REFERENCES choices(id) ON DELETE CASCADE,
            option_text TEXT NOT NULL,
            observed_consequence TEXT DEFAULT '',
            UNIQUE(choice_id, option_text))""")
        db.execSQL("""CREATE TABLE scene_characters (
            scene_id INTEGER NOT NULL REFERENCES scenes(id) ON DELETE CASCADE,
            character_id INTEGER NOT NULL REFERENCES characters(id) ON DELETE CASCADE,
            interaction_note TEXT DEFAULT '',
            PRIMARY KEY(scene_id, character_id))""")
        db.execSQL("""CREATE TABLE scene_conditions (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            scene_id INTEGER NOT NULL REFERENCES scenes(id) ON DELETE CASCADE,
            condition_text TEXT NOT NULL,
            verified INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("""CREATE TABLE review_queue (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            route_id INTEGER REFERENCES routes(id) ON DELETE SET NULL,
            season_number INTEGER,
            episode_number INTEGER,
            screen_note TEXT NOT NULL,
            recognized_text TEXT DEFAULT '',
            proposed_choices TEXT DEFAULT '',
            resolved INTEGER NOT NULL DEFAULT 0,
            created_at INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE run_sessions (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            route_id INTEGER NOT NULL REFERENCES routes(id),
            season_number INTEGER NOT NULL,
            episode_number INTEGER NOT NULL,
            status TEXT NOT NULL,
            started_at INTEGER NOT NULL,
            finished_at INTEGER,
            user_reviewed INTEGER NOT NULL DEFAULT 0,
            report_note TEXT DEFAULT '')""")
        db.execSQL("CREATE INDEX idx_scenes_episode ON scenes(season_number, episode_number)")
        db.execSQL("CREATE INDEX idx_review_pending ON review_queue(resolved, created_at)")
        seedRoutes(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Additive migrations only. Never drop user data during an upgrade.
    }

    private fun seedRoutes(db: SQLiteDatabase) {
        val names = listOf("Деклан", "Тиффани", "Фабиан", "Луна", "Эмма", "Ксавье")
        db.beginTransaction()
        try {
            names.forEach { name ->
                listOf("Импульс", "Контроль").forEach { path ->
                    val values = ContentValues().apply {
                        put("character_name", name); put("path_name", path)
                        put("revelation_max", 1); put("created_at", System.currentTimeMillis())
                    }
                    db.insertWithOnConflict("routes", null, values, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun routes(): List<CollectorRoute> {
        val result = mutableListOf<CollectorRoute>()
        readableDatabase.rawQuery("SELECT id, character_name, path_name, revelation_max FROM routes ORDER BY character_name, path_name", null).use { c ->
            while (c.moveToNext()) result += CollectorRoute(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3) == 1)
        }
        return result
    }

    fun episodes(routeId: Long): List<CollectorEpisode> {
        val result = mutableListOf<CollectorEpisode>()
        readableDatabase.rawQuery(
            "SELECT season_number, episode_number, status FROM episodes WHERE route_id = ? ORDER BY season_number, episode_number",
            arrayOf(routeId.toString())
        ).use { c ->
            while (c.moveToNext()) result += CollectorEpisode(c.getInt(0), c.getInt(1), c.getString(2))
        }
        return result
    }

    fun scenes(routeId: Long, season: Int, episode: Int): List<CollectorScene> {
        val result = mutableListOf<CollectorScene>()
        readableDatabase.rawQuery(
            """SELECT id, scene_key, title, scene_type, summary, asset_note
               FROM scenes WHERE route_id = ? AND season_number = ? AND episode_number = ?
               ORDER BY id""".trimIndent(),
            arrayOf(routeId.toString(), season.toString(), episode.toString())
        ).use { c ->
            while (c.moveToNext()) result += CollectorScene(
                c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5)
            )
        }
        return result
    }

    fun counts(): ArchiveCounts {
        fun count(table: String, where: String = ""): Int {
            readableDatabase.rawQuery("SELECT COUNT(*) FROM $table $where", null).use { c ->
                return if (c.moveToFirst()) c.getInt(0) else 0
            }
        }
        return ArchiveCounts(count("routes"), count("scenes"), count("choices"), count("characters"), count("review_queue", "WHERE resolved = 0"))
    }

    fun addRoute(character: String, path: String): Long {
        require(character.isNotBlank())
        require(path == "Импульс" || path == "Контроль")
        val values = ContentValues().apply {
            put("character_name", character.trim()); put("path_name", path)
            put("revelation_max", 1); put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insertOrThrow("routes", null, values)
    }

    fun addCharacter(name: String, description: String = ""): Long {
        require(name.isNotBlank())
        val values = ContentValues().apply { put("name", name.trim()); put("description", description) }
        val updated = writableDatabase.update("characters", values, "name = ?", arrayOf(name.trim()))
        return if (updated > 0) {
            readableDatabase.rawQuery("SELECT id FROM characters WHERE name = ?", arrayOf(name.trim())).use { c ->
                if (c.moveToFirst()) c.getLong(0) else -1L
            }
        } else writableDatabase.insertOrThrow("characters", null, values)
    }

    fun ensureEpisode(routeId: Long, season: Int, episode: Int) {
        require(season > 0 && episode > 0)
        val values = ContentValues().apply { put("route_id", routeId); put("season_number", season); put("episode_number", episode) }
        writableDatabase.insertWithOnConflict("episodes", null, values, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun saveScene(routeId: Long?, season: Int, episode: Int, key: String, title: String, type: String, summary: String, assetNote: String): Long {
        require(season > 0 && episode > 0 && key.isNotBlank())
        val values = ContentValues().apply {
            if (routeId != null) put("route_id", routeId) else putNull("route_id")
            put("season_number", season); put("episode_number", episode); put("scene_key", key)
            put("title", title); put("scene_type", type); put("summary", summary); put("asset_note", assetNote)
            put("created_at", System.currentTimeMillis())
        }
        val where = if (routeId == null) {
            "route_id IS NULL AND season_number = ? AND episode_number = ? AND scene_key = ?"
        } else {
            "route_id = ? AND season_number = ? AND episode_number = ? AND scene_key = ?"
        }
        val args = if (routeId == null) arrayOf(season.toString(), episode.toString(), key)
            else arrayOf(routeId.toString(), season.toString(), episode.toString(), key)
        val updated = writableDatabase.update("scenes", values, where, args)
        return if (updated > 0) {
            readableDatabase.rawQuery("SELECT id FROM scenes WHERE $where", args).use { c ->
                if (c.moveToFirst()) c.getLong(0) else -1L
            }
        } else writableDatabase.insertOrThrow("scenes", null, values)
    }

    fun saveChoice(sceneId: Long, prompt: String, selectedOption: String, consequence: String): Long {
        require(prompt.isNotBlank())
        val values = ContentValues().apply {
            put("scene_id", sceneId); put("prompt", prompt)
            put("selected_option", selectedOption); put("consequence_note", consequence)
        }
        return writableDatabase.insertOrThrow("choices", null, values)
    }

    fun addChoiceOption(choiceId: Long, option: String, consequence: String = ""): Long {
        require(option.isNotBlank())
        val values = ContentValues().apply {
            put("choice_id", choiceId); put("option_text", option); put("observed_consequence", consequence)
        }
        return writableDatabase.insertWithOnConflict("choice_options", null, values, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun addSceneCondition(sceneId: Long, condition: String, verified: Boolean = false): Long {
        require(condition.isNotBlank())
        val values = ContentValues().apply {
            put("scene_id", sceneId); put("condition_text", condition); put("verified", if (verified) 1 else 0)
        }
        return writableDatabase.insertOrThrow("scene_conditions", null, values)
    }

    fun markEpisodeReviewed(routeId: Long, season: Int, episode: Int) {
        val values = ContentValues().apply { put("status", "reviewed"); put("reviewed_at", System.currentTimeMillis()) }
        writableDatabase.update("episodes", values, "route_id = ? AND season_number = ? AND episode_number = ?",
            arrayOf(routeId.toString(), season.toString(), episode.toString()))
    }

    fun addReviewItem(routeId: Long?, season: Int?, episode: Int?, screenNote: String, recognized: String, choices: String) {
        val values = ContentValues().apply {
            if (routeId != null) put("route_id", routeId) else putNull("route_id")
            if (season != null) put("season_number", season) else putNull("season_number")
            if (episode != null) put("episode_number", episode) else putNull("episode_number")
            put("screen_note", screenNote); put("recognized_text", recognized)
            put("proposed_choices", choices); put("created_at", System.currentTimeMillis())
        }
        writableDatabase.insertOrThrow("review_queue", null, values)
    }

    fun search(query: String): List<String> {
        if (query.isBlank()) return emptyList()
        val like = "%${query.trim()}%"
        val rows = mutableListOf<String>()
        readableDatabase.rawQuery(
            """SELECT 'Сцена: ' || title || ' — ' || summary FROM scenes
               WHERE title LIKE ? OR summary LIKE ? OR asset_note LIKE ?
               UNION ALL SELECT 'Персонаж: ' || name || ' — ' || description FROM characters
               WHERE name LIKE ? OR description LIKE ?
               UNION ALL SELECT 'Условие: ' || condition_text FROM scene_conditions WHERE condition_text LIKE ?
               LIMIT 200""".trimIndent(),
            arrayOf(like, like, like, like, like, like)
        ).use { c -> while (c.moveToNext()) rows += c.getString(0) }
        return rows
    }


    fun sceneChoices(sceneId: Long): List<CollectorChoice> {
        val rows = mutableListOf<CollectorChoice>()
        readableDatabase.rawQuery("SELECT id, prompt, selected_option, consequence_note FROM choices WHERE scene_id = ? ORDER BY id", arrayOf(sceneId.toString())).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val options = mutableListOf<CollectorOption>()
                readableDatabase.rawQuery("SELECT id, option_text, observed_consequence FROM choice_options WHERE choice_id = ? ORDER BY id", arrayOf(id.toString())).use { o ->
                    while (o.moveToNext()) options += CollectorOption(o.getLong(0), o.getString(1), o.getString(2))
                }
                rows += CollectorChoice(id, c.getString(1), c.getString(2), c.getString(3), options)
            }
        }
        return rows
    }

    fun sceneConditions(sceneId: Long): List<CollectorCondition> {
        val rows = mutableListOf<CollectorCondition>()
        readableDatabase.rawQuery("SELECT id, condition_text, verified FROM scene_conditions WHERE scene_id = ? ORDER BY id", arrayOf(sceneId.toString())).use { c ->
            while (c.moveToNext()) rows += CollectorCondition(c.getLong(0), c.getString(1), c.getInt(2) == 1)
        }
        return rows
    }

    fun allCharacters(): List<CollectorCharacter> {
        val rows = mutableListOf<CollectorCharacter>()
        readableDatabase.rawQuery("SELECT id, name, description FROM characters ORDER BY name", null).use { c ->
            while (c.moveToNext()) rows += CollectorCharacter(c.getLong(0), c.getString(1), c.getString(2))
        }
        return rows
    }

    fun sceneCharacters(sceneId: Long): List<CollectorCharacter> {
        val rows = mutableListOf<CollectorCharacter>()
        readableDatabase.rawQuery("""SELECT c.id, c.name, c.description FROM characters c
            INNER JOIN scene_characters sc ON sc.character_id = c.id WHERE sc.scene_id = ? ORDER BY c.name""",
            arrayOf(sceneId.toString())).use { c ->
            while (c.moveToNext()) rows += CollectorCharacter(c.getLong(0), c.getString(1), c.getString(2))
        }
        return rows
    }

    fun attachCharacter(sceneId: Long, characterId: Long, note: String = "") {
        val values = ContentValues().apply { put("scene_id", sceneId); put("character_id", characterId); put("interaction_note", note) }
        writableDatabase.insertWithOnConflict("scene_characters", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun updateScene(sceneId: Long, title: String, type: String, summary: String, assetNote: String) {
        val values = ContentValues().apply { put("title", title); put("scene_type", type); put("summary", summary); put("asset_note", assetNote) }
        writableDatabase.update("scenes", values, "id = ?", arrayOf(sceneId.toString()))
    }

    fun deleteScene(sceneId: Long) {
        writableDatabase.delete("scenes", "id = ?", arrayOf(sceneId.toString()))
    }

    fun deleteChoice(choiceId: Long) {
        writableDatabase.delete("choices", "id = ?", arrayOf(choiceId.toString()))
    }

    fun deleteCondition(conditionId: Long) {
        writableDatabase.delete("scene_conditions", "id = ?", arrayOf(conditionId.toString()))
    }

    fun markConditionVerified(conditionId: Long, verified: Boolean) {
        val values = ContentValues().apply { put("verified", if (verified) 1 else 0) }
        writableDatabase.update("scene_conditions", values, "id = ?", arrayOf(conditionId.toString()))
    }

    fun routeSceneSummaries(routeId: Long): List<String> {
        val rows = mutableListOf<String>()
        readableDatabase.rawQuery("""SELECT 'С' || season_number || ' · Э' || episode_number || ': ' || title
            FROM scenes WHERE route_id = ? ORDER BY season_number, episode_number, id""", arrayOf(routeId.toString())).use { c ->
            while (c.moveToNext()) rows += c.getString(0)
        }
        return rows
    }

    fun createSnapshot(): File? = runCatching {
        writableDatabase.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { }
        val source = appContext.getDatabasePath(DB_NAME)
        if (!source.exists()) return null
        val dir = File(appContext.filesDir, "database_versions").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val target = File(dir, "collector_$stamp.db")
        FileInputStream(source).use { input -> FileOutputStream(target).use { output -> input.copyTo(output) } }
        target
    }.getOrNull()

    companion object {
        private const val DB_NAME = "waterlily_collector.db"
        private const val DB_VERSION = 1
    }
}
