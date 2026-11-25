package top.zoyn.xkbot.api.command.dsl

import com.mojang.brigadier.Command
import com.mojang.brigadier.StringReader
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.LongArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.mojang.brigadier.tree.CommandNode
import com.mojang.brigadier.tree.LiteralCommandNode
import kotlinx.coroutines.runBlocking
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.MessageCommandSource
import top.zoyn.xkbot.api.command.QQUser
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.MessageSegment
import top.zoyn.xkbot.api.command.cooldown.Cooldown
import top.zoyn.xkbot.api.command.cooldown.CooldownNodeRegistry
import top.zoyn.xkbot.api.command.cooldown.CooldownRuleSpec
import top.zoyn.xkbot.api.command.cooldown.CooldownScope
import top.zoyn.xkbot.api.command.cooldown.CooldownStrategy
import top.zoyn.xkbot.api.command.cooldown.NodeCoolingHandler
import java.util.concurrent.CompletableFuture
import kotlin.reflect.KProperty
import kotlin.time.Duration

/**
 * DSL 入口: 构建一组共享根字面量的命令树。
 *
 * 使用: 
 * ```
 * val node = commands("ping") {
 *     requires { hasPermission("foo.ping") }
 *     cooldown {
 *         user(1.seconds)
 *         onCooling { rule, remain -> source.reply("再等 ${remain} ms") }
 *     }
 *     executes { source -> source.reply("pong"); 1 }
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
    val lb = LiteralBuilder(builder, pathPrefix = name).apply(block)
    val root = builder.build()
    lb.applyCooldownsTo(root)
    lb.applyFlagsTo(root)
    // 注册描述（如果 DSL 里设置了）
    lb.descriptionText?.let { CommandDescriptionRegistry.register(name, it) }
    return root
}

/** [LiteralArgumentBuilder] 的 Kotlin 包装。 */
@DslMarker
public annotation class CommandDsl

/** 节点级冷却 / 共享冷却的待挂载状态，由 [LiteralBuilder] / [ArgBuilder] 共享。 */
internal class CooldownAttachment {
    val rules: MutableList<CooldownRuleSpec> = mutableListOf()
    val shared: MutableList<Cooldown> = mutableListOf()
    var coolingHandler: NodeCoolingHandler? = null

    fun applyTo(node: CommandNode<CommandSource>) {
        rules.forEach { CooldownNodeRegistry.addRule(node, it) }
        shared.forEach { CooldownNodeRegistry.addSharedCooldown(node, it) }
        coolingHandler?.let { CooldownNodeRegistry.setCoolingHandler(node, it) }
    }

    fun isEmpty(): Boolean = rules.isEmpty() && shared.isEmpty() && coolingHandler == null
}

@CommandDsl
public class LiteralBuilder(
    private val raw: LiteralArgumentBuilder<CommandSource>,
    private val pathPrefix: String = "",
) {
    private val attachment = CooldownAttachment()
    private val pendingFlags = mutableListOf<FlagDef>()

    /** 命令描述文本，用于 /help 展示。 */
    internal var descriptionText: String? = null
        private set

    /** 设置命令描述，在 /help 中显示为 `/name - description`。 */
    public fun description(text: String) {
        descriptionText = text
    }

    public fun literal(name: String, block: LiteralBuilder.() -> Unit) {
        literal(name, emptyList(), block)
    }

    public fun literal(name: String, aliases: List<String>, block: LiteralBuilder.() -> Unit) {
        val child = LiteralArgumentBuilder.literal<CommandSource>(name)
        val childPath = if (pathPrefix.isEmpty()) name else "$pathPrefix/$name"
        val sub = LiteralBuilder(child, pathPrefix = childPath).apply(block)
        val node = child.build()
        sub.applyCooldownsTo(node)
        sub.applyFlagsTo(node)
        // 注册子命令描述
        sub.descriptionText?.let { CommandDescriptionRegistry.register(childPath, it) }
        raw.then(node)
        // 别名: 注册同结构的独立子节点
        for (alias in aliases) {
            val aliasChild = LiteralArgumentBuilder.literal<CommandSource>(alias)
            val aliasPath = if (pathPrefix.isEmpty()) alias else "$pathPrefix/$alias"
            val aliasSub = LiteralBuilder(aliasChild, pathPrefix = aliasPath).apply(block)
            val aliasNode = aliasChild.build()
            aliasSub.applyCooldownsTo(aliasNode)
            aliasSub.applyFlagsTo(aliasNode)
            // 标记为别名
            CommandDescriptionRegistry.registerAlias(aliasPath, childPath)
            raw.then(aliasNode)
        }
    }

    public fun requires(predicate: suspend CommandSource.() -> Boolean) {
        raw.requires { src -> runBlocking { predicate(src) } }
    }

    /** 限制该命令仅用户可见（控制台在 /help 和菜单中看不到）。 */
    public fun requireUser() {
        raw.requires { it is MessageCommandSource }
    }

    /** 限制该命令仅控制台可见（用户在 /help 和菜单中看不到）。 */
    public fun requireConsole() {
        raw.requires { it is ConsoleCommandSource }
    }

    public fun <T : Any> argument(
        name: String,
        type: ArgumentType<T>,
        block: ArgBuilder<T>.() -> Unit,
    ) {
        val child = RequiredArgumentBuilder.argument<CommandSource, T>(name, type)
        val sub = ArgBuilder(name, child).apply(block)
        val node = child.build()
        sub.applyCooldownsTo(node)
        raw.then(node)
    }

    /**
     * 节点级冷却声明。
     *
     * 声明的每条作用域原语 ([NodeCooldownBuilder.user] / [group] / [global] / [bot] / [key])
     * 对应一个独立桶；多条同时声明 = 多桶串行判定。父子节点的桶会**叠加**: 执行命令时框架
     * 会从根到叶收集所有规则，统一 predict-then-commit。
     */
    public fun cooldown(block: NodeCooldownBuilder.() -> Unit) {
        val nb = NodeCooldownBuilder().apply(block)
        attachment.rules += nb.rules
        nb.coolingHandler?.let { attachment.coolingHandler = it }
    }

    /** 把已有的具名共享冷却挂到当前节点。同一 [Cooldown] 可挂在多个节点上共享桶。 */
    public fun cooldown(named: Cooldown) {
        attachment.shared += named
    }

    /**
     * 声明一个带值的可选 flag 参数。
     *
     * 用户使用 `-name value` 传入，**仅支持出现在命令末尾**。
     * 在 `executes {}` 中通过 `ctx.flag("name")` 读取。
     *
     * 示例:
     * ```
     * flag("g", "指定群号")
     * ```
     * 用户输入: `/xi group allow 猫猫 -g 123456`
     *
     * 多个 flag 可连续出现在末尾，顺序任意:
     * ```
     * /xi group allow 猫猫 -g 123456 -f
     * ```
     */
    public fun flag(name: String, description: String = "") {
        pendingFlags += FlagDef(name, description, hasValue = true)
    }

    /**
     * 声明一个 boolean flag（无值开关）。
     *
     * 用户使用 `-name` 即表示启用，**仅支持出现在命令末尾**。
     * 在 `executes {}` 中通过 `ctx.hasFlag("name")` 检查。
     */
    public fun booleanFlag(name: String, description: String = "") {
        pendingFlags += FlagDef(name, description, hasValue = false)
    }

    public fun executes(handler: suspend (source: CommandSource) -> Int) {
        raw.executes { ctx ->
            runBlocking { handler(ctx.source) }
        }
    }

    /**
     * 同 [executes]，但把 brigadier 的 [CommandContext] 一并交给 handler。
     *
     * 用在「字面量挂在参数节点下」的场景（`/perm group <组> info`）：此时组名是父参数节点的
     * 值，只有 ctx 能取到，而 [executes] 只给 [CommandSource]。
     */
    public fun executesContext(handler: suspend (CommandContext<CommandSource>) -> Int) {
        raw.executes { ctx ->
            runBlocking { handler(ctx) }
        }
    }

    /**
     * 仅用户（群消息/私聊）可执行。控制台执行时回复提示，命令仍在菜单中可见。
     */
    public fun executesUser(handler: suspend (source: MessageCommandSource) -> Int) {
        raw.executes { ctx ->
            val src = ctx.source
            if (src !is MessageCommandSource) {
                runBlocking { src.reply("该命令仅限用户使用") }
                return@executes 0
            }
            runBlocking { handler(src) }
        }
    }

    /**
     * 仅控制台可执行。用户执行时回复提示，命令仍在菜单中可见。
     */
    public fun executesConsole(handler: suspend (source: ConsoleCommandSource) -> Int) {
        raw.executes { ctx ->
            val src = ctx.source
            if (src !is ConsoleCommandSource) {
                runBlocking { src.reply("该命令仅限控制台使用") }
                return@executes 0
            }
            runBlocking { handler(src) }
        }
    }

    internal fun applyCooldownsTo(node: CommandNode<CommandSource>) {
        if (!attachment.isEmpty()) attachment.applyTo(node)
    }

    internal fun applyFlagsTo(node: CommandNode<CommandSource>) {
        if (pendingFlags.isNotEmpty()) FlagRegistry.register(node, pendingFlags.toList())
    }
}

@CommandDsl
public class ArgBuilder<T : Any>(
    private val argName: String,
    private val raw: RequiredArgumentBuilder<CommandSource, T>,
) {
    private val attachment = CooldownAttachment()

    public fun literal(name: String, block: LiteralBuilder.() -> Unit) {
        val child = LiteralArgumentBuilder.literal<CommandSource>(name)
        val sub = LiteralBuilder(child).apply(block)
        val node = child.build()
        sub.applyCooldownsTo(node)
        raw.then(node)
    }

    public fun <X : Any> argument(
        name: String,
        type: ArgumentType<X>,
        block: ArgBuilder<X>.() -> Unit,
    ) {
        val child = RequiredArgumentBuilder.argument<CommandSource, X>(name, type)
        val sub = ArgBuilder(name, child).apply(block)
        val node = child.build()
        sub.applyCooldownsTo(node)
        raw.then(node)
    }

    public fun requires(predicate: suspend CommandSource.() -> Boolean) {
        raw.requires { src -> runBlocking { predicate(src) } }
    }

    /** 限制该命令仅用户可见。 */
    public fun requireUser() {
        raw.requires { it is MessageCommandSource }
    }

    /** 限制该命令仅控制台可见。 */
    public fun requireConsole() {
        raw.requires { it is ConsoleCommandSource }
    }

    /**
     * 自动补全建议。
     *
     * 提供给客户端的 suggestions 输入: 包装 Brigadier `RequiredArgumentBuilder.suggests`。
     * Lambda 参数 (ctx, builder) 与 Brigadier 原生签名一致，返回值通过 `builder.build()` /
     * `builder.buildFuture()` 构造 [Suggestions]。
     *
     * 示例: 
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

    public fun executes(handler: suspend (CommandContext<CommandSource>) -> Int) {
        raw.executes { ctx ->
            runBlocking { handler(ctx) }
        }
    }

    /** 仅用户可执行。控制台执行时回复提示。 */
    public fun executesUser(handler: suspend (CommandContext<CommandSource>) -> Int) {
        raw.executes { ctx ->
            val src = ctx.source
            if (src !is MessageCommandSource) {
                runBlocking { src.reply("该命令仅限用户使用") }
                return@executes 0
            }
            runBlocking { handler(ctx) }
        }
    }

    /** 仅控制台可执行。用户执行时回复提示。 */
    public fun executesConsole(handler: suspend (CommandContext<CommandSource>) -> Int) {
        raw.executes { ctx ->
            val src = ctx.source
            if (src !is ConsoleCommandSource) {
                runBlocking { src.reply("该命令仅限控制台使用") }
                return@executes 0
            }
            runBlocking { handler(ctx) }
        }
    }

    /** 同 [LiteralBuilder.cooldown]: 节点级冷却。 */
    public fun cooldown(block: NodeCooldownBuilder.() -> Unit) {
        val nb = NodeCooldownBuilder().apply(block)
        attachment.rules += nb.rules
        nb.coolingHandler?.let { attachment.coolingHandler = it }
    }

    /** 同 [LiteralBuilder.cooldown]: 挂具名共享冷却。 */
    public fun cooldown(named: Cooldown) {
        attachment.shared += named
    }

    internal fun applyCooldownsTo(node: CommandNode<CommandSource>) {
        if (!attachment.isEmpty()) attachment.applyTo(node)
    }
}

/**
 * 节点级冷却 DSL。提供作用域原语 [user] / [group] / [global] / [bot] / [key]，每条
 * 等价于一个独立桶；多条同时声明 = 多桶串行判定。
 *
 * 默认 key 维度由作用域决定（详见 [CooldownScope] 注释）；私聊 [group] 维度由框架自动
 * 跳过。`anonymousNamePrefix` 暴露给框架推导匿名规则名（暂未启用，留作后续配置覆盖）。
 */
@CommandDsl
public class NodeCooldownBuilder internal constructor() {
    internal val rules: MutableList<CooldownRuleSpec> = mutableListOf()
    internal var coolingHandler: NodeCoolingHandler? = null

    /**
     * `(name, botId, userId)` 维度。`name` 默认从命令路径派生；显式传入 [name] 可参与
     * 配置覆盖与 bypass 权限节点 `cooldown.bypass.<name>`。
     */
    public fun user(
        duration: Duration,
        capacity: Int = 1,
        name: String = anonymousName("user"),
        strategy: CooldownStrategy = CooldownStrategy.FIXED_WINDOW,
        persistent: Boolean = false,
    ) {
        rules += CooldownRuleSpec(name, CooldownScope.USER, duration, capacity, strategy, persistent)
    }

    /** `(name, botId, groupId)` 维度；私聊场景该桶**自动跳过**。 */
    public fun group(
        duration: Duration,
        capacity: Int = 1,
        name: String = anonymousName("group"),
        strategy: CooldownStrategy = CooldownStrategy.FIXED_WINDOW,
        persistent: Boolean = false,
    ) {
        rules += CooldownRuleSpec(name, CooldownScope.GROUP, duration, capacity, strategy, persistent)
    }

    /** `(name)` 维度，全局单桶。 */
    public fun global(
        duration: Duration,
        capacity: Int = 1,
        name: String = anonymousName("global"),
        strategy: CooldownStrategy = CooldownStrategy.FIXED_WINDOW,
        persistent: Boolean = false,
    ) {
        rules += CooldownRuleSpec(name, CooldownScope.GLOBAL, duration, capacity, strategy, persistent)
    }

    /** `(name, botId)` 维度。 */
    public fun bot(
        duration: Duration,
        capacity: Int = 1,
        name: String = anonymousName("bot"),
        strategy: CooldownStrategy = CooldownStrategy.FIXED_WINDOW,
        persistent: Boolean = false,
    ) {
        rules += CooldownRuleSpec(name, CooldownScope.BOT, duration, capacity, strategy, persistent)
    }

    /**
     * 自定义 key 兜底。`builder` 返回 null 表示该桶跳过（与私聊 group 的 fallback 一致）。
     */
    public fun key(
        duration: Duration,
        capacity: Int = 1,
        name: String = anonymousName("custom"),
        strategy: CooldownStrategy = CooldownStrategy.FIXED_WINDOW,
        persistent: Boolean = false,
        builder: (top.zoyn.xkbot.api.command.CommandSource) -> top.zoyn.xkbot.api.command.cooldown.CooldownKey?,
    ) {
        rules += CooldownRuleSpec(
            name = name,
            scope = CooldownScope.CUSTOM,
            window = duration,
            capacity = capacity,
            strategy = strategy,
            persistent = persistent,
            keyBuilder = builder,
        )
    }

    /** 节点级 onCooling 回调。多桶同时拒绝时，dispatcher 仅会调用一次（剩余时间最长的那条）。 */
    public fun onCooling(handler: NodeCoolingHandler) {
        coolingHandler = handler
    }

    private fun anonymousName(scopeTag: String): String =
        "anon-${scopeTag}-${System.identityHashCode(this).toString(16)}-${rules.size}"
}

/** [Command.SINGLE_SUCCESS] 别名，便于在 DSL 中收尾。 */
public const val SINGLE_SUCCESS: Int = 1

/** 字符串参数: 吃一个空格分隔的 token（支持中文等 Unicode 字符）。 */
public fun word(): ArgumentType<String> = UnicodeWordArgumentType

/** 字符串参数: 吃带引号或剩余字符串。 */
public fun greedyString(): ArgumentType<String> = StringArgumentType.greedyString()

/** Int 参数。 */
public fun integer(min: Int = Int.MIN_VALUE, max: Int = Int.MAX_VALUE): ArgumentType<Int> =
    IntegerArgumentType.integer(min, max)

/** Long 参数（适合 QQ 号 / 群号）。 */
public fun long(min: Long = Long.MIN_VALUE, max: Long = Long.MAX_VALUE): ArgumentType<Long> =
    LongArgumentType.longArg(min, max)

/**
 * 在 [CommandContext] 上做属性委托读取参数: 
 * ```
 * executes { ctx ->
 *     val target: QQUser by ctx
 *     val time: Duration by ctx
 *     val img: MessageSegment.Image by ctx
 *     ...
 * }
 * ```
 *
 * 自动处理需要回查占位符的类型（QQUser / MessageSegment.Image / MessageSegment.Reply / Message）。
 * 变量名必须与 argument 注册时的 name 一致。
 */
public inline operator fun <reified T : Any> CommandContext<CommandSource>.getValue(
    thisRef: Any?,
    property: KProperty<*>,
): T {
    val name = property.name
    val klass = T::class.java
    // 需要回查占位符的类型走 resolver
    @Suppress("UNCHECKED_CAST")
    return when {
        klass == QQUser::class.java -> userArg(name) as T
        klass == MessageSegment.Image::class.java -> imageArg(name) as T
        klass == Message::class.java -> messageArg(name) as T
        else -> getArgument(name, klass)
    }
}

/**
 * 支持 Unicode 的 word 参数类型。
 *
 * 与 [StringArgumentType.word] 不同，本实现读取任何非空格字符作为一个 token，
 * 因此中文、日文、韩文等 Unicode 字符均可正常解析。
 */
private object UnicodeWordArgumentType : ArgumentType<String> {

    override fun parse(reader: StringReader): String {
        val start = reader.cursor
        while (reader.canRead() && reader.peek() != ' ') {
            reader.skip()
        }
        if (reader.cursor == start) {
            throw SimpleCommandExceptionType { "需要一个参数" }.createWithContext(reader)
        }
        return reader.string.substring(start, reader.cursor)
    }

    override fun getExamples(): Collection<String> = listOf("word", "你好")
}

// ---------------------------------------------------------------------------
// Flag 读取扩展函数
// ---------------------------------------------------------------------------

/** 读取 flag 值，未提供时返回 null。 */
public fun CommandContext<CommandSource>.flag(name: String): String? =
    source.flags[name]

/** 读取 flag 值并转为 Long，未提供或格式错误时返回 null。 */
public fun CommandContext<CommandSource>.flagLong(name: String): Long? =
    source.flags[name]?.toLongOrNull()

/** 读取 flag 值并转为 Int，未提供或格式错误时返回 null。 */
public fun CommandContext<CommandSource>.flagInt(name: String): Int? =
    source.flags[name]?.toIntOrNull()

/** 检查 boolean flag 是否存在。 */
public fun CommandContext<CommandSource>.hasFlag(name: String): Boolean =
    source.flags.containsKey(name)
