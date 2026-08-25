package com.rrrcamera.app.ui.component.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.rrrcamera.app.profiles.BaseFilter

@Composable
fun FilterStrip(
    filters: List<BaseFilter>,
    selectedFilter: BaseFilter?,
    isPremiumUser: Boolean,
    onFilterSelected: (BaseFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp),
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
