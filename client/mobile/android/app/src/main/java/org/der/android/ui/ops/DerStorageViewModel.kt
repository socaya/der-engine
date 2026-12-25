package org.der.android.ui.ops

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.der.android.core.data.device.DeviceIdentity
import org.der.android.core.data.journal.CaptureJournalDao
import org.der.android.core.data.journal.CaptureJournalEntity
import org.der.android.core.data.network.ServerUrlRepository
import java.io.File
import javax.inject.Inject

/**
 * On-device storage inspector. Pure client-side -- aggregates
 * capture-journal counts + the app's data/cache footprint on disk.
 * Nothing crosses the network.
 */
@HiltViewModel
class DerStorageViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: CaptureJournalDao,
    private val serverUrl: ServerUrlRepository,
    private val identity: DeviceIdentity,
) : ViewModel() {

    data class UiState(
        val pendingCount: Int = 0,
        val sentCount: Int = 0,
        val failedCount: Int = 0,
        val cacheBytes: Long = 0,
        val dataBytes: Long = 0,
        val serverUrl: String = "",
        val deviceId: String = "",
        val refreshing: Boolean = true,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init { refresh() }

    fun refresh() {
        _state.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            val pending = dao.countByStatus(CaptureJournalEntity.STATUS_PENDING)
            val sent = dao.countByStatus(CaptureJournalEntity.STATUS_SENT)
            val failed = dao.countByStatus(CaptureJournalEntity.STATUS_FAILED)
            val url = serverUrl.current()
            val id = identity.deviceId().toString()
            val (cache, data) = withContext(Dispatchers.IO) {
                dirSize(context.cacheDir) to dirSize(context.dataDir)
            }
            _state.update {
                it.copy(
                    pendingCount = pending,
                    sentCount = sent,
                    failedCount = failed,
                    cacheBytes = cache,
                    dataBytes = data,
                    serverUrl = url,
                    deviceId = id,
                    refreshing = false,
                )
            }
        }
    }

    private fun dirSize(root: File?): Long {
        if (root == null || !root.exists()) return 0
        var total = 0L
        root.walkTopDown().forEach { if (it.isFile) total += it.length() }
        return total
    }

    companion object {
        fun formatBytes(bytes: Long): String {
            if (bytes < 1024) return "$bytes B"
            if (bytes < 1024 * 1024) return "%.1f KB".format(bytes / 1024.0)
            if (bytes < 1024L * 1024 * 1024) return "%.1f MB".format(bytes / (1024.0 * 1024))
            return "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
        }
    }
}
