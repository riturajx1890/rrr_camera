package com.rrrcamera.app.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import com.rrrcamera.app.domain.usecase.ApplyFilterUseCase
import com.rrrcamera.app.profiles.BaseFilter
import com.rrrcamera.app.profiles.FilterRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "FilterViewModel"

class FilterViewModel(
    private val applyFilterUseCase: ApplyFilterUseCase
) : ViewModel() {

    val filterList: List<BaseFilter> = FilterRegistry.all

    // TEMPORARY: all filters unlocked for testing, ahead of real Play Billing
    // (Step 34). The gating logic below is untouched — flip this back to
    // false (or wire it to BillingManager's purchase state) to restore it;
    // no other code needs to change.
    private val _isPremiumUser = MutableStateFlow(true)
    val isPremiumUser: StateFlow<Boolean> = _isPremiumUser.asStateFlow()

    private val _selectedFilter = MutableStateFlow(filterList.firstOrNull())
    val selectedFilter: StateFlow<BaseFilter?> = _selectedFilter.asStateFlow()

    fun selectFilter(filter: BaseFilter) {
        if (filter.isPremium && !_isPremiumUser.value) {
            Log.d(TAG, "selectFilter: blocked — '${filter.id}' is premium and not unlocked")
            return
        }
        Log.d(TAG, "selectFilter: ${filter.id}")
        _selectedFilter.value = filter
        applyFilterUseCase(filter)
    }
}
