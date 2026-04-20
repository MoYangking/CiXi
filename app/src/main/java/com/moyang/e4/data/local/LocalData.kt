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
    val source: WordSource,
    val createdAt: Long,
)

@Entity(
    tableName = "daily_deck_items",
    primaryKeys = ["date", "wordId"],
)
data class DailyDeckEntity(
    val date: String,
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
    val date: String,
    val wordId: Long,
    val askedAt: Long,
    val mode: QuizMode,
    val prompt: String,
    val correctAnswer: String,
    val selectedAnswer: String?,
    val result: QuizRecordResult,
    @ColumnInfo(defaultValue = "'UNSPECIFIED'") val memoryStrength: MemoryStrength = MemoryStrength.UNSPECIFIED,
)

data class DeckWordRow(
    val date: String,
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

    @Query("SELECT * FROM word_entries WHERE id != :excludeId ORDER BY RANDOM() LIMIT :limit")
    suspend fun getRandomWordsExcept(excludeId: Long, limit: Int): List<WordEntryEntity>
}

@Dao
interface DailyDeckDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(item: DailyDeckEntity): Long

    @Update
    suspend fun update(item: DailyDeckEntity): Int

    @Query("SELECT * FROM daily_deck_items WHERE date = :date AND wordId = :wordId LIMIT 1")
    suspend fun findByDateAndWord(date: String, wordId: Long): DailyDeckEntity?

    @Query("SELECT * FROM daily_deck_items WHERE date = :date")
    suspend fun getByDate(date: String): List<DailyDeckEntity>

    @Query("SELECT * FROM daily_deck_items WHERE date = :date AND isArchived = 0")
    suspend fun getActiveByDate(date: String): List<DailyDeckEntity>

    @Query("SELECT * FROM daily_deck_items ORDER BY date DESC, wordId ASC")
    fun observeAll(): Flow<List<DailyDeckEntity>>

    @Query(
        """
        SELECT d.date AS date,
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
               w.source AS source
        FROM daily_deck_items d
        INNER JOIN word_entries w ON w.id = d.wordId
        WHERE d.date = :date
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
    fun observeDeckWordsByDate(date: String): Flow<List<DeckWordRow>>

    @Query(
        """
        SELECT d.date AS date,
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
               w.source AS source
        FROM daily_deck_items d
        INNER JOIN word_entries w ON w.id = d.wordId
        WHERE d.date = :date
          AND d.isArchived = 0
        """
    )
    suspend fun getDeckWordsByDate(date: String): List<DeckWordRow>

    @Query(
        """
        SELECT d.date AS date,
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
               w.source AS source
        FROM daily_deck_items d
        INNER JOIN word_entries w ON w.id = d.wordId
        ORDER BY d.date DESC, d.archivedAt DESC, d.lastAskedAt DESC, w.word ASC
        """
    )
    fun observeAllDeckWords(): Flow<List<DeckWordRow>>

    @Query(
        """
        UPDATE daily_deck_items
        SET isArchived = 1,
            archivedAt = :archivedAt
        WHERE date = :date AND isArchived = 0
        """
    )
    suspend fun archiveByDate(date: String, archivedAt: Long): Int
}

@Dao
interface QuizRecordDao {
    @Insert
    suspend fun insert(record: QuizRecordEntity): Long

    @Query("SELECT * FROM quiz_records WHERE date = :date ORDER BY askedAt DESC")
    fun observeByDate(date: String): Flow<List<QuizRecordEntity>>

    @Query("SELECT * FROM quiz_records ORDER BY askedAt DESC")
    fun observeAll(): Flow<List<QuizRecordEntity>>

    @Query(
        """
        SELECT q.wordId
        FROM quiz_records q
        WHERE q.memoryStrength = :memoryStrength
          AND q.result != 'SNOOZED'
          AND (:excludeDate IS NULL OR q.date != :excludeDate)
          AND (:excludeWordId IS NULL OR q.wordId != :excludeWordId)
          AND q.askedAt = (
              SELECT MAX(q2.askedAt)
              FROM quiz_records q2
              WHERE q2.wordId = q.wordId
                AND q2.result != 'SNOOZED'
                AND (:excludeDate IS NULL OR q2.date != :excludeDate)
          )
        ORDER BY q.askedAt DESC
        LIMIT :limit
        """
    )
    suspend fun getHistoricalReviewWordIdsByStrength(
        memoryStrength: MemoryStrength,
        excludeDate: String?,
        excludeWordId: Long?,
        limit: Int,
    ): List<Long>
}

@Database(
    entities = [WordEntryEntity::class, DailyDeckEntity::class, QuizRecordEntity::class],
    version = 4,
    exportSchema = false,
)
@TypeConverters(AppTypeConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun wordDao(): WordDao
    abstract fun dailyDeckDao(): DailyDeckDao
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
                source = WordSource.CET4,
                createdAt = now,
            )
        }

        return entries.sortedBy { it.word }
    }
}
