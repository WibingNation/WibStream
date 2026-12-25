package com.streamtorrent.app

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "library_items")
data class LibraryItem(
    @PrimaryKey val magnetUri: String,
    val title: String,
    val progress: Float = 0f,
    val lastPlayedAt: Long = System.currentTimeMillis()
)

@Dao
interface LibraryDao {
    @Query("SELECT * FROM library_items ORDER BY lastPlayedAt DESC")
    fun getAll(): Flow<List<LibraryItem>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: LibraryItem)

    @Delete
    suspend fun delete(item: LibraryItem)
}

@Database(entities = [LibraryItem::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "wibstream.db"
                ).build().also { INSTANCE = it }
            }
    }
}
