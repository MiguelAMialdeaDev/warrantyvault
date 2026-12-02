package com.miguelcode.warrantyvault.feature.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.miguelcode.warrantyvault.domain.backup.WarrantyBackup
import com.miguelcode.warrantyvault.domain.model.Result
import com.miguelcode.warrantyvault.domain.repository.PreferencesRepository
import com.miguelcode.warrantyvault.domain.repository.WarrantyRepository
import com.miguelcode.warrantyvault.domain.usecase.DeleteWarrantyUseCase
import com.miguelcode.warrantyvault.domain.usecase.PremiumLimitReachedException
import com.miguelcode.warrantyvault.domain.usecase.SetWarrantyTrackingUseCase
import com.miguelcode.warrantyvault.domain.model.WarrantyTracking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class DetailViewModel(
    private val warrantyId: Long,
    private val warrantyRepository: WarrantyRepository,
    private val deleteWarrantyUseCase: DeleteWarrantyUseCase,
    private val setTrackingUseCase: SetWarrantyTrackingUseCase,
    private val backup: WarrantyBackup,
    private val preferencesRepository: PreferencesRepository
) : ViewModel() {

    private val _state = MutableStateFlow(DetailState())
    val state: StateFlow<DetailState> = _state.asStateFlow()

    /** El PDF para reclamar es de Premium; sin él se ofrece ir a la pantalla de planes. */
    val isPremium: StateFlow<Boolean> = preferencesRepository.isPremiumFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    init {
        observeWarranty()
    }

    /**
     * Suscribe al Flow del repo para que la pantalla se actualice automáticamente
     * cuando se edita la warranty desde otra pantalla (Edit → Save vuelve aquí
     * y el state refleja los cambios sin re-fetch manual).
     */
    private fun observeWarranty() {
        viewModelScope.launch {
            warrantyRepository.getWarrantyByIdFlow(warrantyId)
                // Un fallo leyendo Room cerraba la app; así se enseña el error genérico.
                .catch { e -> _state.update { it.copy(isLoading = false, error = e.message ?: "error") } }
                .collect { warranty ->
                if (warranty == null) {
                    // Si nunca llegamos a cargarla, el id no existe (garantía borrada
                    // antes de restaurar el estado, enlace viejo): sin marcarlo, ninguna
                    // rama de la pantalla se cumplía y quedaba completamente en blanco.
                    // Si ya la teníamos, fue un borrado desde otra pantalla y se conserva
                    // lo mostrado para no disparar la navegación si borramos nosotros.
                    _state.update { it.copy(isLoading = false, notFound = it.warranty == null) }
                } else {
                    _state.update { it.copy(isLoading = false, warranty = warranty) }
                }
            }
        }
    }

    fun onTrackingChange(tracking: WarrantyTracking) {
        val warranty = _state.value.warranty ?: return
        if (_state.value.isUpdatingTracking) return
        _state.update { it.copy(isUpdatingTracking = true) }
        viewModelScope.launch {
            val result = setTrackingUseCase(warranty, tracking)
            val message = when {
                result is Result.Error && result.exception is PremiumLimitReachedException ->
                    TrackingMessage.LimitReached
                result is Result.Error -> TrackingMessage.Failed
                tracking == WarrantyTracking.ARCHIVED -> TrackingMessage.Archived
                else -> null
            }
            // La garantía en pantalla se actualiza sola: el Flow de Room re-emite.
            _state.update { it.copy(isUpdatingTracking = false, trackingMessage = message) }
        }
    }

    /** PDF solo de esta garantía, para llevar a la tienda o al servicio técnico. */
    fun exportPdf(uri: String) {
        if (_state.value.isExportingPdf) return
        _state.update { it.copy(isExportingPdf = true) }
        viewModelScope.launch {
            val message = when {
                // Se lee de nuevo: el selector de documentos puede tardar o matar el proceso.
                !preferencesRepository.isPremium() -> TrackingMessage.Failed
                backup.exportPdf(uri, warrantyId) is Result.Success -> TrackingMessage.PdfSaved
                else -> TrackingMessage.Failed
            }
            _state.update { it.copy(isExportingPdf = false, trackingMessage = message) }
        }
    }

    fun onTrackingMessageShown() {
        _state.update { it.copy(trackingMessage = null) }
    }

    fun onDelete() {
        val warranty = _state.value.warranty ?: return
        viewModelScope.launch {
            _state.update { it.copy(isDeleting = true) }
            when (val result = deleteWarrantyUseCase(warranty)) {
                is Result.Success -> _state.update { it.copy(isDeleting = false, isDeleted = true) }
                is Result.Error -> _state.update {
                    // Snackbar y no state.error: error es para fallos de carga y sustituía
                    // el detalle por una pantalla de error fija, sin poder reintentar.
                    it.copy(isDeleting = false, trackingMessage = TrackingMessage.Failed)
                }
            }
        }
    }
}
