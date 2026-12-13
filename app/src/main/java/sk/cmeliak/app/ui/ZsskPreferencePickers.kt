package sk.cmeliak.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import sk.cmeliak.app.R
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.OneUiDialogWindowBlur
import sk.cmeliak.app.ui.theme.OneUiInsetDivider
import sk.cmeliak.app.webview.ZsskAgeCategory
import sk.cmeliak.app.webview.ZsskDiscountPreference

@Composable
fun ZsskDiscountPickerDialog(
    options: List<ZsskDiscountPreference>,
    selected: ZsskDiscountPreference?,
    unsetLabel: String? = null,
    onSelect: (ZsskDiscountPreference?) -> Unit,
    onDismiss: () -> Unit
) {
    val grouped = ZsskDiscountPreference.grouped(options)
    ScrollablePickerDialogShell(
        title = stringResource(R.string.picker_zssk_discount_title),
        onDismiss = onDismiss
    ) {
        if (unsetLabel != null) {
            item(key = "discount_unset") {
                PickerOptionRow(
                    label = unsetLabel,
                    isSelected = selected == null,
                    onClick = { onSelect(null) }
                )
            }
        }
        grouped.forEach { (group, groupOptions) ->
            group.headerRes?.let { headerRes ->
                item(key = "header_${group.name}") {
                    Text(
                        text = stringResource(headerRes),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 2.dp)
                    )
                }
            }
            items(groupOptions, key = { it.id }) { disc ->
                PickerOptionRow(
                    label = stringResource(disc.labelRes),
                    isSelected = selected == disc,
                    onClick = { onSelect(disc) }
                )
            }
        }
    }
}

@Composable
fun ZsskAgeCategoryPickerDialog(
    selected: ZsskAgeCategory,
    onSelect: (ZsskAgeCategory) -> Unit,
    onDismiss: () -> Unit
) {
    ScrollablePickerDialogShell(
        title = stringResource(R.string.picker_zssk_age_title),
        onDismiss = onDismiss
    ) {
        items(ZsskAgeCategory.entries, key = { it.id }) { cat ->
            PickerOptionRow(
                label = stringResource(cat.labelRes),
                isSelected = selected == cat,
                onClick = { onSelect(cat) }
            )
        }
    }
}

@Composable
private fun ScrollablePickerDialogShell(
    title: String,
    onDismiss: () -> Unit,
    content: LazyListScope.() -> Unit
) {
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.72f).dp.coerceIn(280.dp, 540.dp)

    Dialog(onDismissRequest = onDismiss) {
        OneUiDialogWindowBlur(enabled = isOneUi)
        Surface(
            shape = RoundedCornerShape(if (isOneUi) 26.dp else 22.dp),
            color = if (isOneUi) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.common_close))
                    }
                }
                if (isOneUi) {
                    OneUiInsetDivider()
                } else {
                    HorizontalDivider()
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    content = content
                )
            }
        }
    }
}

@Composable
private fun PickerOptionRow(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val bgColor = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val fgColor = if (isSelected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                color = fgColor,
                maxLines = 2,
                modifier = Modifier.weight(1f)
            )
            if (isSelected) {
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = fgColor,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
