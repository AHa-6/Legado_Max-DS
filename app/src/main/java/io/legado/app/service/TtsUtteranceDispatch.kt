package io.legado.app.service

import io.legado.app.constant.AppPattern

/**
 * A later callback may pass only silent text that was not submitted to the engine.
 * The first paragraph is checked from the same resume offset used by speak().
 */
internal object TtsUtteranceDispatch {

    fun canAdvanceOverSkippedUtterances(
        contentList: List<String>,
        currentIndex: Int,
        currentOffset: Int,
        targetIndex: Int,
    ): Boolean {
        if (currentIndex !in contentList.indices || targetIndex !in contentList.indices ||
            targetIndex < currentIndex || currentOffset !in 0..contentList[currentIndex].length
        ) return false
        for (index in currentIndex until targetIndex) {
            val text = if (index == currentIndex) {
                contentList[index].drop(currentOffset)
            } else {
                contentList[index]
            }
            if (text.isNotEmpty() && !text.matches(AppPattern.notReadAloudRegex)) return false
        }
        return true
    }
}
