package com.rrrcamera.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrrcamera.app.data.model.MediaItem
import com.rrrcamera.app.data.repository.GalleryRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class GalleryViewModel(private val galleryRepository: GalleryRepository) : ViewModel() {

    private val _items = MutableStateFlow<List<MediaItem>>(emptyList())
    val items: StateFlow<List<MediaItem>> = _items.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    init {
        refresh()
    }

    /** Re-runs the query — called on init, and exposed so GalleryScreen can pull-to-refresh after returning from a capture. */
    fun refresh() {
        viewModelScope.launch {
            _isLoading.value = true
            _items.value = runCatching { galleryRepository.queryRecentMedia() }.getOrDefault(emptyList())
            _isLoading.value = false
        }
    }
}
