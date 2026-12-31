package io.legado.app.ui.config.detailpage

import io.legado.app.help.config.DetailTemplateDraft

internal enum class DetailTemplateDialog { RECOVERY, EXIT, CONFLICT }
internal enum class DetailTemplateChoice { RECOVER, DISCARD_RECOVERY, CANCEL_RECOVERY, KEEP_EXIT, DISCARD_EXIT, CONTINUE, COPY }

/** 大文档留在 ViewModel/磁盘草稿中，UiState 和 Intent 都不写入 saved-state Bundle。 */
internal data class DetailTemplateEditState(
    val loading: Boolean = false,
    val busy: Boolean = false,
    val draft: DetailTemplateDraft? = null,
    val recovery: DetailTemplateDraft? = null,
    val recoveryUnreadable: Boolean = false,
    val recoveryChanged: Boolean = false,
    val dialog: DetailTemplateDialog? = null,
    val htmlAssist: DetailHtmlAssistCategory? = null,
)

internal sealed interface DetailTemplateEditEvent {
    data class Toast(val resId: Int) : DetailTemplateEditEvent
    data class Preview(val key: String) : DetailTemplateEditEvent
    data object Closed : DetailTemplateEditEvent
}

internal val BLANK_HTML_SKELETON = """
            <!DOCTYPE html>
            <html lang="zh">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <style>
              body {
                margin: 0; padding: 18px; min-height: 100vh; box-sizing: border-box;
                background: var(--app-background); color: var(--app-text);
                font-family: "PingFang SC", sans-serif;
              }
              h2 { margin: 10px 0 4px; }
              img { width: 110px; height: 154px; object-fit: cover; border-radius: 8px; }
              .btn { height: 46px; border-radius: 23px; border: 0; width: 100%; font-size: 15px;
                     background: var(--app-accent); color: #fff; margin-top: 14px; }
            </style>
            </head>
            <body>
              <img id="cover" alt="封面">
              <h2>{{name}}</h2>
              <p>{{author}}</p>
              <div id="intro" style="white-space: pre-wrap; line-height: 1.8;"></div>
              <button class="btn" onclick="AppBookInfo.startRead()">阅读</button>
              <button class="btn" onclick="AppBookInfo.toggleShelf()">加入 / 移出书架</button>
              <script>
                function render(b) {
                  if (b.coverPath) document.getElementById('cover').src = b.coverPath;
                  document.getElementById('intro').textContent = b.intro || '';
                }
                render(window.bookData || {});
                window.onBookDataChanged = render;
              </script>
            </body>
            </html>
        """.trimIndent()
