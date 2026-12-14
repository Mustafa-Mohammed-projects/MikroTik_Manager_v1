package com.mikrotik.manager.data.local

import androidx.room.*
import com.mikrotik.manager.core.KeystoreCipher
import com.mikrotik.manager.domain.model.*
import com.mikrotik.manager.domain.repository.RouterRepository
import com.mikrotik.manager.domain.repository.VoucherRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// ------------------------------------------------------------------ entities

@Entity(tableName = "routers")
data class RouterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val host: String,
    val port: Int,
    val username: String,
    val passwordEnc: String,          // AES-GCM via Android Keystore
    val useSsl: Boolean,
    val trustSelfSigned: Boolean
)

@Entity(tableName = "profile_prices", primaryKeys = ["routerId", "profileName"])
data class ProfilePriceEntity(
    val routerId: Long,
    val profileName: String,
    val price: Double
)

@Entity(tableName = "batches")
data class BatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val routerId: Long,
    val tag: String,
    val createdAt: Long,
    val profile: String,
    val count: Int,
    val price: Double,
    val mode: String,
    val limitUptime: String,
    val limitBytes: Long
)

@Entity(
    tableName = "vouchers",
    foreignKeys = [ForeignKey(
        entity = BatchEntity::class,
        parentColumns = ["id"],
        childColumns = ["batchId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("batchId")]
)
data class VoucherEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val batchId: Long,
    val username: String,
    val password: String
)

@Entity(tableName = "card_templates")
data class TemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val columns: Int,
    val rows: Int,
    val networkName: String,
    val supportPhone: String,
    val showPrice: Boolean,
    val showQr: Boolean,
    val loginHost: String,
    val logoPath: String?,
    val accent: Long
)

// ------------------------------------------------------------------ DAOs

@Dao
interface RouterDao {
    @Query("SELECT * FROM routers ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<RouterEntity>>

    @Query("SELECT * FROM routers WHERE id = :id")
    suspend fun get(id: Long): RouterEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: RouterEntity): Long

    @Query("DELETE FROM routers WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface PriceDao {
    @Query("SELECT * FROM profile_prices WHERE routerId = :routerId")
    suspend fun all(routerId: Long): List<ProfilePriceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: ProfilePriceEntity)

    @Query("DELETE FROM profile_prices WHERE routerId = :routerId AND profileName = :name")
    suspend fun delete(routerId: Long, name: String)
}

@Dao
abstract class BatchDao {
    @Query("SELECT * FROM batches WHERE routerId = :routerId ORDER BY createdAt DESC")
    abstract fun observe(routerId: Long): Flow<List<BatchEntity>>

    @Query("SELECT * FROM batches WHERE routerId = :routerId ORDER BY createdAt DESC")
    abstract suspend fun all(routerId: Long): List<BatchEntity>

    @Query("SELECT * FROM batches WHERE id = :id")
    abstract suspend fun get(id: Long): BatchEntity?

    @Insert
    abstract suspend fun insertBatch(b: BatchEntity): Long

    @Insert
    abstract suspend fun insertVouchers(v: List<VoucherEntity>)

    @Query("SELECT * FROM vouchers WHERE batchId = :batchId ORDER BY id")
    abstract suspend fun vouchers(batchId: Long): List<VoucherEntity>

    @Query("DELETE FROM batches WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Transaction
    open suspend fun insertWithVouchers(b: BatchEntity, vouchers: List<Voucher>): Long {
        val id = insertBatch(b)
        insertVouchers(vouchers.map { VoucherEntity(batchId = id, username = it.username, password = it.password) })
        return id
    }
}

@Dao
interface TemplateDao {
    @Query("SELECT * FROM card_templates ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<TemplateEntity>>

    @Query("SELECT * FROM card_templates WHERE id = :id")
    suspend fun get(id: Long): TemplateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: TemplateEntity): Long

    @Query("DELETE FROM card_templates WHERE id = :id")
    suspend fun delete(id: Long)
}

@Database(
    entities = [RouterEntity::class, ProfilePriceEntity::class, BatchEntity::class,
        VoucherEntity::class, TemplateEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun routerDao(): RouterDao
    abstract fun priceDao(): PriceDao
    abstract fun batchDao(): BatchDao
    abstract fun templateDao(): TemplateDao
}

// ------------------------------------------------------------------ repositories

class RouterRepositoryImpl(
    private val dao: RouterDao,
    private val cipher: KeystoreCipher
) : RouterRepository {

    private fun RouterEntity.toDomain(): Router {
        val pw = try { cipher.decrypt(passwordEnc) } catch (_: Exception) { "" }
        return Router(id, name, host, port, username, pw, useSsl, trustSelfSigned)
    }

    override fun observeAll(): Flow<List<Router>> = dao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun get(id: Long): Router? = dao.get(id)?.toDomain()

    override suspend fun save(router: Router): Long = dao.upsert(
        RouterEntity(
            id = router.id, name = router.name, host = router.host, port = router.port,
            username = router.username, passwordEnc = cipher.encrypt(router.password),
            useSsl = router.useSsl, trustSelfSigned = router.trustSelfSigned
        )
    )

    override suspend fun delete(id: Long) = dao.delete(id)
}

class VoucherRepositoryImpl(private val db: AppDatabase) : VoucherRepository {

    private fun BatchEntity.toDomain() = VoucherBatch(
        id, routerId, tag, createdAt, profile, count, price,
        try { VoucherMode.valueOf(mode) } catch (_: Exception) { VoucherMode.USER_PASS },
        limitUptime, limitBytes
    )

    private fun TemplateEntity.toDomain() = CardTemplate(
        id, name, columns, rows, networkName, supportPhone, showPrice, showQr, loginHost, logoPath, accent
    )

    override fun observeBatches(routerId: Long) =
        db.batchDao().observe(routerId).map { l -> l.map { it.toDomain() } }

    override suspend fun batches(routerId: Long) = db.batchDao().all(routerId).map { it.toDomain() }

    override suspend fun getBatch(id: Long) = db.batchDao().get(id)?.toDomain()

    override suspend fun vouchers(batchId: Long) =
        db.batchDao().vouchers(batchId).map { Voucher(it.username, it.password) }

    override suspend fun saveBatch(batch: VoucherBatch, vouchers: List<Voucher>): Long =
        db.batchDao().insertWithVouchers(
            BatchEntity(
                routerId = batch.routerId, tag = batch.tag, createdAt = batch.createdAt,
                profile = batch.profile, count = batch.count, price = batch.price,
                mode = batch.mode.name, limitUptime = batch.limitUptime, limitBytes = batch.limitBytes
            ),
            vouchers
        )

    override suspend fun deleteBatch(id: Long) = db.batchDao().delete(id)

    override fun observeTemplates() = db.templateDao().observeAll().map { l -> l.map { it.toDomain() } }

    override suspend fun getTemplate(id: Long) = db.templateDao().get(id)?.toDomain()

    override suspend fun saveTemplate(template: CardTemplate): Long = db.templateDao().upsert(
        TemplateEntity(
            template.id, template.name, template.columns, template.rows, template.networkName,
            template.supportPhone, template.showPrice, template.showQr, template.loginHost,
            template.logoPath, template.accent
        )
    )

    override suspend fun deleteTemplate(id: Long) = db.templateDao().delete(id)

    override suspend fun prices(routerId: Long): Map<String, Double> =
        db.priceDao().all(routerId).associate { it.profileName to it.price }

    override suspend fun setPrice(routerId: Long, profile: String, price: Double) =
        db.priceDao().upsert(ProfilePriceEntity(routerId, profile, price))

    override suspend fun deletePrice(routerId: Long, profile: String) =
        db.priceDao().delete(routerId, profile)
}
