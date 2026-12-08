package io.legado.app.ui.widget.dialog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.help.storage.BackupSensitiveData
import io.legado.app.ui.widget.components.dialog.MultiSelectGroup
import io.legado.app.ui.widget.components.dialog.MultiSelectItem

/**
 * 敏感开关加入现有可滚动列表，避免固定在弹窗头部挤占小屏内容。
 * 不提供 fileName、rawSize 或库存数量，开关不会成为待打包的伪文件。
 */
@Composable
internal fun backupSensitiveOptionsGroup(): MultiSelectGroup {
    val group = stringResource(R.string.backup_sensitive_group)
    val credentials = stringResource(R.string.backup_sensitive_credentials)
    val credentialsDescription = stringResource(R.string.backup_sensitive_credentials_description)
    val sourceVariables = stringResource(R.string.backup_sensitive_source_variables)
    val sourceDescription = stringResource(R.string.backup_sensitive_source_variables_description)
    val bookVariables = stringResource(R.string.backup_sensitive_book_variables)
    val bookDescription = stringResource(R.string.backup_sensitive_book_variables_description)
    return remember(
        group, credentials, credentialsDescription, sourceVariables, sourceDescription,
        bookVariables, bookDescription
    ) {
        MultiSelectGroup(
            name = group,
            items = listOf(
                MultiSelectItem(
                    key = BackupSensitiveData.CREDENTIALS_KEY,
                    title = credentials,
                    subtitle = credentialsDescription,
                    group = group,
                ),
                MultiSelectItem(
                    key = BackupSensitiveData.SOURCE_VARIABLES_KEY,
                    title = sourceVariables,
                    subtitle = sourceDescription,
                    group = group,
                ),
                MultiSelectItem(
                    key = BackupSensitiveData.BOOK_VARIABLES_KEY,
                    title = bookVariables,
                    subtitle = bookDescription,
                    group = group,
                ),
            ),
        )
    }
}