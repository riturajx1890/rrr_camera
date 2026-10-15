package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrrcamera.app.profiles.BaseFilter
import com.rrrcamera.app.ui.theme.CameraBackground
import com.rrrcamera.app.ui.theme.CameraOnSurfaceMuted

/**
 * Bottom sheet listing all filters split into Free/Premium rows — replaces
 * the always-visible horizontal FilterStrip that used to sit below the
 * viewfinder, matching the reference app's layout (tap the filter icon to
 * open this, tap a filter to select it and dismiss).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterSelectorSheet(
    filters: List<BaseFilter>,
    selectedFilter: BaseFilter?,
    isPremiumUser: Boolean,
    onFilterSelected: (BaseFilter) -> Unit,
    onDismiss: () -> Unit,
    sheetState: SheetState
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CameraBackground
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(
                text = "FILTERS",
                color = CameraOnSurfaceMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 12.dp)
            )

            val (free, premium) = filters.partition { !it.isPremium }
            FilterRow(
                label = "Free",
                filters = free,
                selectedFilter = selectedFilter,
                isPremiumUser = isPremiumUser,
                onFilterSelected = { onFilterSelected(it); onDismiss() }
            )
            if (premium.isNotEmpty()) {
                FilterRow(
                    label = "Premium",
                    filters = premium,
                    selectedFilter = selectedFilter,
                    isPremiumUser = isPremiumUser,
                    onFilterSelected = { onFilterSelected(it); onDismiss() },
                    modifier = Modifier.padding(top = 16.dp)
                )
            }
        }
    }
}

@Composable
private fun FilterRow(
    label: String,
    filters: List<BaseFilter>,
    selectedFilter: BaseFilter?,
    isPremiumUser: Boolean,
    onFilterSelected: (BaseFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = label.uppercase(),
            color = CameraOnSurfaceMuted.copy(alpha = 0.7f),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 0.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(filters, key = { it.id }) { filter ->
                FilterThumbnail(
                    filter = filter,
                    isSelected = filter.id == selectedFilter?.id,
                    isLocked = filter.isPremium && !isPremiumUser,
                    onClick = { onFilterSelected(filter) }
                )
            }
        }
    }
}
