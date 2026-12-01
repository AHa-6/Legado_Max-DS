package io.legado.app.ui.book.readRecord

import androidx.compose.runtime.Composable
import io.legado.app.base.BaseComposeActivity

/**
 * 累计阅读成就页（阅读记录二级页面）
 *
 * 入口：阅读记录页 SummaryCard 点击
 */
class ReadAchievementActivity : BaseComposeActivity() {

    @Composable
    override fun ComposeContent() {
        ReadAchievementScreen(
            onBackClick = { finish() }
        )
    }
}

@Composable
fun ReadAchievementContent(
    onBackClick: () -> Unit
) {
    ReadAchievementScreen(onBackClick = onBackClick)
}