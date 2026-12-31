package io.legado.app.ui.book.info.html

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.widget.FrameLayout
import io.legado.app.data.entities.Book
import io.legado.app.help.config.DetailPageTemplate
import io.legado.app.ui.book.info.BookInfoUiState
import io.legado.app.ui.book.info.BookInfoViewModel.AuthorOtherWorksState

/** 换书、换源或切换模板时重建文档；同一本书的目录、阅读时长等只增量更新。 */
@Composable
internal fun BookInfoHtmlPage(
    template: DetailPageTemplate,
    state: BookInfoUiState,
    book: Book,
    revision: Int,
    works: AuthorOtherWorksState,
    handler: BookInfoHtmlPageHandler?,
    onRenderError: () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    key(template, state.bookUrl, state.origin) {
        val renderer = remember { BookInfoHtmlRenderer(lifecycle, handler, onRenderError) }
        AndroidView(
            factory = { FrameLayout(it).also(renderer::attach) },
            modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            onReset = null,
            onRelease = { renderer.release() },
        )
        DisposableEffect(renderer, lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> renderer.resume()
                    Lifecycle.Event.ON_PAUSE -> renderer.pause()
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        LaunchedEffect(renderer, state, revision) {
            val cover = renderer.coverUrl(state.coverPath, state.origin)
            renderer.render(template) {
                BookInfoHtmlDataBuilder.build(book, state, works, cover)
            }
        }
    }
}
