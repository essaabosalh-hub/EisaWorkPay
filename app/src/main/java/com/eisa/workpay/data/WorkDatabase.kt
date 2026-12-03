package com.eisa.workpay.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

@Entity(tableName = "shifts", indices = [Index("workDate")])
data class ShiftEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workDate: String,
    val hours: Double,
    val note: String = ""
)

@Entity(tableName = "wage_rates", indices = [Index("effectiveFrom")])
data class WageRateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val effectiveFrom: String,
    val hourlyRate: Double,
    val currency: String,
    val overtimeEnabled: Boolean = false,
    val overtimeMultiplier: Double = 1.5
)

@Entity(tableName = "app_settings")
data class SettingsEntity(
    @PrimaryKey val id: Int = 1,
    val monthlyHourGoal: Double = 180.0,
    val darkMode: Boolean = false
)

@Dao
interface WorkDao {
    @Query("SELECT * FROM shifts ORDER BY workDate DESC, id DESC") fun shifts(): Flow<List<ShiftEntity>>
    @Query("SELECT * FROM wage_rates ORDER BY effectiveFrom DESC") fun wages(): Flow<List<WageRateEntity>>
    @Query("SELECT * FROM app_settings WHERE id = 1") fun settings(): Flow<SettingsEntity?>
    @Insert suspend fun addShift(item: ShiftEntity): Long
    @Update suspend fun updateShift(item: ShiftEntity)
    @Query("DELETE FROM shifts WHERE id = :id") suspend fun deleteShift(id: Long)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putWage(item: WageRateEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putSettings(item: SettingsEntity)
    @Query("SELECT * FROM shifts ORDER BY workDate, id") suspend fun allShifts(): List<ShiftEntity>
    @Query("SELECT * FROM wage_rates ORDER BY effectiveFrom") suspend fun allWages(): List<WageRateEntity>
    @Query("SELECT * FROM app_settings WHERE id = 1") suspend fun getSettings(): SettingsEntity?
    @Query("DELETE FROM shifts") suspend fun clearShifts()
    @Query("DELETE FROM wage_rates") suspend fun clearWages()
    @Insert suspend fun insertShifts(items: List<ShiftEntity>)
    @Insert suspend fun insertWages(items: List<WageRateEntity>)
    @Query("SELECT * FROM shifts WHERE workDate >= :from AND workDate < :until ORDER BY workDate, id") suspend fun shiftsBetween(from: String, until: String): List<ShiftEntity>
}

@Database(entities = [ShiftEntity::class, WageRateEntity::class, SettingsEntity::class], version = 1, exportSchema = true)
abstract class WorkDatabase : RoomDatabase() {
    abstract fun dao(): WorkDao
    companion object {
    @Volatile private var INSTANCE: WorkDatabase? = null
    fun get(context: Context): WorkDatabase = INSTANCE ?: synchronized(this) {
        INSTANCE ?: Room.databaseBuilder(context.applicationContext, WorkDatabase::class.java, "eisa_workpay.db").build().also { INSTANCE = it }
    }
    }
}

fun cycleStart(date: LocalDate): LocalDate = if (date.dayOfMonth >= 25) date.withDayOfMonth(25) else date.minusMonths(1).withDayOfMonth(25)
fun cycleEndExclusive(start: LocalDate): LocalDate = start.plusMonths(1).withDayOfMonth(25)
fun cycleLabel(start: LocalDate): String = "${start.monthValue}/${start.year}"
