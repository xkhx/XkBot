package top.zoyn.xkbot.permission

import org.slf4j.Logger
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.permission.ProviderEnv
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext

/** 默认 [ProviderEnv] 数据类实现。 */
public data class DefaultProviderEnv(
    override val dataDirectory: Path,
    override val configSnapshot: Map<String, Any?>,
    override val logger: Logger,
    override val coroutineContext: CoroutineContext,
    override val classLoader: ClassLoader,
    override val eventBus: EventBus? = null,
) : ProviderEnv
