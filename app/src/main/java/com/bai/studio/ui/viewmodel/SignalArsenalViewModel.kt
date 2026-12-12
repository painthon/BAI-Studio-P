package com.bai.studio.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bai.studio.ble.BruceProtocol
import com.bai.studio.ble.DeviceFileSystem
import com.bai.studio.domain.model.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SignalArsenalViewModel @Inject constructor(
    private val fileSystem: DeviceFileSystem,
    private val bruceProtocol: BruceProtocol
) : ViewModel() {

    private val _selectedType = MutableStateFlow(SignalType.SUBGHZ)
    val selectedType: StateFlow<SignalType> = _selectedType.asStateFlow()

    private val _signals = MutableStateFlow<List<SignalCapture>>(emptyList())
    val signals: StateFlow<List<SignalCapture>> = _signals.asStateFlow()

    private val _selectedSignal = MutableStateFlow<SignalCapture?>(null)
    val selectedSignal: StateFlow<SignalCapture?> = _selectedSignal.asStateFlow()

    private val _waveformData = MutableStateFlow<WaveformData?>(null)
    val waveformData: StateFlow<WaveformData?> = _waveformData.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isReplaying = MutableStateFlow(false)
    val isReplaying: StateFlow<Boolean> = _isReplaying.asStateFlow()

    private val _isSynthesizing = MutableStateFlow(false)
    val isSynthesizing: StateFlow<Boolean> = _isSynthesizing.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _replaySuccess = MutableStateFlow<String?>(null)
    val replaySuccess: StateFlow<String?> = _replaySuccess.asStateFlow()

    private val _selectedSignalPaths = MutableStateFlow<Set<String>>(emptySet())
    val selectedSignalPaths: StateFlow<Set<String>> = _selectedSignalPaths.asStateFlow()

    private val _isSelectionMode = MutableStateFlow(false)
    val isSelectionMode: StateFlow<Boolean> = _isSelectionMode.asStateFlow()

    // Filtered signals based on search
    val filteredSignals: StateFlow<List<SignalCapture>> = combine(
        _signals,
        _searchQuery
    ) { signals, query ->
        if (query.isBlank()) {
            signals
        } else {
            signals.filter { signal ->
                signal.name.contains(query, ignoreCase = true) ||
                getSignalSubtitle(signal).contains(query, ignoreCase = true)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    // Signal counts per type
    private val _signalCounts = MutableStateFlow<Map<SignalType, Int>>(emptyMap())
    val signalCounts: StateFlow<Map<SignalType, Int>> = _signalCounts.asStateFlow()

    init {
        loadSignalCounts()
        loadSignals(SignalType.SUBGHZ)
    }

    fun selectType(type: SignalType) {
        _selectedType.value = type
        _selectedSignal.value = null
        _waveformData.value = null
        loadSignals(type)
    }

    fun selectSignal(signal: SignalCapture) {
        _selectedSignal.value = signal
        loadWaveform(signal)
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun clearSelection() {
        _selectedSignal.value = null
        _waveformData.value = null
    }

    fun refresh() {
        loadSignalCounts()
        loadSignals(_selectedType.value)
    }

    private fun loadSignalCounts() {
        viewModelScope.launch {
            val counts = mutableMapOf<SignalType, Int>()
            SignalType.entries.forEach { type ->
                val seenPaths = mutableSetOf<String>()
                var count = 0
                type.scanDirectories.forEach { dir ->
                    val result = fileSystem.listDirectory(dir)
                    if (result.isSuccess) {
                        result.getOrDefault(emptyList())
                            .filter { !it.isDirectory && it.name.endsWith(type.extension, ignoreCase = true) }
                            .forEach { entry ->
                                if (seenPaths.add(entry.path)) {
                                    count++
                                }
                            }
                    }
                }
                counts[type] = count
            }
            _signalCounts.value = counts
        }
    }

    private fun loadSignals(type: SignalType) {
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null

            try {
                var anyDirSucceeded = false
                var lastFailure: Throwable? = null
                val filesByPath = linkedMapOf<String, FileEntry>()

                type.scanDirectories.forEach { dir ->
                    val result = fileSystem.listDirectory(dir)
                    if (result.isSuccess) {
                        anyDirSucceeded = true
                        result.getOrThrow()
                            .filter { !it.isDirectory && it.name.endsWith(type.extension, ignoreCase = true) }
                            .forEach { file ->
                                filesByPath.putIfAbsent(file.path, file)
                            }
                    } else if (lastFailure == null) {
                        lastFailure = result.exceptionOrNull()
                    }
                }

                if (!anyDirSucceeded && filesByPath.isEmpty()) {
                    _signals.value = emptyList()
                    lastFailure?.message?.let { msg ->
                        _error.value = msg
                    }
                    return@launch
                }

                val entries = filesByPath.values.toList()
                val batchResults = fileSystem.readFilesBatch(entries)
                val loadedSignals = entries.mapNotNull { file ->
                    val contentResult = batchResults[file.path] ?: return@mapNotNull null
                    if (contentResult.isFailure) return@mapNotNull null
                    parseSignalContent(contentResult.getOrThrow(), file.path, file.name, type)
                }

                _signals.value = loadedSignals.sortedByDescending { it.timestamp }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = "Failed to load signals: ${e.message}"
                _signals.value = emptyList()
            } finally {
                _isLoading.value = false
            }
        }
    }

    private fun parseSignalContent(
        content: String,
        path: String,
        name: String,
        type: SignalType
    ): SignalCapture? {
        val baseName = name.removeSuffix(type.extension)
        return when (type) {
            SignalType.SUBGHZ -> SignalParser.parseSubGhz(content, path, baseName)
            SignalType.INFRARED -> SignalParser.parseInfrared(content, path, baseName).firstOrNull()
            SignalType.NFC -> SignalParser.parseNfc(content, path, baseName)
            SignalType.RFID -> SignalParser.parseRfid(content, path, baseName)
            SignalType.IBUTTON -> SignalParser.parseIButton(content, path, baseName)
        }
    }

    private fun loadWaveform(signal: SignalCapture) {
        viewModelScope.launch {
            _waveformData.value = when (signal) {
                is SignalCapture.SubGhz -> {
                    signal.rawData?.let { SignalParser.rawToWaveform(it) }
                }
                is SignalCapture.Infrared -> {
                    signal.rawData?.let { SignalParser.rawToWaveform(it) }
                }
                else -> null
            }
        }
    }

    fun replaySignal(signal: SignalCapture) {
        viewModelScope.launch {
            _isReplaying.value = true
            _error.value = null
            _replaySuccess.value = null

            try {
                val result = bruceProtocol.executeSignalCapture(signal)
                if (result.isSuccess) {
                    _replaySuccess.value = when (signal) {
                        is SignalCapture.SubGhz ->
                            "Transmitted ${signal.name} at ${formatFrequency(signal.frequency)}"
                        is SignalCapture.Infrared ->
                            "Sent IR: ${signal.name} (${signal.protocol})"
                        is SignalCapture.Nfc ->
                            "NFC emulation started: ${signal.name}"
                        is SignalCapture.Rfid ->
                            "RFID emulation started: ${signal.name}"
                        is SignalCapture.IButton ->
                            "iButton emulation started: ${signal.name}"
                    }
                } else {
                    _error.value = result.exceptionOrNull()?.message
                        ?: "Hardware replay failed for ${signal.name}"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = "Replay failed: ${e.message}"
            } finally {
                _isReplaying.value = false
            }
        }
    }

    fun synthesizeDeBruijnSweep(
        protocol: SubGhzPayloadGenerator.DeBruijnProtocol,
        frequencyHz: Long = protocol.defaultFrequencyHz,
        autoTransmit: Boolean = false
    ) {
        viewModelScope.launch {
            _isSynthesizing.value = true
            _error.value = null
            _replaySuccess.value = null

            try {
                val content = SubGhzPayloadGenerator.buildDeBruijnSubContent(
                    protocol = protocol,
                    frequencyHz = frequencyHz
                )
                val freqMhz = String.format(java.util.Locale.US, "%.2f", frequencyHz / 1_000_000.0)
                    .replace('.', '_')
                val path = "${SignalType.SUBGHZ.directory}/debruijn_${protocol.id}_${freqMhz}mhz.sub"

                val writeResult = fileSystem.writeFile(path, content)
                if (writeResult.isFailure) {
                    _error.value = writeResult.exceptionOrNull()?.message
                        ?: "Failed to write De Bruijn payload to $path"
                    return@launch
                }

                loadSignalCounts()
                if (_selectedType.value == SignalType.SUBGHZ) {
                    loadSignals(SignalType.SUBGHZ)
                }

                if (autoTransmit) {
                    val txResult = bruceProtocol.transmitSubGhz(path)
                    if (txResult.isSuccess) {
                        _replaySuccess.value = "De Bruijn sweep transmitted (${protocol.displayName} @ ${formatFrequency(frequencyHz)})"
                    } else {
                        _error.value = txResult.exceptionOrNull()?.message
                            ?: "Saved $path, but transmit failed"
                    }
                } else {
                    _replaySuccess.value = "Saved De Bruijn sweep: ${path.substringAfterLast("/")}"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = "Synthesis failed: ${e.message}"
            } finally {
                _isSynthesizing.value = false
            }
        }
    }

    fun demodulateAndCleanSignal(signal: SignalCapture.SubGhz) {
        viewModelScope.launch {
            _isSynthesizing.value = true
            _error.value = null
            _replaySuccess.value = null

            try {
                val readResult = fileSystem.readFile(signal.path)
                if (readResult.isFailure) {
                    _error.value = readResult.exceptionOrNull()?.message
                        ?: "Failed to read ${signal.path}"
                    return@launch
                }
                val rawContent = readResult.getOrThrow()
                val demod = com.bai.studio.domain.protocol.RawSubGhzDemodulator.demodulate(rawContent)
                val cleanedContent = com.bai.studio.domain.protocol.RawSubGhzDemodulator.buildCleanedRawSubContent(rawContent)
                if (cleanedContent == null) {
                    _error.value = "No valid RAW OOK pulse stream found to trim/demodulate"
                    return@launch
                }

                val basePath = signal.path.removeSuffix(".sub").removeSuffix(".SUB")
                val cleanPath = if (basePath.endsWith("_clean")) "${basePath}.sub" else "${basePath}_clean.sub"
                val writeResult = fileSystem.writeFile(cleanPath, cleanedContent)
                if (writeResult.isFailure) {
                    _error.value = writeResult.exceptionOrNull()?.message
                        ?: "Failed to save cleaned signal to $cleanPath"
                    return@launch
                }

                loadSignalCounts()
                if (_selectedType.value == SignalType.SUBGHZ) {
                    loadSignals(SignalType.SUBGHZ)
                }

                _replaySuccess.value = if (demod != null) {
                    "Demodulated ${demod.protocolName} (${demod.bitLength}-bit Key ${demod.hexKey}, TE=${demod.teUs}us, ${demod.repeatCount}x) -> ${cleanPath.substringAfterLast("/")}"
                } else {
                    "Trimmed RF noise -> ${cleanPath.substringAfterLast("/")}"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = "RAW demodulation failed: ${e.message}"
            } finally {
                _isSynthesizing.value = false
            }
        }
    }

    fun deleteSignal(signal: SignalCapture) {
        viewModelScope.launch {
            try {
                val result = fileSystem.delete(signal.path)
                if (result.isSuccess) {
                    _signals.value = _signals.value.filter { it.path != signal.path }
                    _selectedSignalPaths.value = _selectedSignalPaths.value - signal.path
                    if (_selectedSignal.value?.path == signal.path) {
                        _selectedSignal.value = null
                        _waveformData.value = null
                    }
                    loadSignalCounts()
                } else {
                    _error.value = "Failed to delete signal"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = "Delete failed: ${e.message}"
            }
        }
    }

    fun setSelectionMode(enabled: Boolean) {
        _isSelectionMode.value = enabled
        if (!enabled) {
            _selectedSignalPaths.value = emptySet()
        }
    }

    fun toggleSignalSelection(path: String) {
        _isSelectionMode.value = true
        val current = _selectedSignalPaths.value
        _selectedSignalPaths.value = if (path in current) current - path else current + path
    }

    fun selectAllVisibleSignals() {
        _isSelectionMode.value = true
        _selectedSignalPaths.value = filteredSignals.value.map { it.path }.toSet()
    }

    fun clearSignalSelection() {
        _selectedSignalPaths.value = emptySet()
        _isSelectionMode.value = false
    }

    fun deleteSelectedSignals() {
        val paths = _selectedSignalPaths.value
        if (paths.isEmpty()) return
        val targets = _signals.value.filter { it.path in paths }
        deleteSignalBatch(targets)
    }

    fun deleteAllVisibleSignals() {
        val targets = filteredSignals.value
        if (targets.isEmpty()) return
        deleteSignalBatch(targets)
    }

    private fun deleteSignalBatch(targets: List<SignalCapture>) {
        viewModelScope.launch {
            var deletedCount = 0
            val deletedPaths = mutableSetOf<String>()
            var lastError: String? = null
            for (signal in targets) {
                try {
                    val result = fileSystem.delete(signal.path)
                    if (result.isSuccess) {
                        deletedPaths.add(signal.path)
                        deletedCount++
                    } else {
                        lastError = result.exceptionOrNull()?.message ?: "Failed to delete ${signal.name}"
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e.message
                }
            }
            if (deletedPaths.isNotEmpty()) {
                _signals.value = _signals.value.filterNot { it.path in deletedPaths }
                if (_selectedSignal.value?.path in deletedPaths) {
                    _selectedSignal.value = null
                    _waveformData.value = null
                }
                loadSignalCounts()
            }
            _selectedSignalPaths.value = emptySet()
            _isSelectionMode.value = false
            if (deletedCount == targets.size) {
                _replaySuccess.value = "Deleted $deletedCount signal${if (deletedCount == 1) "" else "s"}"
            } else {
                _error.value = if (deletedCount > 0) {
                    "Deleted $deletedCount/${targets.size} signals (${lastError ?: "some failed"})"
                } else {
                    "Delete failed: ${lastError ?: "unable to remove signals"}"
                }
            }
        }
    }

    fun clearError() {
        _error.value = null
    }

    fun clearReplaySuccess() {
        _replaySuccess.value = null
    }

    companion object {
        fun formatFrequency(hz: Long): String {
            return when {
                hz >= 1_000_000_000 -> String.format(java.util.Locale.US, "%.3f GHz", hz / 1_000_000_000.0)
                hz >= 1_000_000 -> String.format(java.util.Locale.US, "%.3f MHz", hz / 1_000_000.0)
                hz >= 1_000 -> String.format(java.util.Locale.US, "%.3f kHz", hz / 1_000.0)
                else -> "$hz Hz"
            }
        }

        fun getSignalSubtitle(signal: SignalCapture): String {
            return when (signal) {
                is SignalCapture.SubGhz -> "${signal.protocol} @ ${formatFrequency(signal.frequency)}"
                is SignalCapture.Infrared -> "${signal.protocol} - ${signal.command}"
                is SignalCapture.Nfc -> "${signal.deviceType} - ${signal.uid}"
                is SignalCapture.Rfid -> "${signal.protocol} - ${signal.keyData}"
                is SignalCapture.IButton -> "${signal.protocol} - ${signal.keyData}"
            }
        }

        fun getSignalIcon(type: SignalType): String {
            return when (type) {
                SignalType.SUBGHZ -> "📡"
                SignalType.INFRARED -> "🔴"
                SignalType.NFC -> "📱"
                SignalType.RFID -> "🏷️"
                SignalType.IBUTTON -> "🔑"
            }
        }
    }
}
