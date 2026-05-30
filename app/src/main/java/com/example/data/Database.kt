package com.example.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "knowledge_base")
data class KnowledgeBaseItem(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val type: String, // "JD" or "RESUME"
    val title: String,
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isActive: Boolean = false
)

@Entity(tableName = "chat_messages")
data class ChatMessage(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val sessionId: Int = 0, // 0 for main assistant chat, > 0 for interview session IDs
    val role: String, // "user" or "model"
    val text: String,
    val mode: String, // "VV" or "VT"
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "interview_sessions")
data class InterviewSession(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val jobTitle: String,
    val company: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isCompleted: Boolean = false
)

@Dao
interface ChatDao {
    // Knowledge Base
    @Query("SELECT * FROM knowledge_base ORDER BY timestamp DESC")
    fun getAllKnowledgeItemsFlow(): Flow<List<KnowledgeBaseItem>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertKnowledgeItem(item: KnowledgeBaseItem)

    @Update
    suspend fun updateKnowledgeItem(item: KnowledgeBaseItem)

    @Query("DELETE FROM knowledge_base WHERE id = :id")
    suspend fun deleteKnowledgeItemById(id: Int)

    @Query("UPDATE knowledge_base SET isActive = 0 WHERE type = :type")
    suspend fun deactivateAllByType(type: String)

    @Transaction
    suspend fun activateItem(id: Int, type: String) {
        deactivateAllByType(type)
        activateItemById(id)
    }

    @Query("UPDATE knowledge_base SET isActive = 1 WHERE id = :id")
    suspend fun activateItemById(id: Int)

    // Chat Messages
    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    fun getMessagesBySessionFlow(sessionId: Int): Flow<List<ChatMessage>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    suspend fun getMessagesBySession(sessionId: Int): List<ChatMessage>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessage)

    @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId")
    suspend fun clearMessagesBySession(sessionId: Int)

    // Interview Sessions
    @Query("SELECT * FROM interview_sessions ORDER BY timestamp DESC")
    fun getAllSessionsFlow(): Flow<List<InterviewSession>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: InterviewSession): Long

    @Query("DELETE FROM interview_sessions WHERE id = :id")
    suspend fun deleteSessionById(id: Int)
}

@Database(
    entities = [KnowledgeBaseItem::class, ChatMessage::class, InterviewSession::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
}
