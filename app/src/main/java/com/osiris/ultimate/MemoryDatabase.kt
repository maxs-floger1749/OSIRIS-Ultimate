package com.osiris.ultimate

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Entity
import androidx.room.Room
import android.content.Context

@Entity(
    tableName = "memory_facts",
    indices = [androidx.room.Index(value = ["text"], unique = true)]
)
data class MemoryFact(
    val text: String,
    val createdAt: Long,
    val updatedAt: Long,
    @PrimaryKey(autoGenerate = true) val id: Long = 0L
)

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memory_facts ORDER BY updatedAt ASC")
    fun getAll(): List<MemoryFact>

    @Query("SELECT * FROM memory_facts WHERE text = :text COLLATE NOCASE LIMIT 1")
    fun findByText(text: String): MemoryFact?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(fact: MemoryFact): Long

    @Query("DELETE FROM memory_facts WHERE id = :id")
    fun deleteById(id: Long): Int

    @Query("DELETE FROM memory_facts")
    fun clear()
}

@Database(entities = [MemoryFact::class], version = 1, exportSchema = true)
abstract class MemoryDatabase : RoomDatabase() {
    abstract fun memoryDao(): MemoryDao

    companion object {
        @Volatile private var instance: MemoryDatabase? = null

        fun get(context: Context): MemoryDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    MemoryDatabase::class.java,
                    "osiris_memory.db"
                ).build().also { instance = it }
            }
}
}
