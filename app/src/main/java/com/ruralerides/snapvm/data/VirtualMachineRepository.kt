package com.ruralerides.snapvm.data

import kotlinx.coroutines.flow.Flow

class VirtualMachineRepository(private val dao: VirtualMachineDao) {
    val allVirtualMachines: Flow<List<VirtualMachineEntity>> = dao.getAllVirtualMachines()
    val allSnapshots: Flow<List<VmSnapshotEntity>> = dao.getAllSnapshots()

    suspend fun insertVm(vm: VirtualMachineEntity): Long = dao.insertVm(vm)

    suspend fun updateVm(vm: VirtualMachineEntity) = dao.updateVm(vm)

    suspend fun deleteVmById(id: Int) {
        dao.deleteSnapshotsForVm(id)
        dao.deleteVmById(id)
    }

    suspend fun insertSnapshot(snapshot: VmSnapshotEntity): Long = dao.insertSnapshot(snapshot)

    suspend fun deleteSnapshotById(id: Int) = dao.deleteSnapshotById(id)

    suspend fun deleteSnapshotsForVm(vmId: Int) = dao.deleteSnapshotsForVm(vmId)
}
