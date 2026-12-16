package io.legado.app.ui.config.ai

import io.legado.app.data.repository.AiConfigRepository
import io.legado.app.domain.gateway.AiConfigGateway

/** Fragment 的手动装配点；存储 Entity 与转换只存在于 Repository。 */
internal fun createAiConfigGateway(): AiConfigGateway = AiConfigRepository()
