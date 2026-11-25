package top.zoyn.xkbot.console

import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.tree.LiteralCommandNode
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.MessageCommandSource
import top.zoyn.xkbot.api.command.dsl.CommandDescriptionRegistry
import top.zoyn.xkbot.api.command.dsl.commands
import top.zoyn.xkbot.api.command.dsl.flag
import top.zoyn.xkbot.api.command.dsl.user
import top.zoyn.xkbot.api.command.dsl.word
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.permission.CheckTrace
import top.zoyn.xkbot.api.permission.GroupRole
import top.zoyn.xkbot.api.permission.Holder
import top.zoyn.xkbot.api.permission.NodeEntry
import top.zoyn.xkbot.api.permission.ParentEntry
import top.zoyn.xkbot.api.permission.PermScope
import top.zoyn.xkbot.api.permission.PermissionAdmin
import top.zoyn.xkbot.api.permission.PermissionAdminException
import top.zoyn.xkbot.api.permission.PermissionDeclaration
import top.zoyn.xkbot.api.permission.PermissionRegistry
import top.zoyn.xkbot.api.permission.ResolveLayer
import top.zoyn.xkbot.api.permission.TraceHit
import top.zoyn.xkbot.api.permission.UserSubject

/**
 * `/perm` 命令树（对照 `docs/XKPERM-PLAN.md` §6）。
 *
 * 一个命令同时服务群聊、私聊与控制台：
 * - 作用域 flag `-here` 取当前群；`-g <群号>` 显式指定；都不给 = 全局；两个同时给报错。
 * - 时长 flag `-t <时长>`（`30s` / `10m` / `2h` / `7d` / `1h30m`），缺省 = 永久。
 * - 权限：`xkbot.perm.view`（只读）与 `xkbot.perm.manage`（写），默认均拒绝。
 *
 * flag 由框架在解析前从 payload 里抽走（`FlagRegistry`），handler 里通过
 * [CommandSource.flags] 读取，因此字面量节点与参数节点都能拿到同一份值。
 */
public object PermCommand {

    public const val PERM_VIEW: String = "xkbot.perm.view"
    public const val PERM_MANAGE: String = "xkbot.perm.manage"

    /** `-g` / `-here` / `-t` 三个 flag 在整棵子树里只需声明一次（框架按根节点递归收集）。 */
    private fun top.zoyn.xkbot.api.command.dsl.LiteralBuilder.permissionFlags() {
        flag("g", "作用域：指定群号")
        booleanFlag("here", "作用域：当前群")
        flag("t", "时长：30s / 10m / 2h / 7d / 1h30m")
    }

    /** 本命令自身声明的权限节点，由框架启动时注册进 [PermissionRegistry]（默认拒绝）。 */
    public fun declarations(): List<PermissionDeclaration> = listOf(
        PermissionDeclaration(PERM_VIEW, "查看权限节点、组与判定解释", false),
        PermissionDeclaration(PERM_MANAGE, "管理权限（增删节点 / 组 / 继承）", false),
    )

    /** 当前 provider 不支持管理能力（如 noop）时的占位命令。 */
    public fun buildUnsupported(): LiteralCommandNode<CommandSource> {
        registerDescriptions()
        return commands("perm") {
            description("权限管理")
            requires { hasPermission(PERM_VIEW) || hasPermission(PERM_MANAGE) }
            executes { source ->
                source.reply("当前权限提供者不支持管理操作（permission.provider 请设为 xkperm）")
                0
            }
        }
    }

    public fun build(
        admin: PermissionAdmin,
        registry: PermissionRegistry,
    ): LiteralCommandNode<CommandSource> {
        registerDescriptions()
        return commands("perm") {
            description("权限管理")
            permissionFlags()
            requires { hasPermission(PERM_VIEW) || hasPermission(PERM_MANAGE) }
            executes { source ->
                source.reply(helpText())
                1
            }

            // ---------------- /perm check <节点> [目标] ----------------
            literal("check") {
                description("解释一个节点的判定结果")
                argument("node", word()) {
                    executes { ctx ->
                        ctx.source.checkNode(admin, registry, ctx.getArgument("node", String::class.java), null)
                    }
                    argument("target", user()) {
                        executes { ctx ->
                            ctx.source.checkNode(
                                admin,
                                registry,
                                ctx.getArgument("node", String::class.java),
                                ctx.getArgument("target", top.zoyn.xkbot.api.command.QQUser::class.java).qq,
                            )
                        }
                    }
                }
            }

            // ---------------- /perm nodes [前缀] ----------------
            literal("nodes") {
                description("列出插件声明的权限节点")
                executes { source -> source.listNodes(registry, null) }
                argument("prefix", word()) {
                    executes { ctx ->
                        ctx.source.listNodes(registry, ctx.getArgument("prefix", String::class.java))
                    }
                }
            }

            // ---------------- /perm user <目标> ... ----------------
            literal("user") {
                description("管理某个用户的权限")
                argument("target", user()) {
                    literal("info") {
                        description("查看该用户的节点与继承")
                        executesContext { ctx -> ctx.source.userInfo(admin, ctx.userQq()) }
                    }
                    literal("set") {
                        description("设置节点：set <节点> [true|false]")
                        requires { hasPermission(PERM_MANAGE) }
                        argument("node", word()) {
                            executes { ctx -> ctx.source.setNode(admin, Holder.User(ctx.userQq()), ctx.node(), true) }
                            argument("value", word()) {
                                executes { ctx ->
                                    ctx.source.setNode(
                                        admin,
                                        Holder.User(ctx.userQq()),
                                        ctx.node(),
                                        ctx.booleanFlag("value"),
                                    )
                                }
                            }
                        }
                    }
                    literal("unset") {
                        description("取消节点")
                        requires { hasPermission(PERM_MANAGE) }
                        argument("node", word()) {
                            executes { ctx -> ctx.source.unsetNode(admin, Holder.User(ctx.userQq()), ctx.node()) }
                        }
                    }
                    literal("parent") {
                        description("管理继承：parent add|remove <组>")
                        requires { hasPermission(PERM_MANAGE) }
                        literal("add") {
                            argument("group", word()) {
                                executes { ctx ->
                                    ctx.source.addParent(admin, Holder.User(ctx.userQq()), ctx.group())
                                }
                            }
                        }
                        literal("remove") {
                            argument("group", word()) {
                                executes { ctx ->
                                    ctx.source.removeParent(admin, Holder.User(ctx.userQq()), ctx.group())
                                }
                            }
                        }
                    }
                }
            }

            // ---------------- /perm group ... ----------------
            literal("group") {
                description("组管理")
                literal("list") {
                    description("列出所有权限组")
                    executes { source -> source.groupList(admin) }
                }
                argument("group", word()) {
                    literal("info") {
                        description("查看组的节点、继承与成员")
                        executesContext { ctx -> ctx.source.groupInfo(admin, ctx.group()) }
                    }
                    literal("create") {
                        description("创建组：create [显示名]")
                        requires { hasPermission(PERM_MANAGE) }
                        executesContext { ctx -> ctx.source.createGroup(admin, ctx.group(), null) }
                        argument("display", word()) {
                            executes { ctx ->
                                ctx.source.createGroup(admin, ctx.group(), ctx.getArgument("display", String::class.java))
                            }
                        }
                    }
                    literal("delete") {
                        description("删除组")
                        requires { hasPermission(PERM_MANAGE) }
                        executesContext { ctx -> ctx.source.deleteGroup(admin, ctx.group()) }
                    }
                    literal("set") {
                        description("设置节点：set <节点> [true|false]")
                        requires { hasPermission(PERM_MANAGE) }
                        argument("node", word()) {
                            executes { ctx -> ctx.source.setNode(admin, Holder.Group(ctx.group()), ctx.node(), true) }
                            argument("value", word()) {
                                executes { ctx ->
                                    ctx.source.setNode(
                                        admin,
                                        Holder.Group(ctx.group()),
                                        ctx.node(),
                                        ctx.booleanFlag("value"),
                                    )
                                }
                            }
                        }
                    }
                    literal("unset") {
                        description("取消节点")
                        requires { hasPermission(PERM_MANAGE) }
                        argument("node", word()) {
                            executes { ctx -> ctx.source.unsetNode(admin, Holder.Group(ctx.group()), ctx.node()) }
                        }
                    }
                    literal("parent") {
                        description("管理组继承：parent add|remove <父组>")
                        requires { hasPermission(PERM_MANAGE) }
                        literal("add") {
                            argument("parent", word()) {
                                executes { ctx ->
                                    ctx.source.addParent(admin, Holder.Group(ctx.group()), ctx.getArgument("parent", String::class.java))
                                }
                            }
                        }
                        literal("remove") {
                            argument("parent", word()) {
                                executes { ctx ->
                                    ctx.source.removeParent(admin, Holder.Group(ctx.group()), ctx.getArgument("parent", String::class.java))
                                }
                            }
                        }
                    }
                    literal("weight") {
                        description("设置组权重")
                        requires { hasPermission(PERM_MANAGE) }
                        argument("weight", IntegerArgumentType.integer()) {
                            executes { ctx ->
                                val weight = ctx.getArgument("weight", Int::class.java)
                                ctx.source.updateGroupWeight(admin, ctx.group(), weight)
                            }
                        }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 子命令实现
    // ------------------------------------------------------------------

    private suspend fun CommandSource.checkNode(
        admin: PermissionAdmin,
        registry: PermissionRegistry,
        node: String,
        explicitTarget: Long?,
    ): Int {
        val target = explicitTarget ?: resolveSelfTarget()
        if (target == null) {
            reply("控制台必须指定目标：/perm check <节点> <目标>")
            return 0
        }
        val scope = when (val r = resolveScope()) {
            is ScopeResult.Ok -> r.scope
            is ScopeResult.Error -> {
                reply(r.message)
                return 0
            }
        }
        val gid = (scope as? PermScope.QqGroup)?.groupId
        val declaredRole = (subject as? top.zoyn.xkbot.api.permission.GroupMemberSubject)
            ?.role
            ?.takeIf { it != GroupRole.UNKNOWN }
        val role = declaredRole ?: if (gid != null) GroupRole.MEMBER else GroupRole.UNKNOWN
        val trace = try {
            admin.explain(target, gid, role, node)
        } catch (t: PermissionAdminException) {
            reply(t.message ?: "参数错误")
            return 0
        }
        // 把解释时用的作用域/身份一并打出来：身份拿不到时判定会按成员处理，
        // 显式写出来才不会让「管理员没有身份组权限」这种问题被误判成 bug。
        reply(renderContextLine(gid, role, declaredRole != null) + "\n" + renderTrace(trace, registry))
        return 1
    }

    /** 判定上下文：作用域 + 解释时采用的身份。 */
    private fun renderContextLine(gid: Long?, role: GroupRole, roleKnown: Boolean): String = buildString {
        append("判定上下文：")
        append(if (gid == null) "全局" else "群 $gid")
        val roleText = when (role) {
            GroupRole.OWNER -> "群主(owner)"
            GroupRole.ADMIN -> "管理员(admin)"
            GroupRole.MEMBER -> if (roleKnown) "成员(member)" else "成员(member，身份未知按成员处理)"
            GroupRole.UNKNOWN -> "无（全局判定不涉及身份组）"
        }
        append(" · 身份 ").append(roleText)
    }

    private suspend fun CommandSource.listNodes(registry: PermissionRegistry, prefix: String?): Int {
        val all = registry.all().filter { prefix == null || it.node.startsWith(prefix) }
        if (all.isEmpty()) {
            reply(if (prefix == null) "（无已注册权限节点）" else "（没有以 $prefix 开头的权限节点）")
            return 1
        }
        val shown = all.take(MAX_LINES)
        val body = buildString {
            append("已注册权限节点（${all.size}）：\n")
            append(shown.joinToString("\n") { p ->
                val default = if (p.defaultValue) "默认允许" else "默认拒绝"
                "  ${p.node}${if (p.description.isEmpty()) "" else " - ${p.description}"} [$default]"
            })
            if (all.size > shown.size) {
                append("\n…共 ${all.size} 条，完整列表请到 Web 控制台查看")
            }
        }
        reply(body)
        return 1
    }

    private suspend fun CommandSource.userInfo(admin: PermissionAdmin, qq: Long): Int {
        val scopeFilter = when (val r = resolveScope()) {
            is ScopeResult.Ok -> r.scope
            is ScopeResult.Error -> {
                reply(r.message)
                return 0
            }
        }
        // 不带 flag 时列出所有作用域；显式给了 -here / -g 就只列该作用域
        val explicit = hasFlag("here") || flagValue("g") != null
        val filter: PermScope? = if (explicit) scopeFilter else null
        val holder = Holder.User(qq)
        val nodes = admin.listNodes(holder, filter)
        val parents = admin.listParents(holder, filter)
        reply(renderHolderInfo("用户 $qq", nodes, parents, filter))
        return 1
    }

    private suspend fun CommandSource.groupInfo(admin: PermissionAdmin, name: String): Int {
        val group = admin.groups().firstOrNull { it.name == name }
        if (group == null) {
            reply("权限组不存在：$name")
            return 0
        }
        val nodes = admin.listNodes(Holder.Group(group.name))
        val parents = admin.listParents(Holder.Group(group.name))
        val members = admin.members(group.name)
        val header = buildString {
            append(group.name)
            if (group.displayName != group.name) append("（${group.displayName}）")
            append(" 权重 ").append(group.weight)
            if (group.builtin) append(" [内置]")
        }
        val memberText = if (members.isEmpty()) {
            ""
        } else {
            "\n成员（${members.size}）：" + members.take(MAX_LINES).joinToString("") { m ->
                "\n  " + holderLabel(m.holder, m.scope)
            }
        }
        reply(renderHolderInfo(header, nodes, parents, null) + memberText)
        return 1
    }

    private suspend fun CommandSource.groupList(admin: PermissionAdmin): Int {
        val groups = admin.groups()
        if (groups.isEmpty()) {
            reply("（无权限组）")
            return 1
        }
        val shown = groups.take(MAX_LINES)
        val body = buildString {
            append("权限组（${groups.size}）：\n")
            append(shown.joinToString("\n") { g ->
                val tag = if (g.builtin) " [内置]" else ""
                "  ${g.name}${if (g.displayName != g.name) "（${g.displayName}）" else ""} 权重 ${g.weight}$tag"
            })
            if (groups.size > shown.size) {
                append("\n…共 ${groups.size} 条，完整列表请到 Web 控制台查看")
            }
        }
        reply(body)
        return 1
    }

    private suspend fun CommandSource.setNode(admin: PermissionAdmin, holder: Holder, node: String, value: Boolean): Int {
        val (scope, expiresAt) = resolveScopeAndExpiry() ?: return 0
        val result = guard("操作失败") {
            admin.setNode(holder, node, value, scope, expiresAt, operatorId())
            "已为 ${holderLabel(holder, scope)} 设置 $node = $value${
                scopeSuffix(scope, expiresAt)
            }"
        }
        reply(result)
        return 1
    }

    private suspend fun CommandSource.unsetNode(admin: PermissionAdmin, holder: Holder, node: String): Int {
        val scope = when (val r = resolveScope()) {
            is ScopeResult.Ok -> r.scope
            is ScopeResult.Error -> {
                reply(r.message)
                return 0
            }
        }
        val result = guard("操作失败") {
            val removed = admin.unsetNode(holder, node, scope, operatorId())
            if (removed) {
                "已为 ${holderLabel(holder, scope)} 取消 $node${scopeSuffix(scope, null)}"
            } else {
                "没有可取消的节点：${holderLabel(holder, scope)} $node"
            }
        }
        reply(result)
        return 1
    }

    private suspend fun CommandSource.addParent(admin: PermissionAdmin, holder: Holder, group: String): Int {
        val (scope, expiresAt) = resolveScopeAndExpiry() ?: return 0
        val result = guard("操作失败") {
            admin.addParent(holder, group, scope, expiresAt, operatorId())
            "已让 ${holderLabel(holder, scope)} 继承 $group${scopeSuffix(scope, expiresAt)}"
        }
        reply(result)
        return 1
    }

    private suspend fun CommandSource.removeParent(admin: PermissionAdmin, holder: Holder, group: String): Int {
        val scope = when (val r = resolveScope()) {
            is ScopeResult.Ok -> r.scope
            is ScopeResult.Error -> {
                reply(r.message)
                return 0
            }
        }
        val result = guard("操作失败") {
            val removed = admin.removeParent(holder, group, scope, operatorId())
            if (removed) {
                "已让 ${holderLabel(holder, scope)} 解除 $group 的继承"
            } else {
                "没有该继承关系：${holderLabel(holder, scope)} → $group"
            }
        }
        reply(result)
        return 1
    }

    private suspend fun CommandSource.createGroup(admin: PermissionAdmin, name: String, displayName: String?): Int {
        val result = guard("操作失败") {
            admin.createGroup(name, displayName ?: name, 0, operatorId())
            "已创建权限组：$name"
        }
        reply(result)
        return 1
    }

    private suspend fun CommandSource.deleteGroup(admin: PermissionAdmin, name: String): Int {
        val result = guard("操作失败") {
            val removed = admin.deleteGroup(name, operatorId())
            if (removed) "已删除权限组：$name" else "权限组不存在：$name"
        }
        reply(result)
        return 1
    }

    private suspend fun CommandSource.updateGroupWeight(admin: PermissionAdmin, name: String, weight: Int): Int {
        val result = guard("操作失败") {
            admin.updateGroup(name, weight = weight, operator = operatorId())
            "已把权限组 $name 的权重设为 $weight"
        }
        reply(result)
        return 1
    }

    // ------------------------------------------------------------------
    // 说明 / 渲染
    // ------------------------------------------------------------------

    private fun registerDescriptions() {
        CommandDescriptionRegistry.register("perm", "权限管理")
        CommandDescriptionRegistry.register("perm/check", "解释一个节点的判定结果")
        CommandDescriptionRegistry.register("perm/nodes", "列出插件声明的权限节点")
        CommandDescriptionRegistry.register("perm/user", "管理某个用户的权限")
        CommandDescriptionRegistry.register("perm/group", "组管理")
    }

    private fun helpText(): String = buildString {
        append("权限管理（/perm）：\n")
        append("  /perm check <节点> [目标] [-here|-g 群号]   解释判定\n")
        append("  /perm nodes [前缀]                        列出已声明节点\n")
        append("  /perm user <目标> info [-here|-g 群号]\n")
        append("  /perm user <目标> set <节点> [true|false] [-here|-g 群号] [-t 时长]\n")
        append("  /perm user <目标> unset <节点> [-here|-g 群号]\n")
        append("  /perm user <目标> parent add|remove <组> [-here|-g 群号] [-t 时长]\n")
        append("  /perm group list | <组> info | <组> create [显示名] | <组> delete\n")
        append("  /perm group <组> set|unset <节点> [true|false] [-here|-g 群号] [-t 时长]\n")
        append("  /perm group <组> parent add|remove <父组> | <组> weight <整数>\n")
        append("-here 表示当前群；-g 指定群号；都不给为全局。时长示例：30m、2h、1h30m。")
    }

    private fun renderTrace(trace: CheckTrace, registry: PermissionRegistry): String = buildString {
        val verdict = when {
            trace.superuser -> "允许（超级管理员）"
            trace.result == top.zoyn.xkbot.api.permission.Tristate.TRUE -> "允许"
            trace.result == top.zoyn.xkbot.api.permission.Tristate.FALSE -> "拒绝"
            else -> "未设置"
        }
        append("节点 ").append(trace.node).append(" → ").append(verdict)

        if (trace.superuser) return@buildString

        val decided = trace.decidedBy
        if (decided != null) {
            append("\n命中：").append(hitLabel(decided))
            // 按值比较：Resolver 可能给出内容相同的副本，引用比较会把命中项自己也列进"其他候选"
            val others = trace.candidates.filter { it != decided }.distinct()
            append("\n同层其他候选：")
            append(if (others.isEmpty()) "无" else others.joinToString("；") { hitLabel(it) })
        } else {
            val fallback = registry.defaultValue(trace.node)
            val text = when (fallback) {
                true -> "允许"
                false -> "拒绝"
                null -> "拒绝（未声明，按拒绝处理）"
            }
            append("\n未设置 → 使用插件默认值：").append(text)
        }
    }

    private fun hitLabel(hit: TraceHit): String = buildString {
        append(layerLabel(hit.layer))
        append("（").append(scopeLabel(hit.scope)).append("）")
        append(" · ").append(holderName(hit.holder))
        append(" · ").append(hit.pattern).append(" = ").append(hit.value)
        if (hit.via.isNotEmpty()) append(" · 经由 ").append(hit.via.joinToString(" → "))
    }

    private fun layerLabel(layer: ResolveLayer): String = when (layer) {
        ResolveLayer.USER_LOCAL -> "L1 用户本群"
        ResolveLayer.USER_GLOBAL -> "L2 用户全局"
        ResolveLayer.GROUP_LOCAL -> "L3 组本群"
        ResolveLayer.GROUP_GLOBAL -> "L4 组全局"
        ResolveLayer.ROLE_LOCAL -> "L5 身份本群"
        ResolveLayer.ROLE_GLOBAL -> "L6 身份全局"
        ResolveLayer.DEFAULT_LOCAL -> "L7 默认组本群"
        ResolveLayer.DEFAULT_GLOBAL -> "L8 默认组全局"
    }

    private fun renderHolderInfo(
        title: String,
        nodes: List<NodeEntry>,
        parents: List<ParentEntry>,
        filter: PermScope?,
    ): String = buildString {
        append(title)
        if (filter != null) append("（").append(scopeLabel(filter)).append("）")
        append("\n节点：")
        if (nodes.isEmpty()) {
            append("无")
        } else {
            val shown = nodes.take(MAX_LINES)
            append(shown.joinToString("") { entry ->
                "\n  ${entry.node} = ${entry.value} · ${scopeLabel(entry.scope)} · ${
                    expiryLabel(entry.expiresAt)
                }"
            })
            if (nodes.size > shown.size) append("\n  …共 ${nodes.size} 条，完整列表请到 Web 控制台查看")
        }
        append("\n继承：")
        if (parents.isEmpty()) {
            append("无")
        } else {
            append(parents.take(MAX_LINES).joinToString("") { entry ->
                "\n  ${entry.group} · ${scopeLabel(entry.scope)} · ${expiryLabel(entry.expiresAt)}"
            })
        }
    }

    private fun scopeLabel(scope: PermScope): String = when (scope) {
        PermScope.Global -> "全局"
        is PermScope.QqGroup -> "群 ${scope.groupId}"
    }

    private fun holderName(holder: Holder): String = when (holder) {
        is Holder.User -> "用户 ${holder.qq}"
        is Holder.Group -> "组 ${holder.name}"
    }

    private fun holderLabel(holder: Holder, scope: PermScope): String = buildString {
        append(holderName(holder))
        if (scope != PermScope.Global) append("（").append(scopeLabel(scope)).append("）")
    }

    private fun expiryLabel(expiresAt: Long?): String {
        if (expiresAt == null) return "永久"
        val remain = expiresAt - System.currentTimeMillis()
        return if (remain <= 0) "已过期" else "剩余 ${formatDuration(remain)}"
    }

    private fun scopeSuffix(scope: PermScope, expiresAt: Long?): String = buildString {
        append("（").append(scopeLabel(scope))
        if (expiresAt != null) append("，").append(expiryLabel(expiresAt))
        append("）")
    }

    /** 把毫秒格式化为 `1h30m` / `7d` / `45s`（只取最大的两个单位，够读）。 */
    internal fun formatDuration(millis: Long): String {
        if (millis <= 0) return "0s"
        var remain = millis / 1000
        val day = remain / 86_400
        remain %= 86_400
        val hour = remain / 3_600
        remain %= 3_600
        val minute = remain / 60
        val second = remain % 60
        val parts = mutableListOf<String>()
        if (day > 0) parts += "${day}d"
        if (hour > 0) parts += "${hour}h"
        if (minute > 0) parts += "${minute}m"
        if (parts.isEmpty() || (second > 0 && parts.size < 2)) parts += "${second}s"
        return parts.take(2).joinToString("")
    }

    /**
     * 解析 `30s` / `10m` / `2h` / `7d` / `1h30m`。
     *
     * 纯数字按秒解释；无法解析返回 null。
     */
    internal fun parseDurationMs(text: String): Long? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        trimmed.toLongOrNull()?.let { seconds -> return if (seconds > 0) seconds * 1000 else null }

        var total = 0L
        var index = 0
        var matched = false
        while (index < trimmed.length) {
            val start = index
            while (index < trimmed.length && trimmed[index].isDigit()) index++
            if (start == index) return null
            val value = trimmed.substring(start, index).toLongOrNull() ?: return null
            if (index >= trimmed.length) return null
            val unit = trimmed[index]
            index++
            val factor = when (unit) {
                's' -> 1_000L
                'm' -> 60_000L
                'h' -> 3_600_000L
                'd' -> 86_400_000L
                else -> return null
            }
            total += value * factor
            matched = true
        }
        return if (matched && total > 0) total else null
    }

    // ------------------------------------------------------------------
    // flag / 作用域解析
    // ------------------------------------------------------------------

    private fun CommandSource.flagValue(name: String): String? = flags[name]

    private fun CommandSource.hasFlag(name: String): Boolean = flags[name] == "true"

    private fun CommandSource.operatorId(): Long? = (this as? MessageCommandSource)?.sender?.qq

    /** 默认目标 = 自己（控制台没有"自己"，返回 null 由调用方报错）。 */
    private fun CommandSource.resolveSelfTarget(): Long? = when (val s = subject) {
        is UserSubject -> s.userId.takeIf { it != 0L }
        else -> (s as? top.zoyn.xkbot.api.permission.GroupMemberSubject)?.userId
    }

    private sealed interface ScopeResult {
        data class Ok(val scope: PermScope) : ScopeResult
        data class Error(val message: String) : ScopeResult
    }

    private fun CommandSource.resolveScope(): ScopeResult {
        val groupFlag = flagValue("g")
        val here = hasFlag("here")
        if (here && groupFlag != null) {
            return ScopeResult.Error("-here 与 -g 不能同时使用，请二选一")
        }
        if (here) {
            val source = this as? MessageCommandSource
                ?: return ScopeResult.Error("私聊中不能使用 -here，请改用 -g <群号>")
            val gid = (source.event as? GroupMessageEvent)?.groupId
                ?: return ScopeResult.Error("私聊中不能使用 -here，请改用 -g <群号>")
            return ScopeResult.Ok(PermScope.QqGroup(gid))
        }
        if (groupFlag != null) {
            val gid = groupFlag.toLongOrNull()
                ?: return ScopeResult.Error("-g 需要群号（数字），收到：$groupFlag")
            if (gid <= 0) return ScopeResult.Error("-g 需要正数群号，收到：$groupFlag")
            return ScopeResult.Ok(PermScope.QqGroup(gid))
        }
        return ScopeResult.Ok(PermScope.Global)
    }

    /** 解析作用域 + 过期时间；出错时已回复并返回 null。 */
    private suspend fun CommandSource.resolveScopeAndExpiry(): Pair<PermScope, Long?>? {
        val scope = when (val r = resolveScope()) {
            is ScopeResult.Ok -> r.scope
            is ScopeResult.Error -> {
                reply(r.message)
                return null
            }
        }
        val durationText = flagValue("t") ?: return scope to null
        val millis = parseDurationMs(durationText)
        if (millis == null) {
            reply("时长格式不正确：$durationText（示例：30s、10m、2h、7d、1h30m）")
            return null
        }
        return scope to (System.currentTimeMillis() + millis)
    }

    /** 统一捕获 [PermissionAdminException]：消息原样回复；其他异常记日志并回复「操作失败」。 */
    private suspend fun CommandSource.guard(prefix: String, block: suspend () -> String): String = try {
        block()
    } catch (t: PermissionAdminException) {
        t.message ?: "参数错误"
    } catch (t: Throwable) {
        PACKAGE_LOGGER.warn("$prefix: {}", t.message, t)
        "$prefix：${t.message ?: t::class.simpleName}"
    }

    private val PACKAGE_LOGGER: org.slf4j.Logger =
        org.slf4j.LoggerFactory.getLogger("top.zoyn.xkbot.console.PermCommand")

    private const val MAX_LINES: Int = 30

    private fun com.mojang.brigadier.context.CommandContext<CommandSource>.node(): String =
        getArgument("node", String::class.java)

    private fun com.mojang.brigadier.context.CommandContext<CommandSource>.group(): String =
        getArgument("group", String::class.java)

    private fun com.mojang.brigadier.context.CommandContext<CommandSource>.userQq(): Long =
        getArgument("target", top.zoyn.xkbot.api.command.QQUser::class.java).qq

    /** `true` / `false`（也认 `on`/`off`、`1`/`0`），其余按 true 处理。 */
    private fun com.mojang.brigadier.context.CommandContext<CommandSource>.booleanFlag(name: String): Boolean {
        val raw = getArgument(name, String::class.java).lowercase()
        return when (raw) {
            "false", "off", "0", "no" -> false
            else -> true
        }
    }
}
