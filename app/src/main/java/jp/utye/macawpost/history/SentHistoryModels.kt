package jp.utye.macawpost.history

import jp.utye.macawpost.data.UploadHistoryRecord
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class DeviceFileStatus {
    PRESENT,
    MISSING,
    DELETED_FROM_PHONE,
}

data class SentHistoryEntry(
    val record: UploadHistoryRecord,
    val deviceStatus: DeviceFileStatus,
) {
    val key: String
        get() = record.historyKey

    val canDeleteFromPhone: Boolean
        get() = isEligibleForDeletion(
            record = record,
            deviceFileExists = deviceStatus == DeviceFileStatus.PRESENT,
        )
}

data class DeleteTargetSummary(
    val count: Int,
    val totalBytes: Long,
)

data class DeleteReconciliation(
    val deletedKeys: Set<String>,
    val remainingKeys: Set<String>,
    val alreadyMissingKeys: Set<String>,
    val cancelled: Boolean,
)

private val SENT_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm", Locale.JAPAN)
        .withZone(ZoneId.of("Asia/Tokyo"))

/**
 * 送信履歴から削除対象にできるかを判定する。
 * 安全条件:
 * - サーバー到達のサイズ確認ができている（sizeConfirmed == true）
 * - まだ「スマホから削除済み」と記録されていない
 * - 端末上にファイルがまだ存在する
 */
fun isEligibleForDeletion(
    record: UploadHistoryRecord,
    deviceFileExists: Boolean,
): Boolean =
    record.sizeConfirmed &&
        record.deletedFromPhoneAtEpochMillis == null &&
        deviceFileExists

/**
 * 端末側の存在確認結果から表示ステータスを決める。
 */
fun classifyDeviceFileStatus(
    record: UploadHistoryRecord,
    deviceFileExists: Boolean,
): DeviceFileStatus = when {
    record.deletedFromPhoneAtEpochMillis != null -> DeviceFileStatus.DELETED_FROM_PHONE
    deviceFileExists -> DeviceFileStatus.PRESENT
    else -> DeviceFileStatus.MISSING
}

/**
 * 送信履歴一覧に表示するレコードを絞り込み、新しい順に並べる。
 * 安全条件: サイズ確認できていない（sizeConfirmed == false）履歴は出さない。
 */
fun filterDisplayableHistory(records: List<UploadHistoryRecord>): List<UploadHistoryRecord> =
    records
        .filter { it.sizeConfirmed }
        .sortedByDescending { it.sentAtEpochMillis }

/**
 * 削除確認画面に出す件数と合計バイト数を集計する。
 * 念のため削除適格な項目だけを集計対象にする。
 */
fun summarizeDeleteTargets(entries: List<SentHistoryEntry>): DeleteTargetSummary {
    val eligible = entries.filter { it.canDeleteFromPhone }
    return DeleteTargetSummary(
        count = eligible.size,
        totalBytes = eligible.sumOf { it.record.sizeBytes.coerceAtLeast(0L) },
    )
}

/**
 * システムの削除確認ダイアログ終了後の状態を照合する。
 * - キャンセルされた場合は何も削除済みにせず、履歴も変更しない。
 * - 許可された場合も、実際に消えた分とまだ残っている分を分けて返す。
 */
fun reconcileDeleteResult(
    targets: List<SentHistoryEntry>,
    cancelled: Boolean,
    existsAfterDelete: Map<String, Boolean>,
): DeleteReconciliation {
    val eligibleTargets = targets.filter { it.record.sizeConfirmed && it.record.deletedFromPhoneAtEpochMillis == null }
    if (cancelled) {
        return DeleteReconciliation(
            deletedKeys = emptySet(),
            remainingKeys = eligibleTargets.map { it.key }.toSet(),
            alreadyMissingKeys = emptySet(),
            cancelled = true,
        )
    }

    val deletedKeys = linkedSetOf<String>()
    val remainingKeys = linkedSetOf<String>()
    val alreadyMissingKeys = linkedSetOf<String>()

    for (entry in eligibleTargets) {
        if (entry.deviceStatus == DeviceFileStatus.MISSING) {
            alreadyMissingKeys += entry.key
            continue
        }
        val stillExists = existsAfterDelete[entry.key] ?: true
        if (stillExists) {
            remainingKeys += entry.key
        } else {
            deletedKeys += entry.key
        }
    }

    return DeleteReconciliation(
        deletedKeys = deletedKeys,
        remainingKeys = remainingKeys,
        alreadyMissingKeys = alreadyMissingKeys,
        cancelled = false,
    )
}

/**
 * 削除結果をユーザーに分かりやすく伝えるメッセージを作成する。
 * 一部だけ成功した場合は、消えた分と残った分を分けて表示する。
 */
fun formatDeleteResultMessage(reconciliation: DeleteReconciliation): String {
    if (reconciliation.cancelled) {
        return "削除をやめました。スマホにもサーバーにも残っています。"
    }
    val deletedCount = reconciliation.deletedKeys.size
    val remainingCount = reconciliation.remainingKeys.size
    val missingCount = reconciliation.alreadyMissingKeys.size

    return buildList {
        if (deletedCount > 0) {
            add("${deletedCount}件をスマホから削除しました（サーバーには残っています）")
        }
        if (remainingCount > 0) {
            add("${remainingCount}件はスマホに残りました")
        }
        if (missingCount > 0) {
            add("${missingCount}件はもうスマホにはありません")
        }
        if (isEmpty()) {
            add("削除したファイルはありませんでした")
        }
    }.joinToString("。")
}

fun extractRemoteFolder(remotePath: String): String {
    val trimmed = remotePath.trim('/')
    val index = trimmed.lastIndexOf('/')
    return if (index > 0) trimmed.substring(0, index) else "/"
}

fun formatSentAt(epochMillis: Long): String =
    if (epochMillis > 0L) SENT_DATE_FORMATTER.format(Instant.ofEpochMilli(epochMillis)) else "-"

fun formatDeleteSizeMb(totalBytes: Long): String {
    val safeBytes = totalBytes.coerceAtLeast(0L)
    val mb = safeBytes / (1024.0 * 1024.0)
    return if (safeBytes > 0L && mb < 0.1) {
        "約0.1 MB未満"
    } else {
        String.format(Locale.JAPAN, "%.1f MB", mb)
    }
}
