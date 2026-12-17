package com.ruralerides.snapvm.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface VirtualMachineDao {
    @Query("SELECT * FROM virtual_machines ORDER BY createdAt DESC")
    fun getAllVirtualMachines(): Flow<List<VirtualMachineEntity>>

    @Query("SELECT * FROM virtual_machines WHERE id = :id LIMIT 1")
    suspend fun getVmById(id: Int): VirtualMachineEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVm(vm: VirtualMachineEntity): Long

    @Update
    suspend fun updateVm(vm: VirtualMachineEntity)

    @Query("DELETE FROM virtual_machines WHERE id = :id")
    suspend fun deleteVmById(id: Int)

    @Query("SELECT * FROM vm_snapshots ORDER BY createdAt DESC")
    fun getAllSnapshots(): Flow<List<VmSnapshotEntity>>

    @Query("SELECT * FROM vm_snapshots WHERE vmId = :vmId ORDER BY createdAt DESC")
    fun getSnapshotsForVm(vmId: Int): Flow<List<VmSnapshotEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSnapshot(snapshot: VmSnapshotEntity): Long

    @Query("DELETE FROM vm_snapshots WHERE id = :id")
    suspend fun deleteSnapshotById(id: Int)

    @Query("DELETE FROM vm_snapshots WHERE vmId = :vmId")
    suspend fun deleteSnapshotsForVm(vmId: Int)
}
