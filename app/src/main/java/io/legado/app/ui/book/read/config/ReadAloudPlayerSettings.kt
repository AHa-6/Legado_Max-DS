package io.legado.app.ui.book.read.config

import android.app.AlertDialog
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.appcompat.widget.AppCompatCheckBox
import androidx.appcompat.widget.AppCompatEditText
import androidx.appcompat.widget.AppCompatSeekBar
import androidx.appcompat.widget.AppCompatTextView
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.dialogs.selector
import io.legado.app.lib.theme.EInkRender
import io.legado.app.model.ReadAloud
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.widget.seekbar.SeekBarChangeListener
import io.legado.app.utils.dpToPx

/** 保留原语速/定时 pref 和服务命令，专用设置窗不再借用阅读页的朗读面板。 */
internal class ReadAloudPlayerSettings(
    private val activity: ReadAloudActivity,
    private val onChanged: () -> Unit,
) {
    fun showSpeed() {
        val container = column()
        val follow = AppCompatCheckBox(activity).apply {
            setText(R.string.flow_sys)
            isChecked = AppConfig.ttsFlowSys
            minHeight = 48.dpToPx()
        }
        val value = valueText()
        val rate = AppCompatSeekBar(activity).apply {
            max = 45
            progress = AppConfig.ttsSpeechRate.coerceIn(0, 45)
            minHeight = 48.dpToPx()
            contentDescription = activity.getString(R.string.read_aloud_speed)
            isEnabled = !follow.isChecked
            setOnSeekBarChangeListener(object : SeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    value.text = "${(progress + 5) / 10f}×"
                }
            })
        }
        value.text = "${(AppConfig.speechRatePlay + 5) / 10f}×"
        follow.setOnCheckedChangeListener { _, checked ->
            rate.isEnabled = !checked
            value.text = "${((if (checked) AppConfig.defaultSpeechRate else rate.progress) + 5) / 10f}×"
        }
        container.addView(follow)
        container.addView(value)
        container.addView(rate)
        AlertDialog.Builder(activity)
            .setTitle(R.string.read_aloud_speed)
            .setView(container)
            .setPositiveButton(R.string.ok) { _, _ ->
                AppConfig.ttsFlowSys = follow.isChecked
                AppConfig.ttsSpeechRate = rate.progress.coerceIn(0, 45)
                val wasPlaying = BaseReadAloudService.isRun && !BaseReadAloudService.pause
                if (wasPlaying) ReadAloud.pause(activity)
                ReadAloud.upTtsSpeechRate(activity)
                if (wasPlaying) ReadAloud.resume(activity)
                onChanged()
            }
            .setNegativeButton(R.string.cancel, null)
            .showPlayerDialog()
    }

    fun showTimer(chapterIndex: Int, chapterCount: Int) {
        activity.selector(
            activity.getString(R.string.set_timer),
            listOf(activity.getString(R.string.set_timer_by_time), activity.getString(R.string.set_timer_by_chapter)),
        ) { _, index ->
            if (index == 0) showTimeTimer() else showChapterTimer(chapterIndex, chapterCount)
        }
    }

    private fun showTimeTimer() {
        val container = column()
        val value = valueText()
        val timer = AppCompatSeekBar(activity).apply {
            max = 180
            progress = (BaseReadAloudService.timeMinute.takeIf { it > 0 } ?: AppConfig.ttsTimer).coerceIn(0, 180)
            minHeight = 48.dpToPx()
            contentDescription = activity.getString(R.string.set_timer_by_time)
            setOnSeekBarChangeListener(object : SeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    value.text = activity.getString(R.string.timer_m, progress)
                }
            })
        }
        value.text = activity.getString(R.string.timer_m, timer.progress)
        container.addView(value)
        container.addView(timer)
        AlertDialog.Builder(activity)
            .setTitle(R.string.set_timer_by_time)
            .setMessage(R.string.read_aloud_player_timer_hint)
            .setView(container)
            .setPositiveButton(R.string.ok) { _, _ ->
                ReadAloud.setTimer(activity, timer.progress)
                onChanged()
            }
            .setNeutralButton(R.string.read_aloud_player_save_timer) { _, _ ->
                AppConfig.ttsTimer = timer.progress
                onChanged()
            }
            .setNegativeButton(R.string.cancel, null)
            .showPlayerDialog()
    }

    private fun showChapterTimer(chapterIndex: Int, chapterCount: Int) {
        val remaining = (chapterCount - chapterIndex.coerceAtLeast(0)).coerceAtLeast(0)
        val input = AppCompatEditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine()
            hint = activity.getString(R.string.read_aloud_player_remaining_chapters, remaining)
            setPadding(20.dpToPx(), 12.dpToPx(), 20.dpToPx(), 12.dpToPx())
            minHeight = 48.dpToPx()
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.set_timer_by_chapter)
            .setMessage(activity.getString(R.string.read_aloud_player_chapter_timer_hint, remaining))
            .setView(input)
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.cancel, null)
            .showPlayerDialog()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val count = input.text?.toString()?.trim()?.toIntOrNull()
            if (count == null || count < 0 || count > remaining) {
                input.error = activity.getString(R.string.read_aloud_player_chapter_timer_error, remaining)
            } else {
                ReadAloud.setTimerByChapter(activity, count)
                onChanged()
                dialog.dismiss()
            }
        }
    }

    private fun AlertDialog.Builder.showPlayerDialog(): AlertDialog = show().also {
        EInkRender.applyRootLayer(it.window?.decorView)
    }

    private fun column() = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(20.dpToPx(), 12.dpToPx(), 20.dpToPx(), 12.dpToPx())
    }

    private fun valueText() = AppCompatTextView(activity).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setPadding(0, 0, 0, 8.dpToPx())
    }
}