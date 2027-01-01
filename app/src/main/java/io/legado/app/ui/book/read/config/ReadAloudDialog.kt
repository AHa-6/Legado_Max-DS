package io.legado.app.ui.book.read.config

import android.annotation.SuppressLint
import android.content.DialogInterface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.SeekBar
import androidx.lifecycle.lifecycleScope
import io.legado.app.constant.AppLog
import io.legado.app.help.tts.TtsCacheParams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.legado.app.R
import io.legado.app.base.BaseDialogFragment
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.databinding.DialogReadAloudBinding
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.dialogs.selector
import io.legado.app.lib.theme.bottomBackground
import io.legado.app.lib.theme.getPrimaryTextColor
import io.legado.app.help.ai.TtsCastStore
import io.legado.app.help.tts.TtsCacheManager
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.service.BaseReadAloudService
import io.legado.app.service.ReadAloudProgress
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.ui.widget.seekbar.SeekBarChangeListener
import io.legado.app.utils.*
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.viewbindingdelegate.viewBinding


class ReadAloudDialog : BaseDialogFragment(R.layout.dialog_read_aloud),
    SpeakEngineDialog.CallBack {
    private val callBack: CallBack? get() = activity as? CallBack
    private val binding by viewBinding(DialogReadAloudBinding::bind)
    /** 面板最近一次收到的进度快照，拖动结束后以它为准下发传送意图。 */
    private var displayedReadProgress: ReadAloudProgress? = null
    /** 用户正在拖动进度条：期间引擎推送不覆盖滑块，避免手指被抢。 */
    private var trackingReadProgress = false
    private var dragReadProgress: ReadAloudProgress? = null
    private var dragBookUrl: String? = null
    private var dragEngineKey: String? = null
    private var countedReader: ReadBookActivity? = null
    private var updatingCastMode = false
    private var castModeSaving = false
    private var summaryJob: kotlinx.coroutines.Job? = null
    private val settingsGateway: io.legado.app.domain.gateway.ReadAloudSettingsGateway by lazy {
        io.legado.app.data.repository.ReadAloudPlayerRepository(requireContext().applicationContext,
            appDb.bookDao, appDb.bookChapterDao, appDb.httpTTSDao)
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.run {
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setBackgroundDrawableResource(R.color.background)
            decorView.setPadding(0, 0, 0, 0)
            val attr = attributes
            attr.dimAmount = 0.0f
            attr.gravity = Gravity.BOTTOM
            attributes = attr
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    override fun onDismiss(dialog: DialogInterface) {
        countedReader?.let { it.bottomDialog = (it.bottomDialog - 1).coerceAtLeast(0) }
        countedReader = null
        super.onDismiss(dialog)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        val reader = activity as? ReadBookActivity
        if (reader != null) {
            if (reader.bottomDialog > 0) {
                dismiss()
                return
            }
            reader.bottomDialog++
            countedReader = reader
        }
        val bg = requireContext().bottomBackground
        val isLight = ColorUtils.isColorLight(bg)
        val textColor = requireContext().getPrimaryTextColor(isLight)
        binding.run {
            rootView.setBackgroundColor(bg)
            tvPre.setTextColor(textColor)
            tvNext.setTextColor(textColor)
            ivPlayPrev.setColorFilter(textColor)
            ivPlayPause.setColorFilter(textColor)
            ivPlayNext.setColorFilter(textColor)
            ivStop.setColorFilter(textColor)
            ivTimer.setColorFilter(textColor)
            tvTimer.setTextColor(textColor)
            ivSpeakEngine.setColorFilter(textColor)
            tvSpeakEngine.setTextColor(textColor)
            ivSpeakEngineArrow.setColorFilter(textColor)
            ivTtsSpeechReduce.setColorFilter(textColor)
            tvTtsSpeed.setTextColor(textColor)
            tvTtsSpeedValue.setTextColor(textColor)
            ivTtsSpeechAdd.setColorFilter(textColor)
            ivCatalog.setColorFilter(textColor)
            tvCatalog.setTextColor(textColor)
            ivMainMenu.setColorFilter(textColor)
            tvMainMenu.setTextColor(textColor)
            ivToBackstage.setColorFilter(textColor)
            tvToBackstage.setTextColor(textColor)
            ivCache.setColorFilter(textColor)
            tvCache.setTextColor(textColor)
            ivSetting.setColorFilter(textColor)
            tvSetting.setTextColor(textColor)
            cbTtsFollowSys.setTextColor(textColor)
        }
        initData()
        initEvent()
    }

    private fun initData() = binding.run {
        upTtsCastMode()
        upPlayState()
        upTimerText(BaseReadAloudService.timeMinute)
        cbTtsFollowSys.isChecked = requireContext().getPrefBoolean("ttsFollowSys", true)
        upTtsSpeechRateEnabled(!cbTtsFollowSys.isChecked)
        upSeekTimer()
        upSkipActionState()
        upSpeakEngineSummary()
        upReadProgress()
    }

    private fun initEvent() = binding.run {
        tvTtsCastModeLabel.apply {
            setText(R.string.read_aloud_player_open)
            minimumHeight = 48.dpToPx()
            gravity = Gravity.CENTER_VERTICAL
            val ripple = android.util.TypedValue()
            requireContext().theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
            setBackgroundResource(ripple.resourceId)
            isFocusable = true
            setOnClickListener {
                startActivity<ReadAloudActivity>()
                dismissAllowingStateLoss()
            }
        }
        llSpeakEngine.layoutParams = llSpeakEngine.layoutParams.apply { height = 48.dpToPx() }
        llMainMenu.setOnClickListener {
            callBack?.showMenuBar()
            dismissAllowingStateLoss()
        }
        llSetting.setOnClickListener {
            ReadAloudConfigDialog().show(childFragmentManager, "readAloudConfigDialog")
        }
        childFragmentManager.setFragmentResultListener(TtsEnginePickerDialog.RESULT_KEY, viewLifecycleOwner) { _, _ ->
            upSpeakEngineSummary()
        }
        llSpeakEngine.setOnClickListener { openEnginePicker() }
        llSpeakEngine.setOnLongClickListener { openEnginePicker(); true }
        tvPre.setOnClickListener { ReadBook.moveToPrevChapter(upContent = true, toLast = false) }
        tvNext.setOnClickListener { ReadBook.moveToNextChapter(true) }
        ivStop.setOnClickListener {
            ReadAloud.stop(requireContext())
            dismissAllowingStateLoss()
        }
        ivPlayPause.setOnClickListener {
            when {
                !BaseReadAloudService.isRun -> callBack?.onClickReadAloud()
                BaseReadAloudService.pause -> ReadAloud.resume(requireContext())
                else -> ReadAloud.pause(requireContext())
            }
        }
        ivPlayPrev.setOnClickListener {
            if (requireContext().getPrefBoolean("mediaButtonPerNext", false)) {
                ReadAloud.prevChapter(requireContext())
            } else {
                ReadAloud.prevParagraph(requireContext())
            }
        }
        ivPlayNext.setOnClickListener {
            if (requireContext().getPrefBoolean("mediaButtonPerNext", false)) {
                ReadAloud.nextChapter(requireContext())
            } else {
                ReadAloud.nextParagraph(requireContext())
            }
        }
        llCatalog.setOnClickListener { callBack?.openChapterList() }
        llToBackstage.setOnClickListener { callBack?.finish() }
        llCache.setOnClickListener { showTtsCachePanel() }
        // 与完整播放器保持相同能力判断；写入成功后才请求服务重建队列。
        rgTtsCastMode.setOnCheckedChangeListener { _, checkedId ->
            if (updatingCastMode || castModeSaving) return@setOnCheckedChangeListener
            val book = ReadBook.book ?: return@setOnCheckedChangeListener
            val enabled = checkedId == R.id.rb_tts_cast_multi
            if (enabled && TtsCacheParams.kind(book) == TtsCacheParams.Kind.SYSTEM) {
                upTtsCastMode()
                toastOnUi(R.string.tts_picker_cast_system_hint)
                return@setOnCheckedChangeListener
            }
            if (TtsCastStore.get(book.bookUrl).enabled == enabled) return@setOnCheckedChangeListener
            castModeSaving = true
            binding.rbTtsCastSingle.isEnabled = false
            binding.rbTtsCastMulti.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { TtsCastStore.setEnabled(book.bookUrl, enabled) }
                    ReadAloud.setTtsCastMode(requireContext(), book.bookUrl, enabled)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    AppLog.put("AppTag.ReadAloudDialog: save cast mode failed", error)
                    toastOnUi(R.string.read_aloud_player_load_failed)
                } finally {
                    castModeSaving = false
                    if (view != null) upTtsCastMode()
                }
            }
        }
        cbTtsFollowSys.setOnCheckedChangeListener { _, isChecked ->
            AppConfig.ttsFlowSys = isChecked
            upTtsSpeechRateEnabled(!isChecked)
            upTtsSpeechRate()
        }
        ivTtsSpeechReduce.setOnClickListener {
            seekTtsSpeechRate.progress = AppConfig.ttsSpeechRate - 1
            AppConfig.ttsSpeechRate -= 1
            upTtsSpeechRate()
        }
        ivTtsSpeechAdd.setOnClickListener {
            seekTtsSpeechRate.progress = AppConfig.ttsSpeechRate + 1
            AppConfig.ttsSpeechRate += 1
            upTtsSpeechRate()
        }
        ivTimer.setOnClickListener {
            AppConfig.ttsTimer = seekTimer.progress
            toastOnUi("保存设定时间成功！")
        }
        tvTimer.setOnClickListener {
            // 首先让用户选择定时模式
            val timerModes = arrayOf(
                getString(R.string.set_timer_by_time),
                getString(R.string.set_timer_by_chapter)
            )
            context?.selector(getString(R.string.set_timer), timerModes.toList()) { _, modeIndex ->
                when (modeIndex) {
                    0 -> showTimeTimerDialog() // 按时间定时
                    1 -> showChapterTimerDialog() // 按章节定时
                }
            }
        }
        //设置保存的默认值
        seekTtsSpeechRate.progress = AppConfig.ttsSpeechRate
        seekTtsSpeechRate.setOnSeekBarChangeListener(object : SeekBarChangeListener {

            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                super.onProgressChanged(seekBar, progress, fromUser)
                upTtsSpeechRateText(progress)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                AppConfig.ttsSpeechRate = seekBar.progress
                upTtsSpeechRate()
            }
        })
        seekTimer.setOnSeekBarChangeListener(object : SeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                upTimerText(progress)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                ReadAloud.setTimer(requireContext(), seekTimer.progress)
            }
        })
        seekReadProgress.setOnSeekBarChangeListener(object : SeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                when ((dragReadProgress ?: displayedReadProgress)?.kind) {
                    ReadAloudProgress.Kind.PARAGRAPH -> {
                        tvDurTime.text =
                            getString(R.string.read_aloud_paragraph_progress, progress + 1)
                    }

                    ReadAloudProgress.Kind.TIME -> {
                        tvDurTime.text = formatTime(progress)
                    }

                    null -> Unit
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {
                trackingReadProgress = true
                dragReadProgress = displayedReadProgress
                dragBookUrl = ReadBook.book?.bookUrl
                dragEngineKey = io.legado.app.help.tts.TtsCacheParams.engineKey(ReadBook.book)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                val progress = dragReadProgress
                val latest = displayedReadProgress
                trackingReadProgress = false
                dragReadProgress = null
                val unchanged = progress != null && latest != null &&
                    dragBookUrl == ReadBook.book?.bookUrl &&
                    dragEngineKey == io.legado.app.help.tts.TtsCacheParams.engineKey(ReadBook.book) &&
                    progress.chapterIndex == latest.chapterIndex && progress.kind == latest.kind &&
                    progress.total == latest.total
                if (unchanged && progress != null && seekBar.progress != progress.position) {
                    ReadAloud.seekToProgress(requireContext(), progress.chapterIndex, seekBar.progress, syncView = true)
                }
                upReadProgress()
            }
        })
    }

    private fun upTtsSpeechRateEnabled(enabled: Boolean) {
        binding.run {
            upTtsSpeechRateText(AppConfig.ttsSpeechRate)
            tvTtsSpeedValue.visible(enabled)
            seekTtsSpeechRate.isEnabled = enabled
            ivTtsSpeechReduce.isEnabled = enabled
            ivTtsSpeechAdd.isEnabled = enabled
        }
    }

    /** 回填时屏蔽选择监听，避免把引擎能力限制写成用户的新配置。 */
    private fun upTtsCastMode() = binding.run {
        val book = ReadBook.book
        val supported = TtsCacheParams.kind(book) != TtsCacheParams.Kind.SYSTEM
        val multi = supported && book != null && TtsCastStore.get(book.bookUrl).enabled
        updatingCastMode = true
        try {
            rgTtsCastMode.check(if (multi) R.id.rb_tts_cast_multi else R.id.rb_tts_cast_single)
            rbTtsCastSingle.isEnabled = !castModeSaving
            rbTtsCastMulti.isEnabled = !castModeSaving && supported
        } finally {
            updatingCastMode = false
        }
    }

    private fun upPlayState() {
        if (!BaseReadAloudService.pause) {
            binding.ivPlayPause.setImageResource(R.drawable.ic_pause_24dp)
            binding.ivPlayPause.contentDescription = getString(R.string.pause)
        } else {
            binding.ivPlayPause.setImageResource(R.drawable.ic_play_24dp)
            binding.ivPlayPause.contentDescription = getString(R.string.audio_play)
        }
        val bg = requireContext().bottomBackground
        val isLight = ColorUtils.isColorLight(bg)
        val textColor = requireContext().getPrimaryTextColor(isLight)
        binding.ivPlayPause.setColorFilter(textColor)
    }

    private fun upSkipActionState() {
        val useChapter = requireContext().getPrefBoolean("mediaButtonPerNext", false)
        binding.ivPlayPrev.contentDescription = getString(
            if (useChapter) R.string.previous_chapter else R.string.read_aloud_prev_paragraph
        )
        binding.ivPlayNext.contentDescription = getString(
            if (useChapter) R.string.next_chapter else R.string.read_aloud_next_paragraph
        )
    }

    private fun upSeekTimer() {
        binding.seekTimer.post {
            if (BaseReadAloudService.timeMinute > 0) {
                binding.seekTimer.progress = BaseReadAloudService.timeMinute
            } else {
                binding.seekTimer.progress = AppConfig.ttsTimer
            }
        }
    }

    private fun upTimerText(timeMinute: Int) {
        binding.tvTimer.text = if (BaseReadAloudService.chapterCount > 0) {
            requireContext().getString(R.string.timer_chapter, BaseReadAloudService.chapterCount)
        } else {
            if (timeMinute < 0) {
                requireContext().getString(R.string.timer_m, 0)
            } else {
                requireContext().getString(R.string.timer_m, timeMinute)
            }
        }
    }

    private fun openEnginePicker() {
        val requested = readAloudSettingsBookUrl()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val book = currentReadAloudSettingsBook(settingsGateway)
                if (requested != readAloudSettingsBookUrl() || childFragmentManager.isStateSaved) return@launch
                (book?.let { TtsEnginePickerDialog(it) } ?: TtsEnginePickerDialog())
                    .show(childFragmentManager, "ttsEnginePickerDialog")
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                AppLog.put("AppTag.ReadAloudDialog: open engine failed", error)
                toastOnUi(R.string.read_aloud_player_load_failed)
            }
        }
    }

    override fun upSpeakEngineSummary() {
        if (view == null) return
        summaryJob?.cancel()
        val requested = readAloudSettingsBookUrl()
        summaryJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val book = currentReadAloudSettingsBook(settingsGateway)
                val label = settingsGateway.loadEngineLabel(book?.bookUrl, book?.toReadAloudHint())
                if (requested == readAloudSettingsBookUrl()) {
                    binding.tvSpeakEngine.text = label
                    upTtsCastMode()
                } else upSpeakEngineSummary()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                AppLog.put("AppTag.ReadAloudDialog: load engine summary failed", error)
                binding.tvSpeakEngine.setText(R.string.read_aloud_player_load_failed)
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private fun upTtsSpeechRateText(value: Int) {
        binding.tvTtsSpeedValue.text = ((value + 5) / 10f).toString()
    }

    private fun upTtsSpeechRate() {
        ReadAloud.upTtsSpeechRate(requireContext())
        if (!BaseReadAloudService.pause) {
            ReadAloud.pause(requireContext())
            ReadAloud.resume(requireContext())
        }
    }

    /**
     * 批量预缓存面板入口。
     *
     * 语境是「正在朗读」：默认从当前朗读到的章节开始往后缓存，
     * 这样点开就是一串「接下来会播到的内容」，而不是从头选。
     * HTTP 与内置 JS TTS 可以提前合成；系统 TTS 需要另一套 synthesizeToFile 回调桥接，暂未实现。
     */
    private fun showTtsCachePanel() {
        val book = ReadBook.book ?: return
        if (!TtsCacheProgressDialog.isSupported(book)) {
            toastOnUi(R.string.tts_cache_only_http)
            return
        }
        val current = if (BaseReadAloudService.activeChapterIndex >= 0) {
            BaseReadAloudService.activeChapterIndex
        } else {
            ReadBook.durChapterIndex
        }
        // 已经有任务在跑就直接看进度，别再弹一次范围选择
        if (TtsCacheManager.isRunning) {
            showTtsCacheProgress()
            return
        }
        showDialogFragment(
            TtsCacheDialog(book, current + 1) { startChapter, chapterCount ->
                if (TtsCacheManager.start(book, startChapter, chapterCount)) {
                    toastOnUi(R.string.tts_cache_started)
                    showTtsCacheProgress()
                }
            }
        )
    }

    /** 进度面板：任务在跑时反复点「缓存」格都落到这里。 */
    private fun showTtsCacheProgress() {
        val book = ReadBook.book ?: return
        showDialogFragment(
            TtsCacheProgressDialog(book) {
                // 面板里的「开始下载」：重新走一遍范围选择
                showTtsCachePanel()
            }
        )
    }

    private fun showTimeTimerDialog() {
        val times = intArrayOf(0, 5, 10, 15, 30, 60, 90, 180)
        val timeKeys = times.map { 
            if (it == 0) getString(R.string.cancel) else getString(R.string.timer_m, it)
        }
        context?.selector(getString(R.string.set_timer_by_time), timeKeys) { _, index ->
            ReadAloud.setTimer(requireContext(), times[index])
        }
    }

    @SuppressLint("SetTextI18n")
    private fun showChapterTimerDialog() {
        // 获取当前书籍的章节信息
        val book = ReadBook.book
        if (book == null) {
            toastOnUi("无法获取书籍信息")
            return
        }
        
        // 计算剩余章节数：总章节数 - 当前章节索引
        val currentChapterIndex = book.durChapterIndex
        val totalChapters = appDb.bookChapterDao.getChapterCount(book.bookUrl)
        val remainingChapters = totalChapters - currentChapterIndex
        
        // 显示输入对话框
        val inputEdit = android.widget.EditText(requireContext()).apply {
            hint = "剩余 $remainingChapters 章"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine()
            setPadding(40, 20, 40, 20)
        }
        
        android.app.AlertDialog.Builder(requireContext())
            .setTitle(R.string.set_timer_by_chapter)
            .setMessage("当前章节: ${currentChapterIndex + 1}/$totalChapters\n剩余: $remainingChapters 章")
            .setView(inputEdit)
            .setPositiveButton(R.string.ok) { _, _ ->
                validateAndSetChapterTimer(inputEdit.text.toString(), remainingChapters)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
    
    private fun validateAndSetChapterTimer(inputText: String, remainingChapters: Int) {
        if (inputText.isEmpty()) {
            toastOnUi("请输入章节数")
            return
        }
        
        val chapterCount = inputText.toIntOrNull()
        if (chapterCount == null || chapterCount < 0) {
            toastOnUi("请输入有效的章节数")
            return
        }
        
        if (chapterCount == 0) {
            // 取消定时
            ReadAloud.setTimerByChapter(requireContext(), 0)
            toastOnUi("已取消章节定时")
            return
        }
        
        if (chapterCount > remainingChapters) {
            toastOnUi("剩余章节不足（剩余 $remainingChapters 章）")
            return
        }
        
        ReadAloud.setTimerByChapter(requireContext(), chapterCount)
        toastOnUi("将在朗读 $chapterCount 章后停止")
    }

    override fun observeLiveBus() {
        observeEvent<Int>(EventBus.ALOUD_STATE) { upPlayState() }
        observeEvent<Int>(EventBus.READ_ALOUD_DS) {
            binding.seekTimer.progress = it.coerceAtLeast(0)
            binding.seekTimer.isEnabled = BaseReadAloudService.chapterCount == 0
            upTimerText(it)
        }
        observeEvent<ReadAloudProgress>(EventBus.READ_ALOUD_PROGRESS) { progress ->
            if (ReadAloud.isProgressForSelectedEngine(progress)) {
                updateReadProgress(progress)
            }
        }
    }

    /** 面板打开时先按当前引擎取一次进度；取不到则显示待定占位。 */
    private fun upReadProgress() {
        val progress = ReadAloud.progressForSelectedEngine()
        if (progress != null) {
            updateReadProgress(progress)
        } else {
            showPendingProgress()
        }
    }

    private fun showPendingProgress() = binding.run {
        displayedReadProgress = null
        trackingReadProgress = false
        panelProgress.visible()
        seekReadProgress.isEnabled = false
        seekReadProgress.max = 1
        seekReadProgress.progress = 0
        if (ReadAloud.selectedProgressKind() == ReadAloudProgress.Kind.TIME) {
            tvDurTime.setText(R.string.read_aloud_time_pending)
            tvAllTime.setText(R.string.read_aloud_time_pending)
        } else {
            tvDurTime.setText(R.string.read_aloud_paragraph_pending)
            tvAllTime.setText(R.string.read_aloud_paragraph_pending)
        }
    }

    private fun updateReadProgress(progress: ReadAloudProgress) = binding.run {
        displayedReadProgress = progress
        panelProgress.visible()
        // 拖动时连量程也一起冻结，不能只冻结 progress 却被下一章改写 max。
        if (trackingReadProgress) return@run
        when (progress.kind) {
            ReadAloudProgress.Kind.PARAGRAPH -> {
                tvDurTime.text = getString(
                    R.string.read_aloud_paragraph_progress, progress.position + 1
                )
                tvAllTime.text = getString(R.string.read_aloud_paragraph_progress, progress.total)
                seekReadProgress.max = progress.total - 1
                seekReadProgress.isEnabled = progress.total > 1
            }

            ReadAloudProgress.Kind.TIME -> {
                tvDurTime.text = formatTime(progress.position)
                tvAllTime.text = formatTime(progress.total)
                seekReadProgress.max = progress.total
                seekReadProgress.isEnabled = progress.total > 0
            }
        }
        if (!trackingReadProgress) {
            seekReadProgress.progress = progress.position.coerceIn(0, seekReadProgress.max)
        }
    }

    /** 毫秒转 mm:ss；超过一小时自动补上小时段。 */
    private fun formatTime(milliseconds: Int): String {
        val totalSeconds = (milliseconds / 1000).coerceAtLeast(0)
        val hours = totalSeconds / 3600
        val minutes = totalSeconds % 3600 / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format("%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%02d:%02d", minutes, seconds)
        }
    }

    interface CallBack {
        fun showMenuBar()
        fun openChapterList()
        fun onClickReadAloud()
        fun finish()
    }
}