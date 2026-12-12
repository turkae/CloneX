package com.clonex.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/** Bir klon yuvasi: ayni uygulama farkli slotlarda (WhatsApp #1, #2 ...) birden cok kez bulunabilir. */
@Entity(tableName = "clones", primaryKeys = ["pkg", "slot"])
data class CloneEntity(
    val pkg: String,
    val slot: Int,
    val name: String,              // kullanicinin gorecegi ad ("WhatsApp #2", "Instagram Is")
    val appLabel: String,          // orijinal uygulama adi
    val camouflage: String = "",   // "" = kapali, aksi halde Camouflage on ayar anahtari
    val locked: Boolean = false,   // klon bazli kilit
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface CloneDao {
    @Query("SELECT * FROM clones ORDER BY createdAt ASC")
    fun observe(): Flow<List<CloneEntity>>

    @Query("SELECT * FROM clones")
    suspend fun all(): List<CloneEntity>

    @Query("SELECT * FROM clones WHERE pkg = :pkg AND slot = :slot")
    suspend fun find(pkg: String, slot: Int): CloneEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: CloneEntity)

    @Query("DELETE FROM clones WHERE pkg = :pkg AND slot = :slot")
    suspend fun delete(pkg: String, slot: Int)
}

@Database(entities = [CloneEntity::class], version = 1, exportSchema = false)
abstract class AppDb : RoomDatabase() {
    abstract fun clones(): CloneDao

    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(ctx: Context): AppDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(ctx.applicationContext, AppDb::class.java, "clonex.db").build().also { inst = it }
        }
    }
}
