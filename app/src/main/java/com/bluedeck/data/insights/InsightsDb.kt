package com.bluedeck.data.insights

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/** One drive from Hyundai's EV trip log. Every measurement is optional because the US payload shape is unverified. */
@Entity(tableName = "trips", indices = [Index(value = ["vin", "startMs"], unique = true)])
data class TripEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vin: String,
    val startMs: Long,
    val distanceMi: Double? = null,
    val driveSeconds: Int? = null,
    val durationSeconds: Int? = null,
    val avgSpeedMph: Double? = null,
    val maxSpeedMph: Double? = null,
    val totalWh: Double? = null,
    val drivetrainWh: Double? = null,
    val climateWh: Double? = null,
    val accessoriesWh: Double? = null,
    val batteryCareWh: Double? = null,
    val regenWh: Double? = null,
    val odometer: Double? = null,
    /** The trip's JSON exactly as received, kept for debugging. Never written to logcat. */
    val rawJson: String = ""
)

/** A charging session recorded from cached status reads. */
@Entity(tableName = "charge_sessions", indices = [Index("vin"), Index("startMs")])
data class ChargeSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vin: String,
    val startMs: Long,
    val endMs: Long,
    val startSoc: Int,
    val endSoc: Int,
    val kwh: Double,
    val peakKw: Double? = null,
    val avgKw: Double? = null,
    /** "AC" or "DC". */
    val kind: String = "AC",
    val lat: Double? = null,
    val lon: Double? = null,
    val isHome: Boolean = false,
    /** Total price in dollars: computed from the home rate, or typed in for a public session. Null = not priced. */
    val priceUsd: Double? = null,
    val priceIsManual: Boolean = false,
    val odometer: Int? = null
)

/** HV and 12V levels read while the car sat, for the parked-drain monitor and the battery health trend. */
@Entity(tableName = "parked_samples", indices = [Index("vin"), Index("ts")])
data class ParkedSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val vin: String,
    val ts: Long,
    val hvSoc: Int,
    val twelveVSoc: Int? = null,
    val rangeMi: Double? = null,
    val odometer: Int? = null,
    val charging: Boolean = false,
    val ignitionOn: Boolean = false
)

/** Where the car was, kept on this phone only. */
@Entity(tableName = "location_points", indices = [Index("ts")])
data class LocationPointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    val lat: Double,
    val lon: Double
)

/** "Left home", "Arrived at work", "Moved while you were away". */
@Entity(tableName = "place_events", indices = [Index("ts")])
data class PlaceEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    val type: String,
    val placeName: String,
    val lat: Double,
    val lon: Double
)

@Dao
interface TripDao {
    @Query("SELECT * FROM trips WHERE vin = :vin ORDER BY startMs DESC")
    fun observe(vin: String): Flow<List<TripEntity>>
    @Query("SELECT * FROM trips WHERE vin = :vin ORDER BY startMs DESC")
    suspend fun all(vin: String): List<TripEntity>
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(trips: List<TripEntity>): List<Long>
    @Query("DELETE FROM trips")
    suspend fun clear()
}

@Dao
interface ChargeDao {
    @Query("SELECT * FROM charge_sessions WHERE vin = :vin ORDER BY startMs DESC")
    fun observe(vin: String): Flow<List<ChargeSessionEntity>>
    @Query("SELECT * FROM charge_sessions WHERE vin = :vin ORDER BY startMs DESC")
    suspend fun all(vin: String): List<ChargeSessionEntity>
    @Insert
    suspend fun insert(session: ChargeSessionEntity): Long
    @Query("UPDATE charge_sessions SET priceUsd = :price, priceIsManual = :manual WHERE id = :id")
    suspend fun setPrice(id: Long, price: Double?, manual: Boolean)
    @Query("DELETE FROM charge_sessions WHERE id = :id")
    suspend fun delete(id: Long)
    @Query("DELETE FROM charge_sessions")
    suspend fun clear()
}

@Dao
interface ParkedDao {
    @Query("SELECT * FROM parked_samples WHERE vin = :vin AND ts >= :since ORDER BY ts ASC")
    fun observeSince(vin: String, since: Long): Flow<List<ParkedSampleEntity>>
    @Query("SELECT * FROM parked_samples WHERE vin = :vin AND ts >= :since ORDER BY ts ASC")
    suspend fun since(vin: String, since: Long): List<ParkedSampleEntity>
    @Query("SELECT * FROM parked_samples WHERE vin = :vin ORDER BY ts ASC")
    suspend fun all(vin: String): List<ParkedSampleEntity>
    @Query("SELECT * FROM parked_samples WHERE vin = :vin ORDER BY ts DESC LIMIT 1")
    suspend fun latest(vin: String): ParkedSampleEntity?
    @Insert
    suspend fun insert(sample: ParkedSampleEntity)
    @Query("DELETE FROM parked_samples WHERE ts < :before")
    suspend fun deleteBefore(before: Long)
    @Query("DELETE FROM parked_samples")
    suspend fun clear()
}

@Dao
interface PlaceDao {
    @Query("SELECT * FROM place_events ORDER BY ts DESC LIMIT 200")
    fun observeEvents(): Flow<List<PlaceEventEntity>>
    @Insert
    suspend fun insertEvent(event: PlaceEventEntity)
    @Query("SELECT * FROM location_points ORDER BY ts DESC LIMIT 1")
    suspend fun lastPoint(): LocationPointEntity?
    @Query("SELECT * FROM location_points ORDER BY ts DESC LIMIT 500")
    fun observePoints(): Flow<List<LocationPointEntity>>
    @Insert
    suspend fun insertPoint(point: LocationPointEntity)
    @Query("DELETE FROM location_points WHERE ts < :before")
    suspend fun trimPoints(before: Long)
    @Query("DELETE FROM location_points")
    suspend fun clearPoints()
    @Query("DELETE FROM place_events")
    suspend fun clearEvents()
}

@Database(
    entities = [TripEntity::class, ChargeSessionEntity::class, ParkedSampleEntity::class, LocationPointEntity::class, PlaceEventEntity::class],
    version = 1,
    exportSchema = false
)
abstract class InsightsDatabase : RoomDatabase() {
    abstract fun trips(): TripDao
    abstract fun charges(): ChargeDao
    abstract fun parked(): ParkedDao
    abstract fun places(): PlaceDao
}

/** One database for the whole process, usable from Hilt, workers and receivers alike. */
object InsightsDb {
    @Volatile private var instance: InsightsDatabase? = null

    fun get(context: Context): InsightsDatabase =
        instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, InsightsDatabase::class.java, "insights.db")
                .fallbackToDestructiveMigration()
                .build()
                .also { instance = it }
        }
}
