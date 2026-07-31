package com.moyang.e4.data.local

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.moyang.e4.data.AddSource
import com.moyang.e4.data.LearningStatus
import com.moyang.e4.data.MemoryStrength
import com.moyang.e4.data.QuizMode
import com.moyang.e4.data.QuizRecordResult
import com.moyang.e4.data.WordSource
import com.moyang.e4.data.WordTextNormalizer
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject

@Entity(
    tableName = "word_entries",
    indices = [Index(value = ["normalizedWord"], unique = true)],
)
data class WordEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val word: String,
    val normalizedWord: String,
    @ColumnInfo(defaultValue = "''") val partOfSpeech: String = "",
    val definitionsZh: List<String>,
    val primaryDefinitionZh: String,
    @ColumnInfo(defaultValue = "''") val memoryHint: String = "",
    val source: WordSource,
    val createdAt: Long,
    @ColumnInfo(defaultValue = "0") val reviewCount: Int = 0,
    @ColumnInfo(defaultValue = "0") val reviewIntervalDays: Int = 0,
    @ColumnInfo(defaultValue = "2.5") val reviewEaseFactor: Double = 2.5,
    @ColumnInfo(defaultValue = "0") val reviewDueAt: Long = 0,
    val lastReviewedAt: Long? = null,
    @ColumnInfo(defaultValue = "0") val lapseCount: Int = 0,
)

@Entity(
    tableName = "round_deck_items",
    primaryKeys = ["roundKey", "wordId"],
)
data class RoundDeckEntity(
    val roundKey: String,
    val wordId: Long,
    val addedFrom: AddSource,
    val status: LearningStatus,
    val correctCount: Int,
    val wrongCount: Int,
    val lastAskedAt: Long?,
    val nextEligibleAt: Long,
    @ColumnInfo(defaultValue = "0") val isArchived: Boolean = false,
    val archivedAt: Long? = null,
)

@Entity(tableName = "quiz_records")
data class QuizRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val roundKey: String,
    val wordId: Long,
    val askedAt: Long,
    val mode: QuizMode,
    val prompt: String,
    val correctAnswer: String,
    val selectedAnswer: String?,
    val result: QuizRecordResult,
    @ColumnInfo(defaultValue = "'UNSPECIFIED'") val memoryStrength: MemoryStrength = MemoryStrength.UNSPECIFIED,
)

data class RoundWordRow(
    val roundKey: String,
    val wordId: Long,
    val addedFrom: AddSource,
    val status: LearningStatus,
    val correctCount: Int,
    val wrongCount: Int,
    val lastAskedAt: Long?,
    val nextEligibleAt: Long,
    val isArchived: Boolean,
    val archivedAt: Long?,
    val word: String,
    val partOfSpeech: String,
    val primaryDefinitionZh: String,
    val definitionsZh: List<String>,
    val memoryHint: String,
    val source: WordSource,
)

class AppTypeConverters {
    @TypeConverter
    fun fromStringList(value: List<String>): String = JSONArray(value).toString()

    @TypeConverter
    fun toStringList(value: String): List<String> {
        if (value.isBlank()) return emptyList()
        val jsonArray = JSONArray(value)
        return buildList {
            for (index in 0 until jsonArray.length()) {
                add(jsonArray.getString(index))
            }
        }
    }

    @TypeConverter
    fun fromWordSource(value: WordSource): String = value.name

    @TypeConverter
    fun toWordSource(value: String): WordSource = WordSource.valueOf(value)

    @TypeConverter
    fun fromAddSource(value: AddSource): String = value.name

    @TypeConverter
    fun toAddSource(value: String): AddSource = AddSource.valueOf(value)

    @TypeConverter
    fun fromLearningStatus(value: LearningStatus): String = value.name

    @TypeConverter
    fun toLearningStatus(value: String): LearningStatus = LearningStatus.valueOf(value)

    @TypeConverter
    fun fromQuizMode(value: QuizMode): String = value.name

    @TypeConverter
    fun toQuizMode(value: String): QuizMode = QuizMode.valueOf(value)

    @TypeConverter
    fun fromQuizRecordResult(value: QuizRecordResult): String = value.name

    @TypeConverter
    fun toQuizRecordResult(value: String): QuizRecordResult = QuizRecordResult.valueOf(value)

    @TypeConverter
    fun fromMemoryStrength(value: MemoryStrength): String = value.name

    @TypeConverter
    fun toMemoryStrength(value: String): MemoryStrength = MemoryStrength.valueOf(value)
}

@Dao
interface WordDao {
    @Query("SELECT COUNT(*) FROM word_entries WHERE source = :source")
    suspend fun countBySource(source: WordSource): Int

    @Query("SELECT * FROM word_entries WHERE source = :source")
    suspend fun getBySource(source: WordSource): List<WordEntryEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(entries: List<WordEntryEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entry: WordEntryEntity): Long

    @Update
    suspend fun update(entry: WordEntryEntity): Int

    @Query("SELECT * FROM word_entries WHERE normalizedWord = :normalizedWord LIMIT 1")
    suspend fun findByNormalizedWord(normalizedWord: String): WordEntryEntity?

    @Query(
        """
        SELECT * FROM word_entries
        WHERE normalizedWord LIKE '%' || :query || '%'
        ORDER BY
            CASE
                WHEN normalizedWord = :query THEN 0
                WHEN normalizedWord LIKE :query || '%' THEN 1
                ELSE 2
            END,
            word ASC
        LIMIT :limit
        """
    )
    suspend fun search(query: String, limit: Int): List<WordEntryEntity>

    @Query("SELECT * FROM word_entries WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): WordEntryEntity?

    @Query("SELECT * FROM word_entries WHERE id IN (:ids)")
    suspend fun findByIds(ids: List<Long>): List<WordEntryEntity>

    @Query("SELECT * FROM word_entries WHERE id != :excludeId ORDER BY RANDOM() LIMIT :limit")
    suspend fun getRandomWordsExcept(excludeId: Long, limit: Int): List<WordEntryEntity>
}

@Dao
interface RoundDeckDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(item: RoundDeckEntity): Long

    @Update
    suspend fun update(item: RoundDeckEntity): Int

    @Query("SELECT * FROM round_deck_items WHERE roundKey = :roundKey AND wordId = :wordId LIMIT 1")
    suspend fun findByRoundKeyAndWord(roundKey: String, wordId: Long): RoundDeckEntity?

    @Query("SELECT * FROM round_deck_items WHERE roundKey = :roundKey")
    suspend fun getByRoundKey(roundKey: String): List<RoundDeckEntity>

    @Query("SELECT * FROM round_deck_items WHERE roundKey = :roundKey AND isArchived = 0")
    suspend fun getActiveByRoundKey(roundKey: String): List<RoundDeckEntity>

    @Query("SELECT * FROM round_deck_items ORDER BY roundKey DESC, wordId ASC")
    fun observeAll(): Flow<List<RoundDeckEntity>>

    @Query(
        """
        SELECT d.roundKey AS roundKey,
               d.wordId AS wordId,
               d.addedFrom AS addedFrom,
               d.status AS status,
               d.correctCount AS correctCount,
               d.wrongCount AS wrongCount,
               d.lastAskedAt AS lastAskedAt,
               d.nextEligibleAt AS nextEligibleAt,
               d.isArchived AS isArchived,
               d.archivedAt AS archivedAt,
               w.word AS word,
               w.partOfSpeech AS partOfSpeech,
               w.primaryDefinitionZh AS primaryDefinitionZh,
               w.definitionsZh AS definitionsZh,
               w.memoryHint AS memoryHint,
               w.source AS source
        FROM round_deck_items d
        INNER JOIN word_entries w ON w.id = d.wordId
        WHERE d.roundKey = :roundKey
          AND d.isArchived = 0
        ORDER BY
            CASE d.status
                WHEN 'NEW' THEN 0
                WHEN 'LEARNING' THEN 1
                ELSE 2
            END,
            d.nextEligibleAt ASC,
            w.word ASC
        """
    )
    fun observeDeckWordsByRoundKey(roundKey: String): Flow<List<RoundWordRow>>

    @Query(
        """
        SELECT d.roundKey AS roundKey,
               d.wordId AS wordId,
               d.addedFrom AS addedFrom,
               d.status AS status,
               d.correctCount AS correctCount,
               d.wrongCount AS wrongCount,
               d.lastAskedAt AS lastAskedAt,
               d.nextEligibleAt AS nextEligibleAt,
               d.isArchived AS isArchived,
               d.archivedAt AS archivedAt,
               w.word AS word,
               w.partOfSpeech AS partOfSpeech,
               w.primaryDefinitionZh AS primaryDefinitionZh,
               w.definitionsZh AS definitionsZh,
               w.memoryHint AS memoryHint,
               w.source AS source
        FROM round_deck_items d
        INNER JOIN word_entries w ON w.id = d.wordId
        WHERE d.roundKey = :roundKey
          AND d.isArchived = 0
        """
    )
    suspend fun getDeckWordsByRoundKey(roundKey: String): List<RoundWordRow>

    @Query(
        """
        SELECT d.roundKey AS roundKey,
               d.wordId AS wordId,
               d.addedFrom AS addedFrom,
               d.status AS status,
               d.correctCount AS correctCount,
               d.wrongCount AS wrongCount,
               d.lastAskedAt AS lastAskedAt,
               d.nextEligibleAt AS nextEligibleAt,
               d.isArchived AS isArchived,
               d.archivedAt AS archivedAt,
               w.word AS word,
               w.partOfSpeech AS partOfSpeech,
               w.primaryDefinitionZh AS primaryDefinitionZh,
               w.definitionsZh AS definitionsZh,
               w.memoryHint AS memoryHint,
               w.source AS source
        FROM round_deck_items d
        INNER JOIN word_entries w ON w.id = d.wordId
        ORDER BY d.roundKey DESC, d.archivedAt DESC, d.lastAskedAt DESC, w.word ASC
        """
    )
    fun observeAllDeckWords(): Flow<List<RoundWordRow>>

    @Query(
        """
        UPDATE round_deck_items
        SET isArchived = 1,
            archivedAt = :archivedAt
        WHERE roundKey = :roundKey AND isArchived = 0
        """
    )
    suspend fun archiveByRoundKey(roundKey: String, archivedAt: Long): Int
}

@Dao
interface QuizRecordDao {
    @Insert
    suspend fun insert(record: QuizRecordEntity): Long

    @Query("SELECT * FROM quiz_records WHERE roundKey = :roundKey ORDER BY askedAt DESC")
    fun observeByRoundKey(roundKey: String): Flow<List<QuizRecordEntity>>

    @Query("SELECT * FROM quiz_records ORDER BY askedAt DESC")
    fun observeAll(): Flow<List<QuizRecordEntity>>

    @Query(
        """
        SELECT q.wordId
        FROM quiz_records q
        WHERE q.memoryStrength = :memoryStrength
          AND q.result != 'SNOOZED'
          AND (:excludeRoundKey IS NULL OR q.roundKey != :excludeRoundKey)
          AND (:excludeWordId IS NULL OR q.wordId != :excludeWordId)
          AND q.askedAt = (
              SELECT MAX(q2.askedAt)
              FROM quiz_records q2
              WHERE q2.wordId = q.wordId
                AND q2.result != 'SNOOZED'
                AND (:excludeRoundKey IS NULL OR q2.roundKey != :excludeRoundKey)
          )
        ORDER BY q.askedAt DESC
        LIMIT :limit
        """
    )
    suspend fun getHistoricalReviewWordIdsByStrength(
        memoryStrength: MemoryStrength,
        excludeRoundKey: String?,
        excludeWordId: Long?,
        limit: Int,
    ): List<Long>
}

@Database(
    entities = [WordEntryEntity::class, RoundDeckEntity::class, QuizRecordEntity::class],
    version = 7,
    exportSchema = false,
)
@TypeConverters(AppTypeConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun wordDao(): WordDao
    abstract fun roundDeckDao(): RoundDeckDao
    abstract fun quizRecordDao(): QuizRecordDao
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "ALTER TABLE word_entries ADD COLUMN partOfSpeech TEXT NOT NULL DEFAULT ''"
        )
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "ALTER TABLE daily_deck_items ADD COLUMN isArchived INTEGER NOT NULL DEFAULT 0"
        )
        database.execSQL(
            "ALTER TABLE daily_deck_items ADD COLUMN archivedAt INTEGER"
        )
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "ALTER TABLE quiz_records ADD COLUMN memoryStrength TEXT NOT NULL DEFAULT 'UNSPECIFIED'"
        )
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "ALTER TABLE word_entries ADD COLUMN reviewCount INTEGER NOT NULL DEFAULT 0"
        )
        database.execSQL(
            "ALTER TABLE word_entries ADD COLUMN reviewIntervalDays INTEGER NOT NULL DEFAULT 0"
        )
        database.execSQL(
            "ALTER TABLE word_entries ADD COLUMN reviewEaseFactor REAL NOT NULL DEFAULT 2.5"
        )
        database.execSQL(
            "ALTER TABLE word_entries ADD COLUMN reviewDueAt INTEGER NOT NULL DEFAULT 0"
        )
        database.execSQL(
            "ALTER TABLE word_entries ADD COLUMN lastReviewedAt INTEGER"
        )
        database.execSQL(
            "ALTER TABLE word_entries ADD COLUMN lapseCount INTEGER NOT NULL DEFAULT 0"
        )
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS round_deck_items (
                roundKey TEXT NOT NULL,
                wordId INTEGER NOT NULL,
                addedFrom TEXT NOT NULL,
                status TEXT NOT NULL,
                correctCount INTEGER NOT NULL,
                wrongCount INTEGER NOT NULL,
                lastAskedAt INTEGER,
                nextEligibleAt INTEGER NOT NULL,
                isArchived INTEGER NOT NULL DEFAULT 0,
                archivedAt INTEGER,
                PRIMARY KEY(roundKey, wordId)
            )
            """.trimIndent()
        )
        database.execSQL(
            """
            INSERT INTO round_deck_items (
                roundKey, wordId, addedFrom, status, correctCount, wrongCount,
                lastAskedAt, nextEligibleAt, isArchived, archivedAt
            )
            SELECT
                date, wordId, addedFrom, status, correctCount, wrongCount,
                lastAskedAt, nextEligibleAt, isArchived, archivedAt
            FROM daily_deck_items
            """.trimIndent()
        )
        database.execSQL("DROP TABLE daily_deck_items")

        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS quiz_records_new (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                roundKey TEXT NOT NULL,
                wordId INTEGER NOT NULL,
                askedAt INTEGER NOT NULL,
                mode TEXT NOT NULL,
                prompt TEXT NOT NULL,
                correctAnswer TEXT NOT NULL,
                selectedAnswer TEXT,
                result TEXT NOT NULL,
                memoryStrength TEXT NOT NULL DEFAULT 'UNSPECIFIED'
            )
            """.trimIndent()
        )
        database.execSQL(
            """
            INSERT INTO quiz_records_new (
                id, roundKey, wordId, askedAt, mode, prompt,
                correctAnswer, selectedAnswer, result, memoryStrength
            )
            SELECT
                id, date, wordId, askedAt, mode, prompt,
                correctAnswer, selectedAnswer, result, memoryStrength
            FROM quiz_records
            """.trimIndent()
        )
        database.execSQL("DROP TABLE quiz_records")
        database.execSQL("ALTER TABLE quiz_records_new RENAME TO quiz_records")
    }
}

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "ALTER TABLE word_entries ADD COLUMN memoryHint TEXT NOT NULL DEFAULT ''"
        )
    }
}

object Cet4AssetParser {
    fun parse(context: Context): List<WordEntryEntity> {
        val jsonText = context.assets.open("CET4.json").bufferedReader().use { it.readText() }
        return parseFromText(jsonText)
    }

    fun parseFromText(jsonText: String): List<WordEntryEntity> {
        val root = JSONObject(jsonText)
        val keys = root.keys()
        val now = System.currentTimeMillis()
        val entries = mutableListOf<WordEntryEntity>()

        while (keys.hasNext()) {
            val key = keys.next()
            if (!key.startsWith("CET46:CET4_") || key.endsWith("_info")) {
                continue
            }

            val textArray = root.optJSONObject(key)?.optJSONArray("TEXT") ?: continue
            if (textArray.length() == 0) continue

            val word = WordTextNormalizer.normalizeWord(textArray.optString(0))
            if (word.isBlank()) continue
            val rawEntries = buildList {
                for (index in 1 until textArray.length()) {
                    add(textArray.optString(index))
                }
            }
            val partOfSpeech = WordTextNormalizer.mergePartOfSpeech(
                rawEntries.map(WordTextNormalizer::extractPartOfSpeech)
            )

            val definitions = buildList {
                rawEntries.forEach { rawEntry ->
                    addAll(WordTextNormalizer.cleanDefinitionSegments(rawEntry))
                }
            }.distinct()

            if (definitions.isEmpty()) continue

            entries += WordEntryEntity(
                word = word,
                normalizedWord = word,
                partOfSpeech = partOfSpeech,
                definitionsZh = definitions,
                primaryDefinitionZh = definitions.first(),
                memoryHint = "",
                source = WordSource.CET4,
                createdAt = now,
            )
        }

        return entries.sortedBy { it.word }
    }
}
