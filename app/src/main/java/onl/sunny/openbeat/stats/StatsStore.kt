package onl.sunny.openbeat.stats

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import onl.sunny.openbeat.protocol.HeartSample
import onl.sunny.openbeat.protocol.HourlySteps
import onl.sunny.openbeat.protocol.OxygenSample
import onl.sunny.openbeat.protocol.PressureSample
import onl.sunny.openbeat.protocol.SleepSegment
import onl.sunny.openbeat.protocol.SleepStage
import onl.sunny.openbeat.protocol.WatchHistory
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Everything synced so far, in the app's private storage. Times are the watch's wall clock,
 * stored as if it were UTC, so travelling or daylight saving never shifts old data.
 */
class StatsStore(context: Context) : SQLiteOpenHelper(context, "stats.db", null, 2) {
    private val _revision = MutableStateFlow(0)

    /** Changes whenever new data is saved. */
    val revision = _revision.asStateFlow()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE steps (hour INTEGER PRIMARY KEY, steps INTEGER NOT NULL)")
        createVersion2(db)
        db.execSQL("CREATE TABLE heart (time INTEGER PRIMARY KEY, bpm INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE sleep (start INTEGER PRIMARY KEY, end INTEGER NOT NULL, stage INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createVersion2(db)
    }

    private fun createVersion2(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE steps ADD COLUMN run INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE steps ADD COLUMN active INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE TABLE oxygen (time INTEGER PRIMARY KEY, percent INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE pressure (time INTEGER PRIMARY KEY, systolic INTEGER NOT NULL, diastolic INTEGER NOT NULL)")
    }

    suspend fun save(history: WatchHistory) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            history.steps?.forEach {
                // The running hour grows between syncs. A reset watch must not shrink it.
                db.delete("steps", "hour = ? AND steps <= ?", arrayOf(it.hour.toDb().toString(), it.steps.toString()))
                db.insertWithOnConflict("steps", null, ContentValues().apply {
                    put("hour", it.hour.toDb()); put("steps", it.steps)
                    put("run", it.runSteps); put("active", it.activeMinutes)
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
            history.heart?.forEach {
                db.replace("heart", null, ContentValues().apply { put("time", it.time.toDb()); put("bpm", it.bpm) })
            }
            history.oxygen?.forEach {
                db.replace("oxygen", null, ContentValues().apply { put("time", it.time.toDb()); put("percent", it.percent) })
            }
            history.pressure?.forEach {
                db.replace("pressure", null, ContentValues().apply {
                    put("time", it.time.toDb()); put("systolic", it.systolic); put("diastolic", it.diastolic)
                })
            }
            // The watch may redraw a night's stages, so replace whole nights.
            history.sleep?.groupBy(::nightOf)?.forEach { (night, segments) ->
                db.delete("sleep", "start >= ? AND start < ?", nightRange(night, night))
                segments.forEach {
                    db.replace("sleep", null, ContentValues().apply {
                        put("start", it.start.toDb()); put("end", it.end.toDb()); put("stage", it.stage.code)
                    })
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        _revision.update { it + 1 }
    }

    suspend fun days(from: LocalDate, to: LocalDate): List<DayStats> = withContext(Dispatchers.IO) {
        val range = arrayOf(from.atStartOfDay().toDb().toString(), to.plusDays(1).atStartOfDay().toDb().toString())
        val db = readableDatabase
        daily(
            from, to,
            db.rawQuery("SELECT hour, steps, run, active FROM steps WHERE hour >= ? AND hour < ?", range)
                .map { HourlySteps(fromDb(it.getLong(0)), it.getInt(1), it.getInt(2), it.getInt(3)) },
            db.rawQuery("SELECT time, bpm FROM heart WHERE time >= ? AND time < ?", range)
                .map { HeartSample(fromDb(it.getLong(0)), it.getInt(1)) },
            db.rawQuery("SELECT start, end, stage FROM sleep WHERE start >= ? AND start < ?", nightRange(from, to))
                .map { c ->
                    SleepStage.fromCode(c.getInt(2))?.let { SleepSegment(fromDb(c.getLong(0)), fromDb(c.getLong(1)), it) }
                }.filterNotNull(),
            db.rawQuery("SELECT time, percent FROM oxygen WHERE time >= ? AND time < ?", range)
                .map { OxygenSample(fromDb(it.getLong(0)), it.getInt(1)) },
            db.rawQuery("SELECT time, systolic, diastolic FROM pressure WHERE time >= ? AND time < ?", range)
                .map { PressureSample(fromDb(it.getLong(0)), it.getInt(1), it.getInt(2)) },
        )
    }

    /** The last day with anything recorded. */
    suspend fun latestDay(): LocalDate? = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery(
            "SELECT MAX(t) FROM (SELECT MAX(hour) t FROM steps UNION SELECT MAX(time) FROM heart UNION SELECT MAX(end) FROM sleep UNION SELECT MAX(time) FROM oxygen UNION SELECT MAX(time) FROM pressure)",
            null,
        ).map { if (it.isNull(0)) null else fromDb(it.getLong(0)).toLocalDate() }.firstOrNull()
    }

    private fun nightRange(from: LocalDate, to: LocalDate) = arrayOf(
        from.minusDays(1).atTime(18, 0).toDb().toString(), to.atTime(18, 0).toDb().toString(),
    )

    private fun LocalDateTime.toDb() = toEpochSecond(ZoneOffset.UTC)
    private fun fromDb(value: Long) = LocalDateTime.ofEpochSecond(value, 0, ZoneOffset.UTC)

    private fun <T> Cursor.map(row: (Cursor) -> T): List<T> = use { buildList { while (moveToNext()) add(row(this@map)) } }
}