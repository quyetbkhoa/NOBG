package com.nobg.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FilterBottomSheet(
    viewModel: MainViewModel,
    onDismiss: () -> Unit
) {
    val userSystemFilters by viewModel.userSystemFilters.collectAsState()
    val disabledFilters by viewModel.disabledFilters.collectAsState()
    val powerStateFilters by viewModel.powerStateFilters.collectAsState()
    val nobgStateFilters by viewModel.nobgStateFilters.collectAsState()
    val frozenShelfFilters by viewModel.frozenShelfFilters.collectAsState()
    val strictLockFilters by viewModel.strictLockFilters.collectAsState()
    val hiddenFilter by viewModel.hiddenFilter.collectAsState()
    val activeFilterCount by viewModel.activeFilterCount.collectAsState()
    val nobgModeEnabled by viewModel.nobgModeEnabled.collectAsState()
    val freezerShelfEnabled by viewModel.freezerShelfEnabled.collectAsState()
    val matchedCount = viewModel.appList.collectAsState().value.size

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .widthIn(max = PremiumDimens.ContentMaxWidth)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Pinned Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Bộ lọc ứng dụng",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (activeFilterCount > 0) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(
                                    text = "$activeFilterCount đang chọn",
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "Đóng")
                    }
                }

                HorizontalDivider(
                    thickness = 0.75.dp,
                    color = MaterialTheme.colorScheme.outlineVariant
                )

                // Scrollable filter groups
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .padding(bottom = 86.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilterGroupCard(title = "Hạn chế tối đa (Khóa chạy ngầm)") {
                        FilterChipFlow(
                            options = StrictLockFilterOption.entries,
                            selectedSet = strictLockFilters,
                            onToggle = { opt ->
                                val current = viewModel.strictLockFilters.value
                                viewModel.strictLockFilters.value =
                                    if (opt in current) current - opt else current + opt
                            },
                            getLabel = { it.label }
                        )
                    }

                    FilterGroupCard(title = "Chế độ pin Android") {
                        FilterChipFlow(
                            options = PowerStateFilterOption.entries,
                            selectedSet = powerStateFilters,
                            onToggle = { opt ->
                                val current = viewModel.powerStateFilters.value
                                viewModel.powerStateFilters.value =
                                    if (opt in current) current - opt else current + opt
                            },
                            getLabel = { it.label }
                        )
                    }

                    FilterGroupCard(title = "Loại ứng dụng") {
                        FilterChipFlow(
                            options = UserSystemFilterOption.entries,
                            selectedSet = userSystemFilters,
                            onToggle = { opt ->
                                val current = viewModel.userSystemFilters.value
                                viewModel.userSystemFilters.value =
                                    if (opt in current) current - opt else current + opt
                            },
                            getLabel = { it.label }
                        )
                    }

                    if (nobgModeEnabled) {
                        FilterGroupCard(title = "Trạng thái NOBG") {
                            FilterChipFlow(
                                options = NobgStateFilterOption.entries,
                                selectedSet = nobgStateFilters,
                                onToggle = { opt ->
                                    val current = viewModel.nobgStateFilters.value
                                    viewModel.nobgStateFilters.value =
                                        if (opt in current) current - opt else current + opt
                                },
                                getLabel = { it.label }
                            )
                        }
                    }

                    if (freezerShelfEnabled) {
                        FilterGroupCard(title = "Kệ Đóng Băng") {
                            FilterChipFlow(
                                options = FrozenShelfFilterOption.entries,
                                selectedSet = frozenShelfFilters,
                                onToggle = { opt ->
                                    val current = viewModel.frozenShelfFilters.value
                                    viewModel.frozenShelfFilters.value =
                                        if (opt in current) current - opt else current + opt
                                },
                                getLabel = { it.label }
                            )
                        }
                    }

                    FilterGroupCard(title = "Trạng thái vô hiệu hóa") {
                        FilterChipFlow(
                            options = DisabledFilterOption.entries,
                            selectedSet = disabledFilters,
                            onToggle = { opt ->
                                val current = viewModel.disabledFilters.value
                                viewModel.disabledFilters.value =
                                    if (opt in current) current - opt else current + opt
                            },
                            getLabel = { it.label }
                        )
                    }

                    FilterGroupCard(title = "Ứng dụng ẩn") {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            HiddenFilterOption.entries.forEach { opt ->
                                val isSelected = opt == hiddenFilter
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { viewModel.hiddenFilter.value = opt },
                                    shape = RoundedCornerShape(10.dp),
                                    label = {
                                        Text(
                                            opt.label,
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    },
                                    leadingIcon = if (isSelected) {
                                        {
                                            Icon(
                                                Icons.Filled.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else null
                                )
                            }
                        }
                    }
                }
            }

            // Floating Action Bar (always visible above navigation bar)
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 8.dp,
                tonalElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { viewModel.clearAllFilters() },
                        enabled = activeFilterCount > 0,
                        modifier = Modifier.weight(0.42f),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Icon(
                            Icons.Filled.DeleteSweep,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Xóa lọc", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }

                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.weight(0.58f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            "Áp dụng ($matchedCount)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterGroupCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            content()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> FilterChipFlow(
    options: List<T>,
    selectedSet: Set<T>,
    onToggle: (T) -> Unit,
    getLabel: (T) -> String
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        options.forEach { opt ->
            val isSelected = opt in selectedSet
            FilterChip(
                selected = isSelected,
                onClick = { onToggle(opt) },
                shape = RoundedCornerShape(10.dp),
                label = {
                    Text(
                        getLabel(opt),
                        style = MaterialTheme.typography.labelMedium
                    )
                },
                leadingIcon = if (isSelected) {
                    {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                } else null
            )
        }
    }
}
