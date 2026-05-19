package top.zoyn.xkbot.api.command.dsl

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.LongArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.mojang.brigadier.tree.LiteralCommandNode
import kotlinx.coroutines.runBlocking
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.cooldown.Cooldown
import top.zoyn.xkbot.api.command.cooldown.CooldownAcquireResult
import java.util.concurrent.CompletableFuture
import kotlin.reflect.KProperty

/**
 * DSL 入口：构建一组共享根字面量的命令树。
 *
 * 使用：
 * ```
 * val node = commands {
 *     literal("ping") {
 *         requires { hasPermission("foo.ping") }
 *         executes { source -> source.reply("pong"); 1 }
 *     }
 * }
 * ```
 *
 * [commands] 仅返回单个根 LiteralCommandNode；如需多条命令，分别构建后注册。
 */
public fun commands(
    name: String,
    block: LiteralBuilder.() -> Unit,
): LiteralCommandNode<CommandSource> {
    val builder = LiteralArgumentBuilder.literal<CommandSource>(name)
    LiteralBuilder(builder).apply(block)
    return builder.build()
}

/** [LiteralArgumentBuilder] 的 Kotlin 包装。 */
@DslMarker
public annotation class CommandDsl

@CommandDsl
public class LiteralBuilder(
    private val raw: LiteralArgumentBuilder<CommandSource>,
) {
    public fun literal(name: String, block: LiteralBuilder.() -> Unit) {
        val child = LiteralArgumentBuilder.literal<CommandSource>(name)
        LiteralBuilder(child).apply(block)
        raw.then(child)
    }

    public fun <T : Any> argument(
        name: String,
        type: ArgumentType<T>,
        block: ArgBuilder<T>.() -> Unit,
    ) {
        val child = RequiredArgumentBuilder.argument<CommandSource, T>(name, type)
        ArgBuilder(name, child).apply(block)
        raw.then(child)
    }

    public fun requires(predicate: suspend CommandSource.() -> Boolean) {
        raw.requires { src -> runBlocking { predicate(src) } }
    }

    /**
     * 注册命令体。
     *
     * @param cooldown 可选的冷却控制；命中冷却时实现层会先尝试调用用户提供的 `onCooling`，
     *   若用户没设置或调用失败，DSL 兜底输出一行默认提示，并返回 0（不算成功）。
     */
    public fun executes(
        cooldown: Cooldown? = null,
        handler: suspend (source: CommandSource) -> Int,
    ) {
        raw.executes { ctx ->
            runBlocking { runWithCooldown(cooldown, ctx.source) { handler(ctx.source) } }
        }
    }
}

@CommandDsl
public class ArgBuilder<T : Any>(
    private val argName: String,
    private val raw: RequiredArgumentBuilder<CommandSource, T>,
) {
    public fun literal(name: String, block: LiteralBuilder.() -> Unit) {
        val child = LiteralArgumentBuilder.literal<CommandSource>(name)
        LiteralBuilder(child).apply(block)
        raw.then(child)
    }

    public fun <X : Any> argument(
        name: String,
        type: ArgumentType<X>,
        block: ArgBuilder<X>.() -> Unit,
    ) {
        val child = RequiredArgumentBuilder.argument<CommandSource, X>(name, type)
        ArgBuilder(name, child).apply(block)
        raw.then(child)
    }

    public fun requires(predicate: suspend CommandSource.() -> Boolean) {
        raw.requires { src -> runBlocking { predicate(src) } }
    }

    /**
     * 自动补全建议。
     *
     * 提供给客户端的 suggestions 输入：包装 Brigadier `RequiredArgumentBuilder.suggests`。
     * Lambda 参数 (ctx, builder) 与 Brigadier 原生签名一致，返回值通过 `builder.build()` /
     * `builder.buildFuture()` 构造 [Suggestions]。
     *
     * 示例：
     * ```
     * argument("user", word()) {
     *     suggests { ctx, b ->
     *         b.suggest("alice").suggest("bob")
     *         b.buildFuture()
     *     }
     * }
     * ```
     */
    public fun suggests(
        provider: suspend (CommandContext<CommandSource>, SuggestionsBuilder) -> CompletableFuture<Suggestions>,
    ) {
        raw.suggests { ctx, builder -> runBlocking { provider(ctx, builder) } }
    }

    public fun executes(
        cooldown: Cooldown? = null,
        handler: suspend (CommandContext<CommandSource>) -> Int,
    ) {
        raw.executes { ctx ->
            runBlocking { runWithCooldown(cooldown, ctx.source) { handler(ctx) } }
        }
    }
}

/**
 * DSL 内部工具：把冷却检查叠加在命令体之前。
 *
 * - `cooldown == null`：直接执行 [body]。
 * - 命中冷却 + 实现层已 invoke 用户 onCooling：仅返回 0。
 * - 命中冷却 + 实现层未处理：DSL 兜底 reply 一行默认提示后返回 0。
 */
private suspend fun runWithCooldown(
    cooldown: Cooldown?,
    source: CommandSource,
    body: suspend () -> Int,
): Int {
    if (cooldown == null) return body()
    return when (val result = cooldown.tryAcquire(source)) {
        CooldownAcquireResult.Acquired -> body()
        is CooldownAcquireResult.Cooling -> {
            if (!result.handled) {
                source.reply("命令冷却中，${result.remainMillis} ms 后再试")
            }
            0
        }
    }
}

/** [Command.SINGLE_SUCCESS] 别名，便于在 DSL 中收尾。 */
public const val SINGLE_SUCCESS: Int = 1

/** 字符串参数：吃一个空格分隔的 token。 */
public fun word(): ArgumentType<String> = StringArgumentType.word()

/** 字符串参数：吃带引号或剩余字符串。 */
public fun greedyString(): ArgumentType<String> = StringArgumentType.greedyString()

/** Int 参数。 */
public fun integer(min: Int = Int.MIN_VALUE, max: Int = Int.MAX_VALUE): ArgumentType<Int> =
    IntegerArgumentType.integer(min, max)

/** Long 参数（适合 QQ 号 / 群号）。 */
public fun long(min: Long = Long.MIN_VALUE, max: Long = Long.MAX_VALUE): ArgumentType<Long> =
    LongArgumentType.longArg(min, max)

/**
 * 在 [CommandContext] 上做属性委托读取参数：
 * ```
 * executes { ctx ->
 *     val target: Long by ctx
 *     ...
 * }
 * ```
 *
 * 仅做最小实现：通过反射 ctx.getArgument(propertyName, T::class.java)。
 */
public inline operator fun <reified T : Any> CommandContext<CommandSource>.getValue(
    thisRef: Any?,
    property: KProperty<*>,
): T = this.getArgument(property.name, T::class.java)
