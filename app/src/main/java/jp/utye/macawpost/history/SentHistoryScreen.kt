package jp.utye.macawpost.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import jp.utye.macawpost.AppState

@Composable
fun SentHistoryScreen(
    state: AppState.SentHistory,
    onBack: () -> Unit,
    onToggleSelect: (String) -> Unit,
    onDeleteSingle: (String) -> Unit,
    onDeleteSelected: () -> Unit,
    onConfirmDelete: (List<SentHistoryEntry>) -> Unit,
    onCancelDelete: () -> Unit,
    formatFileSize: (Long) -> String,
) {
    val confirmingTargets = state.confirmingTargets
    if (confirmingTargets != null) {
        DeleteConfirmScreen(
            targets = confirmingTargets,
            onConfirm = { onConfirmDelete(confirmingTargets) },
            onCancel = onCancelDelete,
        )
        return
    }

    val selectedCount = state.selectedKeys.size
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Button(onClick = onBack) {
                Text("← 戻る")
            }
            Text(
                "送信済み",
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(modifier = Modifier.height(1.dp))
        }

        state.resultMessage?.let { message ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        if (selectedCount > 0) {
            val selectedEntries = state.entries.filter { it.key in state.selectedKeys }
            val summary = summarizeDeleteTargets(selectedEntries)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "${summary.count}件 選択中（${formatDeleteSizeMb(summary.totalBytes)}）",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(
                    onClick = onDeleteSelected,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("まとめてスマホから削除")
                }
            }
        }

        HorizontalDivider()

        when {
            state.isLoading -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator()
                Spacer(modifier = Modifier.height(12.dp))
                Text("履歴を確認しています")
            }
            state.entries.isEmpty() -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("送信済みのファイルはまだありません")
            }
            else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(state.entries, key = { it.key }) { entry ->
                    SentHistoryRow(
                        entry = entry,
                        selected = entry.key in state.selectedKeys,
                        onToggleSelect = { onToggleSelect(entry.key) },
                        onDeleteSingle = { onDeleteSingle(entry.key) },
                        formatFileSize = formatFileSize,
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun SentHistoryRow(
    entry: SentHistoryEntry,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onDeleteSingle: () -> Unit,
    formatFileSize: (Long) -> String,
) {
    val isDimmed = entry.deviceStatus != DeviceFileStatus.PRESENT
    val statusLabel = when (entry.deviceStatus) {
        DeviceFileStatus.PRESENT -> null
        DeviceFileStatus.DELETED_FROM_PHONE -> "スマホから削除済み"
        DeviceFileStatus.MISSING -> "もうスマホにはありません"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (entry.canDeleteFromPhone) {
                    Modifier.clickable(onClick = onToggleSelect)
                } else {
                    Modifier
                },
            )
            .alpha(if (isDimmed) 0.5f else 1f)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = selected && entry.canDeleteFromPhone,
            onCheckedChange = if (entry.canDeleteFromPhone) {
                { onToggleSelect() }
            } else {
                null
            },
            enabled = entry.canDeleteFromPhone,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = entry.record.displayName,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${formatSentAt(entry.record.sentAtEpochMillis)} ・ ${formatFileSize(entry.record.sizeBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "送信先: ${extractRemoteFolder(entry.record.remotePath)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (statusLabel != null) {
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        if (entry.canDeleteFromPhone) {
            OutlinedButton(onClick = onDeleteSingle) {
                Text("スマホから削除")
            }
        }
    }
}

@Composable
private fun DeleteConfirmScreen(
    targets: List<SentHistoryEntry>,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val summary = summarizeDeleteTargets(targets)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "スマホから削除しますか？",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "${summary.count}件（合計 ${formatDeleteSizeMb(summary.totalBytes)}）がスマホ本体から消えます。",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "サーバーには残ります。",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(16.dp),
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "このあとAndroidの削除確認画面が出ます。そこで許可するとスマホから削除されます。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(32.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp),
            ) {
                Text(
                    "やめる",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Button(
                onClick = onConfirm,
                enabled = summary.count > 0,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp),
            ) {
                Text(
                    "削除する",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}
