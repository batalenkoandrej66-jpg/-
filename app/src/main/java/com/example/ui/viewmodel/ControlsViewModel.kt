package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.ControlPresetEntity
import com.example.data.local.PulseDeckRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ControlsUiState(
    val presets: List<ControlPresetEntity> = emptyList(),
    val selectedPresetId: Long? = null
) {
    val selectedPreset: ControlPresetEntity?
        get() = presets.find { it.id == selectedPresetId } ?: presets.firstOrNull()
}

class ControlsViewModel(
    private val repository: PulseDeckRepository
) : ViewModel() {

    private val selectedPresetId = MutableStateFlow<Long?>(null)
    private val _toastMessage = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toastMessage: SharedFlow<String> = _toastMessage.asSharedFlow()

    val uiState: StateFlow<ControlsUiState> = combine(
        repository.controlPresets,
        selectedPresetId
    ) { presets, selectedId ->
        ControlsUiState(
            presets = presets,
            selectedPresetId = selectedId ?: presets.firstOrNull()?.id
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ControlsUiState()
    )

    init {
        viewModelScope.launch {
            repository.ensureDefaultPresets()
        }
    }

    fun selectPreset(id: Long) {
        selectedPresetId.value = id
    }

    fun updatePreset(preset: ControlPresetEntity) {
        viewModelScope.launch {
            repository.savePreset(preset)
        }
    }

    fun updateCustomButtons(preset: ControlPresetEntity, encodedJson: String) {
        viewModelScope.launch {
            repository.savePreset(preset.copy(customButtonsJson = encodedJson))
        }
    }

    fun createPreset(name: String) {
        val cleanName = name.trim().ifBlank { "Мой пресет" }
        viewModelScope.launch {
            val id = repository.savePreset(
                ControlPresetEntity(
                    name = cleanName,
                    overlayOpacity = 0.72f,
                    controlScale = 1.0f,
                    mouseSensitivity = 1.35f,
                    invertYAxis = false,
                    deadzone = 0.12f,
                    hapticsEnabled = true,
                    showShoulderTriggers = true,
                    showDpad = true
                )
            )
            selectedPresetId.value = id
            _toastMessage.tryEmit("Создан пресет «$cleanName»")
        }
    }

    fun deletePreset(preset: ControlPresetEntity) {
        if (uiState.value.presets.size <= 1) {
            _toastMessage.tryEmit("Нельзя удалить последний пресет")
            return
        }
        viewModelScope.launch {
            repository.deletePresetById(preset.id)
            selectedPresetId.value = null
            _toastMessage.tryEmit("Пресет «${preset.name}» удалён")
        }
    }

    class Factory(private val repository: PulseDeckRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ControlsViewModel(repository) as T
        }
    }
}
