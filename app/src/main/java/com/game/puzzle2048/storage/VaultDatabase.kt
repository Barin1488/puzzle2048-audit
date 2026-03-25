package com.game.puzzle2048.storage

import android.content.Context
import android.util.Log
import androidx.room.*
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.sqlite.db.SupportSQLiteDatabase
import net.sqlcipher.database.SupportFactory
import java.io.File
import java.security.SecureRandom

// === Entity: Фотография ===

@Entity(tableName = "photos")
data class PhotoEntity(
    @PrimaryKey
    val id: String,                    // UUID

    @ColumnInfo(name = "file_name")
    val fileName: String,              // cache_XXXXX.bin

    @ColumnInfo(name = "status")
    val status: String = "pending",    // pending / sending / sent / delivered / failed

    @ColumnInfo(name = "latitude")
    val latitude: Double? = null,

    @ColumnInfo(name = "longitude")
    val longitude: Double? = null,

    @ColumnInfo(name = "address")
    val address: String? = null,

    @ColumnInfo(name = "user_text")
    val userText: String? = null,

    @ColumnInfo(name = "description")
    val description: String? = null,

    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis(),

    @ColumnInfo(name = "retry_count")
    val retryCount: Int = 0
)

// === DAO ===

@Dao
interface PhotoDao {
    @Query("SELECT * FROM photos ORDER BY created_at DESC")
    suspend fun getAll(): List<PhotoEntity>

    @Query("SELECT * FROM photos WHERE id = :id")
    suspend fun getById(id: String): PhotoEntity?

    @Query("SELECT * FROM photos WHERE status = :status ORDER BY created_at ASC")
    suspend fun getByStatus(status: String): List<PhotoEntity>

    @Query("SELECT * FROM photos WHERE status IN ('pending', 'failed') ORDER BY created_at ASC")
    suspend fun getPendingPhotos(): List<PhotoEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(photo: PhotoEntity)

    @Update
    suspend fun update(photo: PhotoEntity)

    @Query("UPDATE photos SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: String, status: String)

    @Query("UPDATE photos SET status = :status, retry_count = retry_count + 1 WHERE id = :id")
    suspend fun incrementRetry(id: String, status: String)

    @Query("DELETE FROM photos WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM photos")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM photos")
    suspend fun getCount(): Int

    @Query("SELECT COUNT(*) FROM photos WHERE status = 'delivered'")
    suspend fun getDeliveredCount(): Int
}

// === Entity: Входящее фото (от бота) ===

@Entity(tableName = "incoming_photos")
data class IncomingPhotoEntity(
    @PrimaryKey
    val id: String,                    // UUID

    @ColumnInfo(name = "file_name")
    val fileName: String,              // encrypted file in vault storage

    @ColumnInfo(name = "telegram_file_id")
    val telegramFileId: String? = null,

    @ColumnInfo(name = "caption")
    val caption: String? = null,

    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis()
)

// === Entity: Заметка к фото ===

@Entity(tableName = "photo_notes")
data class PhotoNoteEntity(
    @PrimaryKey
    val id: String,                    // UUID

    @ColumnInfo(name = "photo_id")
    val photoId: String,               // FK → photos.id

    @ColumnInfo(name = "timestamp")
    val timestamp: Long = System.currentTimeMillis(),

    @ColumnInfo(name = "latitude")
    val latitude: Double? = null,

    @ColumnInfo(name = "longitude")
    val longitude: Double? = null,

    @ColumnInfo(name = "address")
    val address: String? = null,

    @ColumnInfo(name = "description")
    val description: String? = null
)

// === DAO: Входящие фото ===

@Dao
interface IncomingPhotoDao {
    @Query("SELECT * FROM incoming_photos ORDER BY created_at DESC")
    suspend fun getAll(): List<IncomingPhotoEntity>

    @Query("SELECT * FROM incoming_photos WHERE telegram_file_id = :telegramFileId LIMIT 1")
    suspend fun getByTelegramFileId(telegramFileId: String): IncomingPhotoEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(photo: IncomingPhotoEntity)

    @Query("DELETE FROM incoming_photos WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM incoming_photos")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM incoming_photos")
    suspend fun getCount(): Int
}

// === DAO: Заметки к фото ===

@Dao
interface PhotoNoteDao {
    @Query("SELECT * FROM photo_notes ORDER BY timestamp DESC")
    suspend fun getAll(): List<PhotoNoteEntity>

    @Query("SELECT * FROM photo_notes WHERE photo_id = :photoId")
    suspend fun getByPhotoId(photoId: String): PhotoNoteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(note: PhotoNoteEntity)

    @Update
    suspend fun update(note: PhotoNoteEntity)

    @Query("DELETE FROM photo_notes WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM photo_notes WHERE photo_id = :photoId")
    suspend fun deleteByPhotoId(photoId: String)

    @Query("DELETE FROM photo_notes")
    suspend fun deleteAll()
}

// === Database с SQLCipher ===

@Database(
    entities = [PhotoEntity::class, IncomingPhotoEntity::class, PhotoNoteEntity::class],
    version = 4,
    exportSchema = false
)
abstract class VaultDatabase : RoomDatabase() {
    abstract fun photoDao(): PhotoDao
    abstract fun incomingPhotoDao(): IncomingPhotoDao
    abstract fun photoNoteDao(): PhotoNoteDao

    companion object {
        private const val TAG = "VaultDatabase"
        private const val DB_PREFS = "vault_db_prefs"
        private const val KEY_DB_PASSPHRASE = "db_passphrase"
        private const val ENCRYPTED_DB_NAME = "vault_enc.db"
        private const val OLD_DB_NAME = "vault.db"

        @Volatile
        private var INSTANCE: VaultDatabase? = null

        private val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE photos ADD COLUMN description TEXT DEFAULT NULL")
            }
        }

        private val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS incoming_photos (
                    id TEXT PRIMARY KEY NOT NULL,
                    file_name TEXT NOT NULL,
                    telegram_file_id TEXT,
                    created_at INTEGER NOT NULL DEFAULT 0
                )""")
                db.execSQL("""CREATE TABLE IF NOT EXISTS photo_notes (
                    id TEXT PRIMARY KEY NOT NULL,
                    photo_id TEXT NOT NULL,
                    timestamp INTEGER NOT NULL DEFAULT 0,
                    latitude REAL,
                    longitude REAL,
                    address TEXT,
                    description TEXT
                )""")
            }
        }

        private val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE incoming_photos ADD COLUMN caption TEXT DEFAULT NULL")
            }
        }

        // Данные для миграции из старой нешифрованной БД
        @Volatile
        private var pendingMigrationRows: List<Array<Any?>>? = null

        fun getInstance(context: Context): VaultDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: buildDatabase(context).also { INSTANCE = it }
            }
        }

        fun closeInstance() {
            INSTANCE?.close()
            INSTANCE = null
        }

        private fun buildDatabase(context: Context): VaultDatabase {
            val passphrase = getOrCreatePassphrase(context)

            // Миграция из старой нешифрованной БД
            val oldDbFile = context.getDatabasePath(OLD_DB_NAME)
            if (oldDbFile.exists()) {
                pendingMigrationRows = readOldDatabase(oldDbFile)
                // Удалить старую нешифрованную БД
                oldDbFile.delete()
                try { File(oldDbFile.absolutePath + "-journal").delete() } catch (_: Exception) {}
                try { File(oldDbFile.absolutePath + "-wal").delete() } catch (_: Exception) {}
                try { File(oldDbFile.absolutePath + "-shm").delete() } catch (_: Exception) {}
            }

            val factory = SupportFactory(passphrase)

            return Room.databaseBuilder(
                context.applicationContext,
                VaultDatabase::class.java,
                ENCRYPTED_DB_NAME
            )
                .openHelperFactory(factory)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .addCallback(MigrationCallback())
                .fallbackToDestructiveMigration()
                .build()
        }

        /**
         * Callback для вставки мигрированных данных при открытии БД.
         */
        private class MigrationCallback : Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                val rows = pendingMigrationRows ?: return
                pendingMigrationRows = null

                if (rows.isEmpty()) return
                Log.d(TAG, "Migrating ${rows.size} photos from old DB")

                for (row in rows) {
                    try {
                        db.execSQL(
                            "INSERT OR IGNORE INTO photos (id, file_name, status, latitude, longitude, address, user_text, created_at, retry_count) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                            row
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "Migration insert failed: ${e.message}")
                    }
                }
                Log.d(TAG, "Migration complete")
            }
        }

        /**
         * Чтение данных из старой нешифрованной БД.
         */
        private fun readOldDatabase(dbFile: File): List<Array<Any?>> {
            val rows = mutableListOf<Array<Any?>>()
            try {
                val db = android.database.sqlite.SQLiteDatabase.openDatabase(
                    dbFile.absolutePath, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY
                )
                val cursor = db.rawQuery(
                    "SELECT id, file_name, status, latitude, longitude, address, user_text, created_at, retry_count FROM photos",
                    null
                )
                while (cursor.moveToNext()) {
                    rows.add(arrayOf(
                        cursor.getString(0),  // id
                        cursor.getString(1),  // file_name
                        cursor.getString(2),  // status
                        if (cursor.isNull(3)) null else cursor.getDouble(3),  // latitude
                        if (cursor.isNull(4)) null else cursor.getDouble(4),  // longitude
                        if (cursor.isNull(5)) null else cursor.getString(5),  // address
                        if (cursor.isNull(6)) null else cursor.getString(6),  // user_text
                        cursor.getLong(7),     // created_at
                        cursor.getInt(8)       // retry_count
                    ))
                }
                cursor.close()
                db.close()
                Log.d(TAG, "Read ${rows.size} photos from old DB")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read old DB: ${e.message}")
            }
            return rows
        }

        /**
         * Получить или создать passphrase для SQLCipher.
         * Хранится в EncryptedSharedPreferences (Android Keystore).
         */
        private fun getOrCreatePassphrase(context: Context): ByteArray {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            val prefs = EncryptedSharedPreferences.create(
                context,
                DB_PREFS,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )

            val existing = prefs.getString(KEY_DB_PASSPHRASE, null)
            if (existing != null) {
                return existing.toByteArray(Charsets.UTF_8)
            }

            // Генерировать случайную passphrase
            val random = SecureRandom()
            val bytes = ByteArray(32)
            random.nextBytes(bytes)
            val passphrase = bytes.joinToString("") { "%02x".format(it) }
            prefs.edit().putString(KEY_DB_PASSPHRASE, passphrase).apply()
            return passphrase.toByteArray(Charsets.UTF_8)
        }
    }
}
