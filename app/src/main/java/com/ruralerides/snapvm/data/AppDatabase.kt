package com.ruralerides.snapvm.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [VirtualMachineEntity::class, VmSnapshotEntity::class],
    version = 19,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun virtualMachineDao(): VirtualMachineDao

    companion object {
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN warmBootSnapshotTag TEXT NOT NULL DEFAULT 'warm_boot_state'")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN autoWarmResumeEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN l2CacheSizeMb INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN displayRenderScale REAL NOT NULL DEFAULT 1.0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN useUnixSocketVnc INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN micPassthroughEnabled INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN gamepadLayoutJson TEXT")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN useCustomTurnipDriver INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN useMemfdBackend INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN arm64Aarch64Off INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN virtualDisplayCount INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN ufsWriteBoosterEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN nativeContextGpuEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN autoCheckpointOnBoot INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN unattendedIsoPath TEXT")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN cloudInitIsoPath TEXT")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN luksEncrypted INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN scheduleEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN scheduledBootHour INTEGER NOT NULL DEFAULT 8")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN scheduledBootMinute INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN scheduledStopHour INTEGER NOT NULL DEFAULT 22")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN scheduledStopMinute INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN chargerOnlyMode INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN remoteIsoUrl TEXT")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN arm64ShimPath TEXT")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN audioLatencyMode TEXT NOT NULL DEFAULT 'LOW_LATENCY'")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN pinnedForWidget INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN arm64VectorMode TEXT NOT NULL DEFAULT 'OFF'")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN experimentalGicV5 INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN ufsHidEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN rtcDriftfixSlew INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN dynamicMonitorQmpObject INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN nfsDiskUrl TEXT")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN bootSplashImagePath TEXT")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN networkProfile TEXT NOT NULL DEFAULT 'SLIRP_NAT'")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN adBlockDnsEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN pcapCaptureEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN vmcoreinfoEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN vmFolderTag TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN startupChimeId TEXT NOT NULL DEFAULT 'NONE'")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN biometricLocked INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN dxvkHudEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN fexTsoMode TEXT NOT NULL DEFAULT 'FAST'")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN wineEsyncEnabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN lastQuickSnapshotTag TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN dexDisplayWidth INTEGER NOT NULL DEFAULT 1920")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN dexDisplayHeight INTEGER NOT NULL DEFAULT 1080")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN externalControllerMode INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN fastRdpMode INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN headlessNoVnc INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN qcow2ClusterSizeKb INTEGER NOT NULL DEFAULT 128")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN qcow2L2Cache32Mb INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN madvHugepageEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN userspaceExecutionMode TEXT NOT NULL DEFAULT 'PROTON_11_BIONIC_ARM64EC'")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN box64DynarecPreset TEXT NOT NULL DEFAULT 'PERFORMANCE'")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN box64DynaCacheEnabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN box64DynaCacheLimitMb INTEGER NOT NULL DEFAULT 512")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN fexSmcChecksMode TEXT NOT NULL DEFAULT 'MMAN'")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN fexHideHypervisorBit INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN fexDiskCacheEnabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN fexOryonRdseedFix INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN ntsyncAndroidEnabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN ntsyncSpinIters INTEGER NOT NULL DEFAULT 200")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN wine1122AvxWoW64MapEnabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN wine1123WaylandWin32uSwapchain INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN containerDisplayBackend TEXT NOT NULL DEFAULT 'WAYLAND_XDG_SHELL_V3'")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN forceSsbsEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN dxvkPresetMode TEXT NOT NULL DEFAULT 'DXVK_GPLASYNC'")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN dxvkLatencySleepEnabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN dxvkMinSwapchainLatencyEnabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN vkd3dNonBlockingFencePolling INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN adrenoDriverMode TEXT NOT NULL DEFAULT 'TURNIP_GEN8'")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN tuDebugSysmemEnabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN wrapperBlitEnabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN tuDebugNoLrzEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN disableSoftwareBcn INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN displayUpscalerMode TEXT NOT NULL DEFAULT 'QUALCOMM_SGSR'")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN guestRenderResolutionScale TEXT NOT NULL DEFAULT 'SCALE_720P'")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN targetGuestRefreshRateHz INTEGER NOT NULL DEFAULT 60")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN aaudioMmapExclusive INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN launcherLowRamMode INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN sharedBaseThinContainerEnabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN hardwareMouseCaptureEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN wineEnvironmentType TEXT NOT NULL DEFAULT 'GAMING'")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN hostToGuestClipboardSyncEnabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN gameStateUninterruptibleMode INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN legacyXpAcpiMode INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN disableAcpi INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN customDriverIsoUri TEXT")
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN customDriverIsoName TEXT")
            }
        }

        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN vramMb INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN highPriorityEmulation INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE virtual_machines ADD COLUMN snapQgeAhbEnabled INTEGER NOT NULL DEFAULT 1")
            }
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "snapvm_local_db"
                )
                    .addMigrations(
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11,
                        MIGRATION_11_12,
                        MIGRATION_12_13,
                        MIGRATION_13_14,
                        MIGRATION_14_15,
                        MIGRATION_15_16,
                        MIGRATION_16_17,
                        MIGRATION_17_18,
                        MIGRATION_18_19
                    )
                    .fallbackToDestructiveMigrationFrom(dropAllTables = true, 1, 2, 3, 4, 5, 6, 7)
                    .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
