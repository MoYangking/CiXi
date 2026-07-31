package com.moyang.e4.data

import android.content.Context
import com.moyang.e4.data.local.Cet4AssetParser
import com.moyang.e4.data.local.WordDao
import com.moyang.e4.data.local.WordEntryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Prepares the bundled vocabulary independently from the learning workflow. */
interface WordSeeder {
    suspend fun seedIfNeeded()
}

class Cet4WordSeeder(
    context: Context,
    private val wordDao: WordDao,
) : WordSeeder {
    private val appContext = context.applicationContext
    private val seedMutex = Mutex()

    @Volatile
    private var prepared = false

    override suspend fun seedIfNeeded() {
        if (prepared) return
        seedMutex.withLock {
            if (prepared) return@withLock
            withContext(Dispatchers.IO) {
                val entries = Cet4AssetParser.parse(appContext)
                if (wordDao.countBySource(WordSource.CET4) == 0) {
                    wordDao.insertAll(entries)
                } else {
                    syncEntries(entries)
                }
            }
            prepared = true
        }
    }

    private suspend fun syncEntries(parsedEntries: List<WordEntryEntity>) {
        val existingEntries = wordDao.getBySource(WordSource.CET4).associateBy { it.normalizedWord }
        val inserts = mutableListOf<WordEntryEntity>()

        parsedEntries.forEach { parsed ->
            val existing = existingEntries[parsed.normalizedWord]
            if (existing == null) {
                inserts += parsed
            } else if (
                existing.partOfSpeech != parsed.partOfSpeech ||
                existing.definitionsZh != parsed.definitionsZh ||
                existing.primaryDefinitionZh != parsed.primaryDefinitionZh
            ) {
                wordDao.update(
                    existing.copy(
                        partOfSpeech = parsed.partOfSpeech,
                        definitionsZh = parsed.definitionsZh,
                        primaryDefinitionZh = parsed.primaryDefinitionZh,
                    )
                )
            }
        }

        if (inserts.isNotEmpty()) wordDao.insertAll(inserts)
    }
}
