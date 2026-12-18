package com.rahulgorai.recall.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** A saved item as the server describes it. Cached so the library opens instantly and offline. */
@Serializable
@Entity(tableName = "items")
data class Item(
  @PrimaryKey val id: String,
  val url: String,
  val source: String,
  val title: String = "",
  val summary: String = "",
  val topics: List<String> = emptyList(),
  val status: String,
  val error: String? = null,
  val author: String = "",
  val duration: Int = 0,
  val media_type: String? = null,
  val media_uri: String? = null,
  val has_thumb: Boolean = false,
  val thumb_url: String? = null,
  val created_at: Double = 0.0,
) {
  val ready get() = status == "ready"
  val failed get() = status == "failed"
  val rereading get() = status == "rereading"
  val isVideo get() = media_type?.startsWith("video/") == true
}

enum class Stage { WAITING, DOWNLOADING, UPLOADING, FAILED }

/** A share that is still on the phone. It disappears once the server has taken over. */
@Entity(tableName = "shares")
data class Share(
  /** The link, or "file:<sha256>" for a photo or video shared straight from the phone. */
  @PrimaryKey val url: String,
  val stage: Stage = Stage.WAITING,
  val progress: Float = 0f,
  val error: String? = null,
  val createdAt: Long = System.currentTimeMillis(),
  /** For a shared file: the app's own copy, its type and its original name. */
  val file: String? = null,
  val mime: String? = null,
  val name: String? = null,
)

class Converters {
  @TypeConverter fun join(v: List<String>): String = v.joinToString("\n")
  @TypeConverter fun split(v: String): List<String> = v.split("\n").filter { it.isNotEmpty() }
}

/** An item's full details as last fetched, so it opens instantly. The JSON is the server's own reply. */
@Entity(tableName = "details")
data class CachedDetail(@PrimaryKey val id: String, val json: String, val fetchedAt: Long)

/** Version 1 had no details table. Adding one keeps saved items and pending shares. */
val ADD_DETAILS = object : androidx.room.migration.Migration(1, 2) {
  override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
    db.execSQL("CREATE TABLE IF NOT EXISTS `details` (`id` TEXT NOT NULL, `json` TEXT NOT NULL, `fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
  }
}

/** Version 2 shares were links only. Shared photos and videos add their file, type and name. */
val ADD_SHARED_FILES = object : androidx.room.migration.Migration(2, 3) {
  override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
    listOf("file", "mime", "name").forEach { db.execSQL("ALTER TABLE `shares` ADD COLUMN `$it` TEXT") }
  }
}

@Dao
interface RecallDao {
  @Query("SELECT * FROM items ORDER BY created_at DESC") fun items(): Flow<List<Item>>
  @Query("SELECT * FROM items WHERE id = :id") fun item(id: String): Flow<Item?>
  @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(items: List<Item>)
  @Query("DELETE FROM items WHERE id = :id") suspend fun deleteItem(id: String)
  @Query("DELETE FROM items") suspend fun clearItems()

  @Transaction
  suspend fun replaceAll(items: List<Item>) {
    clearItems()
    put(items)
  }

  @Query("SELECT * FROM shares ORDER BY createdAt DESC") fun shares(): Flow<List<Share>>
  @Query("SELECT * FROM shares WHERE url = :url") suspend fun share(url: String): Share?
  @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(share: Share)
  @Query("UPDATE shares SET stage = :stage, progress = :progress, error = :error WHERE url = :url")
  suspend fun stage(url: String, stage: Stage, progress: Float = 0f, error: String? = null)
  @Query("DELETE FROM shares WHERE url = :url") suspend fun deleteShare(url: String)
  @Query("DELETE FROM shares") suspend fun clearShares()

  @Query("SELECT * FROM details WHERE id = :id") suspend fun detail(id: String): CachedDetail?
  @Query("SELECT id FROM details") suspend fun detailIds(): List<String>
  @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(detail: CachedDetail)
  @Query("DELETE FROM details WHERE id = :id") suspend fun deleteDetail(id: String)
  @Query("DELETE FROM details") suspend fun clearDetails()
}

@Database(entities = [Item::class, Share::class, CachedDetail::class], version = 3, exportSchema = false)
@TypeConverters(Converters::class)
abstract class RecallDb : RoomDatabase() {
  abstract fun dao(): RecallDao
}
