package io.legado.app.help.storage

/** 手动备份的明确目标；Both 始终按两个目标各自的选择分别打包。 */
enum class BackupTarget {
    Local,
    WebDav,
    Both
}
