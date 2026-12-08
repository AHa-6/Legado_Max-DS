package io.legado.app.ui.widget.dialog

import android.app.Dialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.core.view.isVisible
import io.legado.app.R
import io.legado.app.databinding.DialogWaitBinding


@Suppress("unused")
class WaitDialog(context: Context) : Dialog(context) {

    val binding = DialogWaitBinding.inflate(layoutInflater)
    private val mainHandler = Handler(Looper.getMainLooper())

    init {
        setCanceledOnTouchOutside(false)
        setContentView(binding.root)
    }

    fun setText(text: String): WaitDialog {
        update { binding.tvMsg.text = text }
        return this
    }

    fun setText(res: Int): WaitDialog {
        update { binding.tvMsg.setText(res) }
        return this
    }

    /**
     * 流式显示当前阶段、线性进度和实际完成数；total <= 0 时不显示百分比。
     * 可直接从恢复协程调用，所有 View 更新依调用顺序派发到主线程。
     */
    fun setProgress(stage: String, completed: Int, total: Int): WaitDialog {
        update {
            binding.tvMsg.text = stage
            binding.pb.isVisible = true
            binding.progressBar.isVisible = true
            binding.tvProgress.isVisible = true
            binding.progressBar.isIndeterminate = total <= 0
            if (total > 0) {
                val count = completed.coerceIn(0, total)
                val percent = (count.toLong() * 100L / total).toInt()
                binding.progressBar.max = 100
                binding.progressBar.progress = percent
                binding.tvProgress.text = context.getString(
                    R.string.restore_progress_summary, percent, count, total,
                )
            } else {
                binding.tvProgress.setText(R.string.restore_progress_indeterminate)
            }
        }
        return this
    }

    /** 复用弹窗前清除恢复数据，回到原有的 spinner + loading 文案。 */
    fun clearProgress(): WaitDialog {
        update {
            binding.progressBar.isVisible = false
            binding.progressBar.isIndeterminate = false
            binding.progressBar.progress = 0
            binding.tvProgress.isVisible = false
            binding.tvProgress.text = ""
            binding.tvMsg.setText(R.string.loading)
            binding.pb.isVisible = true
        }
        return this
    }

    private fun update(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post { block() }
        }
    }
}
