package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.model.CallSummaryRecord
import com.example.model.HighestRiskMoment
import com.example.model.LiveNote
import com.example.model.RiskLevel
import com.example.model.TestLabClip
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray

@Entity(tableName = "protected_contacts")
data class ProtectedContactEntity(
    @PrimaryKey val contactKey: String,
    val displayName: String,
    val phoneNumber: String,
    val normalizedPhone: String,
    val isProtected: Boolean = true,
    val voiceprintJson: String? = null,
    val enrolledAt: Long? = null,
    val sampleDurationSec: Int = 0
)

@Entity(tableName = "call_records")
data class CallRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val contactName: String,
    val phoneNumber: String,
    val isDemo: Boolean = false,
    val startedAt: Long,
    val durationSec: Int,
    val finalVerdict: String,
    val finalConfidence: Int,
    val speakerSimilarity: Int? = null,
    val syntheticPercent: Int = 0,
    val scamPercent: Int = 0,
    val highestRiskTimestampSec: Int? = null,
    val highestRiskScore: Float? = null,
    val highestRiskVerdict: String? = null,
    val highestRiskReasonAr: String? = null,
    val highestRiskReasonEn: String? = null,
    val reasonsArJson: String = "[]",
    val reasonsEnJson: String = "[]",
    val timelineNotesJson: String = "[]"
) {
    fun toDomain(): CallSummaryRecord {
        val highest = if (highestRiskTimestampSec != null && highestRiskScore != null && highestRiskVerdict != null) {
            HighestRiskMoment(
                timestampSec = highestRiskTimestampSec,
                riskScore = highestRiskScore,
                verdict = RiskLevel.fromName(highestRiskVerdict),
                reasonAr = highestRiskReasonAr.orEmpty(),
                reasonEn = highestRiskReasonEn.orEmpty()
            )
        } else null

        return CallSummaryRecord(
            id = id,
            contactName = contactName,
            phoneNumber = phoneNumber,
            isDemo = isDemo,
            startedAt = startedAt,
            durationSec = durationSec,
            finalVerdict = RiskLevel.fromName(finalVerdict),
            finalConfidence = finalConfidence,
            speakerSimilarity = speakerSimilarity,
            syntheticPercent = syntheticPercent,
            scamPercent = scamPercent,
            highestRiskMoment = highest,
            reasonsAr = jsonToStringList(reasonsArJson),
            reasonsEn = jsonToStringList(reasonsEnJson),
            timelineNotes = LiveNote.listFromJson(timelineNotesJson)
        )
    }

    companion object {
        fun stringListToJson(list: List<String>): String = JSONArray(list).toString()

        private fun jsonToStringList(json: String): List<String> {
            return try {
                val arr = JSONArray(json)
                List(arr.length()) { arr.optString(it, "") }.filter { it.isNotBlank() }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}

@Entity(tableName = "test_lab_clips")
data class TestLabClipEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fileName: String,
    val filePath: String,
    val isRealHuman: Boolean,
    val toolOrPhoneNote: String = "",
    val durationSec: Int = 10,
    val detectorScore: Float? = null,
    val rmsDb: Float = -24f,
    val clipped: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toDomain(): TestLabClip = TestLabClip(
        id = id,
        fileName = fileName,
        filePath = filePath,
        isRealHuman = isRealHuman,
        toolOrPhoneNote = toolOrPhoneNote,
        durationSec = durationSec,
        detectorScore = detectorScore,
        rmsDb = rmsDb,
        clipped = clipped,
        createdAt = createdAt
    )
}

@Dao
interface ProtectedContactDao {
    @Query("SELECT * FROM protected_contacts ORDER BY displayName ASC")
    fun observeAll(): Flow<List<ProtectedContactEntity>>

    @Query("SELECT * FROM protected_contacts WHERE contactKey = :key LIMIT 1")
    suspend fun getByKey(key: String): ProtectedContactEntity?

    @Query("SELECT * FROM protected_contacts WHERE normalizedPhone = :normalizedPhone AND isProtected = 1 LIMIT 1")
    suspend fun findProtectedByNormalizedPhone(normalizedPhone: String): ProtectedContactEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ProtectedContactEntity)

    @Query("UPDATE protected_contacts SET voiceprintJson = NULL, enrolledAt = NULL, sampleDurationSec = 0 WHERE contactKey = :key")
    suspend fun clearVoiceprint(key: String)

    @Query("DELETE FROM protected_contacts WHERE contactKey = :key")
    suspend fun deleteByKey(key: String)

    @Query("UPDATE protected_contacts SET voiceprintJson = NULL, enrolledAt = NULL, sampleDurationSec = 0")
    suspend fun clearAllVoiceprints()
}

@Dao
interface CallRecordDao {
    @Query("SELECT * FROM call_records ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<CallRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: CallRecordEntity): Long

    @Query("DELETE FROM call_records WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM call_records")
    suspend fun deleteAll()
}

@Dao
interface TestLabClipDao {
    @Query("SELECT * FROM test_lab_clips ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<TestLabClipEntity>>

    @Query("SELECT * FROM test_lab_clips ORDER BY createdAt DESC")
    suspend fun getAll(): List<TestLabClipEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: TestLabClipEntity): Long

    @Query("UPDATE test_lab_clips SET detectorScore = :score WHERE id = :id")
    suspend fun updateScore(id: Long, score: Float?)

    @Query("UPDATE test_lab_clips SET isRealHuman = :isRealHuman, toolOrPhoneNote = :note WHERE id = :id")
    suspend fun updateLabel(id: Long, isRealHuman: Boolean, note: String)

    @Query("DELETE FROM test_lab_clips WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM test_lab_clips")
    suspend fun deleteAll()
}

@Database(
    entities = [
        ProtectedContactEntity::class,
        CallRecordEntity::class,
        TestLabClipEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class AmanDatabase : RoomDatabase() {
    abstract fun protectedContactDao(): ProtectedContactDao
    abstract fun callRecordDao(): CallRecordDao
    abstract fun testLabClipDao(): TestLabClipDao

    companion object {
        @Volatile
        private var instance: AmanDatabase? = null

        fun getInstance(context: Context): AmanDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AmanDatabase::class.java,
                    "aman_local_voice_vault.db"
                ).fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
