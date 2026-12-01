package io.legado.app.ui.book.read.config

import android.os.Bundle
import android.view.View
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.data.entities.Book
import io.legado.app.model.ReadAloud
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.widget.components.dialog.AppAdaptiveDialogPanel
import io.legado.app.ui.widget.components.dialog.BaseComposeDialogFragment
import io.legado.app.utils.toastOnUi

/**
 * 分角色朗读配置弹窗。
 *
 * 为什么是弹窗而不是设置里的一整屏：这一页的使用语境是「正在听书时想调一下」，
 * 从朗读面板直接点进去比从设置里翻两层快；而配置本身按 `bookUrl` 存，
 * 天然跟着当前这本书走，做成全局页反而要先选书。
 *
 * ## 为什么必须走单窗口承载
 *
 * [TtsCastConfigScreen] 里有多个音色输入框。两层窗口时输入框所在的那层不是
 * DialogFragment 的窗口，输入法目标窗口与焦点归属对不上，实测表现就是点了
 * 输入框不弹键盘（同书签弹窗的历史问题）。见
 * [BaseComposeDialogFragment.rendersInOwnWindow]。
 */
class TtsCastConfigDialog() : BaseComposeDialogFragment() {

    constructor(book: Book, chapterIndex: Int) : this() {
        arguments = Bundle().apply {
            putParcelable("book", book)
            putInt("chapterIndex", chapterIndex)
        }
    }

    override val rendersInOwnWindow: Boolean = true

    private var book: Book? = null
    private var chapterIndex: Int = 0

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        val arguments = arguments ?: run {
            dismiss()
            return
        }
        @Suppress("DEPRECATION")
        val currentBook = arguments.getParcelable<Book>("book") ?: run {
            dismiss()
            return
        }
        book = currentBook
        chapterIndex = arguments.getInt("chapterIndex", 0)
    }

    @Composable
    override fun DialogContent() {
        // 组合期直接读字段：onFragmentCreated 在 onViewCreated 里跑，早于首次组合
        val currentBook = book ?: return
        AppAdaptiveDialogPanel(
            title = stringResource(R.string.tts_cast_title),
            description = currentBook.name,
            buttons = {
                TextButton(onClick = { dismiss() }) {
                    Text(stringResource(R.string.close))
                }
            },
        ) {
            TtsCastConfigScreen(
                book = currentBook,
                chapterIndex = chapterIndex,
                onApplyNow = { applyNow(currentBook) },
                onToast = { requireContext().toastOnUi(it) },
            )
        }
    }

    /**
     * 让播放端按新配置重建队列。
     *
     * 三条约束：
     *
     * 1. 只有这本书正在朗读时才发。`upTtsSpeechRate` 打给「当前服务实例」，
     *    用户可能开着 A 书朗读、在这里配 B 书，那种情况发出去会打断 A 书。
     *    [ReadAloud.upTtsSpeechRate] 自带 `isRun` 守卫，但守卫不了「跑的是别的书」。
     * 2. 重建后要 pause + resume 一次。`upSpeechRate` 内部会 `exoPlayer.stop()`，
     *    重建完的队列不会自己开播（与 [ReadAloudDialog] / [AutoReadDialog] 同款做法）。
     * 3. 只在「没暂停」时补 pause/resume：用户主动暂停时，点应用不该替他继续播。
     */
    private fun applyNow(currentBook: Book) {
        val activity = activity ?: return
        if (BaseReadAloudService.activeBookUrl != currentBook.bookUrl) {
            activity.toastOnUi(activity.getString(R.string.tts_cast_apply_not_reading))
            return
        }
        ReadAloud.upTtsSpeechRate(activity)
        if (!BaseReadAloudService.pause) {
            ReadAloud.pause(activity)
            ReadAloud.resume(activity)
        }
        activity.toastOnUi(activity.getString(R.string.tts_cast_apply_done))
    }
}