package io.legado.app.ui.book.read.config

// 手动 DI 原因：repository-rules.md §2/§4 规定现阶段由调用方构造 DAO/Repository，
// 不在个别类引入 Hilt；Fragment 创建这些 Factory，不虚构迁移期限或 issue。

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import io.legado.app.domain.gateway.TtsPickerCastGateway
import io.legado.app.domain.gateway.TtsPickerGateway

internal class TtsEnginePickerViewModelFactory(private val gateway: TtsPickerGateway) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass == TtsEnginePickerViewModel::class.java) { "Unexpected ViewModel: $modelClass" }
        return TtsEnginePickerViewModel(gateway) as T
    }
}

internal class TtsEnginePickerCastViewModelFactory(private val gateway: TtsPickerCastGateway) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass == TtsEnginePickerCastViewModel::class.java) { "Unexpected ViewModel: $modelClass" }
        return TtsEnginePickerCastViewModel(gateway) as T
    }
}
