package io.legado.app.ui.config

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.text.InputType
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import androidx.core.view.MenuProvider
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppWebDav
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.storage.Backup
import io.legado.app.help.storage.BackupConfig
import io.legado.app.help.storage.BackupTarget
import io.legado.app.help.storage.BookCacheSelectorConfig
import io.legado.app.help.storage.ImportOldData
import io.legado.app.help.storage.Restore
import io.legado.app.help.storage.RestoreProgress
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.dialogs.selector
import io.legado.app.lib.permission.Permissions
import io.legado.app.lib.permission.PermissionsCompat
import io.legado.app.lib.prefs.fragment.PreferenceFragment
import io.legado.app.lib.theme.primaryColor
import io.legado.app.ui.about.AppLogDialog
import io.legado.app.help.storage.RestorePolicy
import io.legado.app.ui.config.backup.BackupTargetSheet
import io.legado.app.ui.config.backup.RestoreFileSelectorDialogFragment
import io.legado.app.ui.config.backup.RestoreTargetSheet
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.widget.dialog.BackupInfoDialog
import io.legado.app.ui.widget.dialog.BackupSelectorDialog
import io.legado.app.ui.widget.dialog.WaitDialog
import io.legado.app.utils.FileDoc
import io.legado.app.utils.addPasswordVisibilityToggle
import io.legado.app.utils.applyTopBarTint
import io.legado.app.utils.checkWrite
import io.legado.app.utils.getPrefString
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.launch
import io.legado.app.utils.setEdgeEffectColor
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.showHelp
import io.legado.app.utils.toEditable
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx


class BackupConfigFragment : PreferenceFragment(),
    SharedPreferences.OnSharedPreferenceChangeListener,
    MenuProvider {

    private val viewModel by activityViewModels<ConfigViewModel>()
    private val waitDialog by lazy { WaitDialog(requireContext()) }
    private var backupJob: Job? = null
    private var restoreJob: Job? = null
    private var backupPathJob: Job? = null
    private var pendingBackupTarget: BackupTarget? = null
    private var pendingBackupLegacy: Boolean? = null
    private var operationId = 0

    private fun isBusy(): Boolean = backupJob?.isActive == true ||
        restoreJob?.isActive == true || backupPathJob?.isActive == true

    private fun updateWaitDialog(prefix: String, itemName: String, operation: Int) {
        val hostView = view ?: return
        hostView.post {
            if (view === hostView && operationId == operation) {
                waitDialog.setText("$prefix：$itemName")
            }
        }
    }

    private fun updateRestoreProgress(progress: RestoreProgress, operation: Int) {
        val hostView = view ?: return
        hostView.post {
            if (view === hostView && operationId == operation) {
                waitDialog.setProgress(progress.stage, progress.completed, progress.total)
            }
        }
    }

    private fun showWaitDialog(stage: String, onCancel: () -> Unit): Int {
        operationId++
        waitDialog.clearProgress().setText(stage)
        waitDialog.setOnCancelListener { onCancel() }
        waitDialog.show()
        return operationId
    }

    private fun finishWaitDialog(operation: Int) {
        if (operation != operationId) return
        operationId++
        waitDialog.clearProgress().dismiss()
    }

    private val selectBackupPath = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            if (uri.isContentScheme()) {
                AppConfig.backupPath = uri.toString()
            } else {
                AppConfig.backupPath = uri.path
            }
        }
    }
    private val backupDir = registerForActivityResult(HandleFileContract()) { result ->
        val target = pendingBackupTarget
        val legacyLocalOnly = pendingBackupLegacy
        pendingBackupTarget = null
        pendingBackupLegacy = null
        if (target != null) {
            result.uri?.let { uri ->
                val path = if (uri.isContentScheme()) uri.toString() else uri.path
                if (path != null) {
                    AppConfig.backupPath = path
                    startBackup(path, target, legacyLocalOnly)
                }
            }
        }
    }
    private val restoreDoc = registerForActivityResult(HandleFileContract()) { result ->
        result.uri?.let { uri ->
            if (AppConfig.restoreShowSelector) {
                showRestoreFileSelector(uri)
            } else {
                restoreFromUri(uri)
            }
        }
    }
    private val restoreOld = registerForActivityResult(HandleFileContract()) {
        it.uri?.let { uri ->
            ImportOldData.importUri(appCtx, uri)
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        pendingBackupTarget = savedInstanceState?.getString(STATE_BACKUP_TARGET)?.let { name ->
            BackupTarget.entries.firstOrNull { it.name == name }
        }
        pendingBackupLegacy = savedInstanceState?.takeIf { it.containsKey(STATE_BACKUP_LEGACY) }
            ?.getBoolean(STATE_BACKUP_LEGACY)
        addPreferencesFromResource(R.xml.pref_config_backup)
        findPreference<EditTextPreference>(PreferKey.webDavPassword)?.let {
            it.setOnBindEditTextListener { editText ->
                editText.inputType =
                    InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_CLASS_TEXT
                editText.setSelection(editText.text.length)
                editText.addPasswordVisibilityToggle()
            }
        }
        findPreference<EditTextPreference>(PreferKey.backupPassword)?.let { pref ->
            // 值存在 LocalConfig（隔离在 local_plus），不进默认 prefs、也不进 config.xml 备份
            pref.summary = backupPasswordSummary(LocalConfig.password)
            pref.setOnBindEditTextListener { editText ->
                editText.inputType =
                    InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_CLASS_TEXT
                editText.setText(LocalConfig.password ?: "")
                editText.addPasswordVisibilityToggle()
            }
            pref.setOnPreferenceChangeListener { preference, value ->
                val password = value?.toString()?.takeIf { it.isNotBlank() }
                LocalConfig.password = password
                (preference as EditTextPreference).summary = backupPasswordSummary(password)
                false
            }
        }
        findPreference<EditTextPreference>(PreferKey.webDavDir)?.let {
            it.setOnBindEditTextListener { editText ->
                editText.text = AppConfig.webDavDir?.toEditable()
                editText.setSelection(editText.text.length)
            }
        }
        findPreference<EditTextPreference>(PreferKey.webDavDeviceName)?.let {
            it.setOnBindEditTextListener { editText ->
                editText.text = AppConfig.webDavDeviceName?.toEditable()
                editText.setSelection(editText.text.length)
            }
        }
        upPreferenceSummary(PreferKey.webDavUrl, getPrefString(PreferKey.webDavUrl))
        upPreferenceSummary(PreferKey.webDavAccount, getPrefString(PreferKey.webDavAccount))
        upPreferenceSummary(PreferKey.webDavPassword, getPrefString(PreferKey.webDavPassword))
        upPreferenceSummary(PreferKey.webDavDir, AppConfig.webDavDir)
        upPreferenceSummary(PreferKey.webDavDeviceName, AppConfig.webDavDeviceName)
        upPreferenceSummary(PreferKey.backupPath, getPrefString(PreferKey.backupPath))
        upAutoBackupTargetsSummary()
        findPreference<io.legado.app.lib.prefs.Preference>("web_dav_backup")?.let { pref ->
            pref.setSummary(R.string.backup_destination_summary)
            pref.onLongClick {
                appCtx.toastOnUi(R.string.backup_local_only)
                backup(true)
                true
            }
        }
        findPreference<Preference>("web_dav_restore")
            ?.setSummary(R.string.restore_destination_summary)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        activity?.setTitle(R.string.backup_restore)
        childFragmentManager.setFragmentResultListener(
            BackupTargetSheet.REQUEST_KEY, viewLifecycleOwner,
        ) { _, result ->
            val target = BackupTarget.entries.firstOrNull {
                it.name == result.getString(BackupTargetSheet.KEY_TARGET)
            } ?: return@setFragmentResultListener
            requestBackup(target)
        }
        childFragmentManager.setFragmentResultListener(
            RestoreTargetSheet.REQUEST_KEY, viewLifecycleOwner,
        ) { _, result ->
            if (isBusy() || pendingBackupTarget != null || childFragmentManager.isStateSaved) {
                return@setFragmentResultListener
            }
            val target = RestoreTargetSheet.Target.entries.firstOrNull {
                it.name == result.getString(RestoreTargetSheet.KEY_TARGET)
            } ?: return@setFragmentResultListener
            when (target) {
                RestoreTargetSheet.Target.Local -> restoreFromLocal()
                RestoreTargetSheet.Target.WebDav -> restoreFromNetwork()
            }
        }
        childFragmentManager.setFragmentResultListener(
            RestoreFileSelectorDialogFragment.RELEASE_REQUEST, viewLifecycleOwner,
        ) { _, result ->
            result.getString(RestoreFileSelectorDialogFragment.RELEASE_PATH)?.let { path ->
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        Restore.releasePreparedSelection(path)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLog.put("清理恢复副本失败", e)
                    }
                }
            }
        }
        preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(this)
        listView.setEdgeEffectColor(primaryColor)
        activity?.addMenuProvider(this, viewLifecycleOwner)
        if (!LocalConfig.backupHelpVersionIsLast) {
            showHelp("webDavHelp")
        }
    }

    override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
        menuInflater.inflate(R.menu.backup_restore, menu)
        menu.applyTopBarTint(requireContext())
    }

    override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
        when (menuItem.itemId) {
            R.id.menu_help -> {
                showHelp("webDavHelp")
                return true
            }

            R.id.menu_log -> showDialogFragment<AppLogDialog>()
        }
        return false
    }

    override fun onDestroy() {
        super.onDestroy()
        preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(this)
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        when (key) {
            PreferKey.backupPath -> upPreferenceSummary(key, getPrefString(key))
            PreferKey.webDavUrl,
            PreferKey.webDavAccount,
            PreferKey.webDavPassword,
            PreferKey.webDavDir -> listView.post {
                upPreferenceSummary(key, appCtx.getPrefString(key))
                viewModel.upWebDavConfig()
            }

            PreferKey.webDavDeviceName -> upPreferenceSummary(key, getPrefString(key))
            PreferKey.autoBackup,
            PreferKey.autoBackupLocal,
            PreferKey.autoBackupCloud -> upAutoBackupTargetsSummary()
        }
    }

    private fun backupPasswordSummary(password: String?): String =
        if (password.isNullOrBlank()) {
            getString(R.string.backup_password_unset)
        } else {
            "*".repeat(password.length.coerceIn(1, 12))
        }

    private fun upPreferenceSummary(preferenceKey: String, value: String?) {
        val preference = findPreference<Preference>(preferenceKey) ?: return
        when (preferenceKey) {
            PreferKey.webDavUrl ->
                if (value.isNullOrBlank()) {
                    preference.summary = getString(R.string.web_dav_url_s)
                } else {
                    preference.summary = value
                }

            PreferKey.webDavAccount ->
                if (value.isNullOrBlank()) {
                    preference.summary = getString(R.string.web_dav_account_s)
                } else {
                    preference.summary = value
                }

            PreferKey.webDavPassword ->
                if (value.isNullOrEmpty()) {
                    preference.summary = getString(R.string.web_dav_pw_s)
                } else {
                    preference.summary = "*".repeat(value.length)
                }

            PreferKey.webDavDir -> preference.summary = when (value) {
                null -> "legado"
                else -> value
            }

            else -> {
                if (preference is ListPreference) {
                    val index = preference.findIndexOfValue(value)
                    // Set the summary to reflect the new value.
                    preference.summary = if (index >= 0) preference.entries[index] else null
                } else {
                    preference.summary = value
                }
            }
        }
    }

    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        when (preference.key) {
            PreferKey.backupPath -> selectBackupPath.launch()
            PreferKey.restoreIgnore -> backupIgnore()
            PreferKey.autoBackupTargets -> showAutoBackupTargetsDialog()
            "backup_selector" -> showBackupSelector()
            "book_cache_selector" -> showBookCacheSelector()
            "web_dav_backup" -> backup()
            "web_dav_restore" -> restore()
            "import_old" -> restoreOld.launch()
            "viewBackupInfo" -> showBackupInfo()
            "viewRestoreInfo" -> showRestoreInfo()
        }
        return super.onPreferenceTreeClick(preference)
    }

    /**
     * 备份忽略设置
     */
    private fun backupIgnore() {
        val checkedItems = BooleanArray(BackupConfig.ignoreKeys.size) {
            BackupConfig.ignoreConfig[BackupConfig.ignoreKeys[it]] ?: false
        }
        alert(R.string.restore_ignore) {
            multiChoiceItems(BackupConfig.ignoreTitle, checkedItems) { _, which, isChecked ->
                BackupConfig.ignoreConfig[BackupConfig.ignoreKeys[which]] = isChecked
            }
            onDismiss {
                BackupConfig.saveIgnoreConfig()
            }
        }
    }

    /**
     * 自动备份目标设置。
     *
     * 总开关 [PreferKey.autoBackup] 之上再分「本地 / 云」两个子开关：
     * 只有总开关开启时这里选中的目标才会在退出时自动备份。
     * 用传统多选弹窗一次勾选两个目标，勾选即时生效。
     */
    private fun showAutoBackupTargetsDialog() {
        val titles = arrayOf(
            getString(R.string.backup_scope_local),
            getString(R.string.backup_scope_webdav)
        )
        val checked = booleanArrayOf(AppConfig.autoBackupLocal, AppConfig.autoBackupCloud)
        alert(R.string.auto_backup_targets_title) {
            multiChoiceItems(titles, checked) { _, which, isChecked ->
                when (which) {
                    0 -> AppConfig.autoBackupLocal = isChecked
                    1 -> AppConfig.autoBackupCloud = isChecked
                }
                upAutoBackupTargetsSummary()
            }
            onDismiss {
                upAutoBackupTargetsSummary()
            }
            okButton()
        }
    }

    /**
     * 刷新「自动备份目标」入口的摘要，显示当前已开启的目标。
     * 两个都未开启时给出提示，避免用户误以为仍在自动备份。
     */
    private fun upAutoBackupTargetsSummary() {
        val preference = findPreference<Preference>(PreferKey.autoBackupTargets) ?: return
        val local = getString(R.string.backup_scope_local)
        val cloud = getString(R.string.backup_scope_webdav)
        preference.summary = when {
            !AppConfig.autoBackup -> getString(R.string.auto_backup_targets_master_off)
            AppConfig.autoBackupLocal && AppConfig.autoBackupCloud -> "$local、$cloud"
            AppConfig.autoBackupLocal -> local
            AppConfig.autoBackupCloud -> cloud
            else -> getString(R.string.auto_backup_targets_none)
        }
    }

    /**
     * 显示备份选择器 - Compose版本
     *
     * 选择器内按「本地备份 / WebDAV 云备份」两个选项卡分别选择各自的备份内容，
     * 备份目标（本地备份路径、WebDAV 设置）仍由本页上方的设置项统一配置。
     */
    private fun showBackupSelector() {
        showDialogFragment(BackupSelectorDialog())
    }

    /**
     * 显示书籍缓存选择器
     */
    private fun showBookCacheSelector() {
        if (!BookCacheSelectorConfig.hasBooksWithCache()) {
            appCtx.toastOnUi(R.string.no_book_cache)
            return
        }
        io.legado.app.ui.book.cacheSelector.BookCacheSelectorActivity.start(requireContext())
    }

    /**
     * 显示备份信息
     */
    private fun showBackupInfo() {
        BackupInfoDialog.newInstance(BackupInfoDialog.Mode.Backup)
            .show(childFragmentManager, "backupInfo")
    }

    /**
     * 显示恢复信息
     */
    private fun showRestoreInfo() {
        BackupInfoDialog.newInstance(BackupInfoDialog.Mode.Restore)
            .show(childFragmentManager, "restoreInfo")
    }

    /** 点按先选择目标；显式 Boolean 入口仍保留旧调用语义。 */
    fun backup() {
        if (isBusy() || pendingBackupTarget != null || childFragmentManager.isStateSaved) return
        if (childFragmentManager.findFragmentByTag(BackupTargetSheet.REQUEST_KEY) == null &&
            childFragmentManager.findFragmentByTag(RestoreTargetSheet.REQUEST_KEY) == null
        ) {
            BackupTargetSheet.newInstance().show(childFragmentManager, BackupTargetSheet.REQUEST_KEY)
        }
    }

    fun backup(localOnly: Boolean) {
        requestBackup(if (localOnly) BackupTarget.Local else BackupTarget.Both, localOnly)
    }

    private fun requestBackup(target: BackupTarget, legacyLocalOnly: Boolean? = null) {
        if (isBusy() || pendingBackupTarget != null) return
        if (legacyLocalOnly == null && target != BackupTarget.Local && !AppWebDav.isOk) {
            appCtx.toastOnUi(R.string.backup_target_webdav_unconfigured)
            return
        }
        // 独立网络备份不访问本地目录，也不请求外部存储权限。
        if (target == BackupTarget.WebDav) {
            startBackup("", target)
            return
        }
        val path = AppConfig.backupPath
        if (path.isNullOrEmpty()) {
            selectDirectoryForBackup(target, legacyLocalOnly)
        } else if (path.isContentScheme()) {
            backupPathJob = viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val canWrite = withContext(IO) { FileDoc.fromDir(path).checkWrite() }
                    if (canWrite) startBackup(path, target, legacyLocalOnly) else selectDirectoryForBackup(target, legacyLocalOnly)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.put("检查备份目录失败", e)
                    selectDirectoryForBackup(target, legacyLocalOnly)
                }
            }
        } else {
            backupUsePermission(path, target, legacyLocalOnly)
        }
    }

    private fun selectDirectoryForBackup(target: BackupTarget, legacyLocalOnly: Boolean?) {
        pendingBackupTarget = target
        pendingBackupLegacy = legacyLocalOnly
        backupDir.launch()
    }

    private fun startBackup(backupPath: String, target: BackupTarget, legacyLocalOnly: Boolean? = null) {
        val operation = showWaitDialog(getString(R.string.backup_destination_preparing)) {
            backupJob?.cancel()
        }
        val taskContext = requireContext()
        backupJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val onProgress: (String) -> Unit = { itemName ->
                    updateWaitDialog(appCtx.getString(R.string.backup), itemName, operation)
                }
                if (legacyLocalOnly != null) {
                    Backup.backupLocked(taskContext, backupPath, localOnly = legacyLocalOnly, onProgress = onProgress)
                } else {
                    Backup.backupLocked(taskContext, backupPath, target = target, onProgress = onProgress)
                }
                ensureActive()
                appCtx.toastOnUi(R.string.backup_success)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("备份出错\n${e.localizedMessage}", e)
                appCtx.toastOnUi(appCtx.getString(R.string.backup_fail, e.localizedMessage))
            } finally {
                finishWaitDialog(operation)
            }
        }
    }

    private fun backupUsePermission(path: String, target: BackupTarget, legacyLocalOnly: Boolean?) {
        PermissionsCompat.Builder()
            .addPermissions(*Permissions.Group.STORAGE)
            .rationale(R.string.tip_perm_request_storage)
            .onGranted {
                if (view != null && !isBusy()) startBackup(path, target, legacyLocalOnly)
            }
            .request()
    }

    /** 先明确选择来源，未选择前不读取 WebDAV 配置或启动恢复。 */
    fun restore() {
        if (isBusy() || pendingBackupTarget != null || childFragmentManager.isStateSaved) return
        if (childFragmentManager.findFragmentByTag(RestoreTargetSheet.REQUEST_KEY) == null &&
            childFragmentManager.findFragmentByTag(BackupTargetSheet.REQUEST_KEY) == null
        ) {
            RestoreTargetSheet.newInstance().show(childFragmentManager, RestoreTargetSheet.REQUEST_KEY)
        }
    }

    private fun restoreFromNetwork() {
        if (isBusy()) return
        val taskContext = requireContext()
        val operation = showWaitDialog(getString(R.string.loading)) { restoreJob?.cancel() }
        restoreJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                showRestoreDialog(taskContext)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("恢复备份出错WebDavError\n${e.localizedMessage}", e)
                if (view != null) {
                    alert {
                        setTitle(R.string.restore)
                        setMessage(getString(R.string.restore_destination_webdav_error, e.localizedMessage.orEmpty()))
                        positiveButton(R.string.restore_destination_choose_again) { restore() }
                        cancelButton()
                    }
                }
            } finally {
                finishWaitDialog(operation)
            }
        }
    }

    private fun restoreFromUri(uri: android.net.Uri) {
        if (isBusy()) return
        val taskContext = requireContext()
        val policy = currentRestorePolicy()
        val operation = showWaitDialog(getString(R.string.fvd_reading_backup)) {
            restoreJob?.cancel()
        }
        restoreJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                Restore.restore(
                    taskContext, uri, policy,
                    progressListener = { updateRestoreProgress(it, operation) },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("恢复备份出错\n${e.localizedMessage}", e)
                appCtx.toastOnUi(getString(R.string.fvd_read_backup_error, e.localizedMessage))
            } finally {
                finishWaitDialog(operation)
            }
        }
    }

    private suspend fun showRestoreDialog(context: Context) {
        val names = withContext(IO) {
            if (!AppWebDav.isOk) {
                throw NoStackTraceException(context.getString(R.string.restore_destination_webdav_unconfigured))
            }
            AppWebDav.getBackupNames()
        }
        if (AppWebDav.isJianGuoYun && names.size > 700) {
            context.toastOnUi(getString(R.string.fvd_jianguoyun_limit))
        }
        if (names.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            withContext(Main) {
                context.selector(
                    title = context.getString(R.string.select_restore_file),
                    items = names
                ) { _, index ->
                    if (index in 0 until names.size) {
                        listView.post {
                            restoreWebDav(names[index])
                        }
                    }
                }
            }
        } else {
            throw NoStackTraceException(context.getString(R.string.restore_destination_webdav_empty))
        }
    }

    private fun restoreWebDav(name: String) {
        if (isBusy()) return
        val policy = currentRestorePolicy()
        val showSelector = AppConfig.restoreShowSelector
        val operation = showWaitDialog(getString(R.string.fvd_downloading)) { restoreJob?.cancel() }
        restoreJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                if (!AppWebDav.isOk) {
                    throw NoStackTraceException(getString(R.string.restore_destination_webdav_unconfigured))
                }
                if (showSelector) {
                    val preparedPath = Restore.prepareWebDavSelection(
                        name, progressListener = { updateRestoreProgress(it, operation) },
                    )
                    showPreparedRestoreSelector(preparedPath, policy)
                } else {
                    Restore.restoreFromWebDav(
                        name, policy,
                        progressListener = { updateRestoreProgress(it, operation) },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("WebDav恢复出错\n${e.localizedMessage}", e)
                appCtx.toastOnUi(getString(R.string.fvd_webdav_restore_error, e.localizedMessage))
            } finally {
                finishWaitDialog(operation)
            }
        }
    }

    private fun restoreFromLocal() {
        restoreDoc.launch {
            title = getString(R.string.select_restore_file)
            mode = HandleFileContract.FILE
            allowExtensions = arrayOf("zip")
        }
    }

    private fun currentRestorePolicy(): RestorePolicy =
        RestorePolicy.fromKey(AppConfig.restorePolicyKey)

    /**
     * 显示恢复文件选择对话框
     * 解压ZIP并列出文件供用户选择
     */
    private fun showRestoreFileSelector(uri: android.net.Uri) {
        if (isBusy()) return
        val taskContext = requireContext()
        val policy = currentRestorePolicy()
        val operation = showWaitDialog(getString(R.string.fvd_reading_backup)) { restoreJob?.cancel() }
        restoreJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val tempPath = Restore.prepareUriSelection(
                    taskContext, uri, progressListener = { updateRestoreProgress(it, operation) },
                )
                showPreparedRestoreSelector(tempPath, policy)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.put("读取备份文件出错\n${e.localizedMessage}", e)
                appCtx.toastOnUi(getString(R.string.fvd_read_backup_error, e.localizedMessage))
            } finally {
                finishWaitDialog(operation)
            }
        }
    }

    /** 副本只有在选择器成功接收后才交接；展示失败和取消必须释放。 */
    private suspend fun showPreparedRestoreSelector(tempPath: String, policy: RestorePolicy) {
        try {
            currentCoroutineContext().ensureActive()
            showRestoreSelectorFromPath(tempPath, policy)
        } catch (error: Throwable) {
            withContext(NonCancellable) {
                try {
                    Restore.releasePreparedSelection(tempPath)
                } catch (cleanupError: Exception) {
                    AppLog.put("清理未展示的恢复副本失败", cleanupError)
                }
            }
            throw error
        }
    }

    /**
     * 从已解压的目录显示恢复文件选择器
     */
    private fun showRestoreSelectorFromPath(
        tempPath: String,
        policy: RestorePolicy = currentRestorePolicy(),
    ) {
        // 选择器自身有独立的进度弹窗，这里必须收起等待框，
        // 否则用户取消选择器后「读取备份文件…」会一直留在屏幕上
        waitDialog.dismiss()
        showDialogFragment(
            RestoreFileSelectorDialogFragment.newInstance(tempPath, policy)
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingBackupTarget?.let { outState.putString(STATE_BACKUP_TARGET, it.name) }
        pendingBackupLegacy?.let { outState.putBoolean(STATE_BACKUP_LEGACY, it) }
    }

    override fun onDestroyView() {
        backupJob?.cancel()
        restoreJob?.cancel()
        backupPathJob?.cancel()
        operationId++
        waitDialog.dismiss()
        super.onDestroyView()
    }

    private companion object {
        const val STATE_BACKUP_TARGET = "pending_backup_target"
        const val STATE_BACKUP_LEGACY = "pending_backup_legacy"
    }
}
