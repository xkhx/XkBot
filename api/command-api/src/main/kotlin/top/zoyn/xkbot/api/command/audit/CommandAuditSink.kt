package top.zoyn.xkbot.api.command.audit

/**
 * 命令执行的审计接收方。
 *
 * 解耦目的：让 [top.zoyn.xkbot.api.command.CommandRegistry] 实现可以把每次命令执行结果
 * 上报到一个外部 sink，而不直接依赖 `web-console` 模块（那会形成 api → core 的反向依赖）。
 *
 * 装配方负责把具体的审计实现（如 `web-console` 的 `AuditLogService::record`）适配成本接口。
 *
 * 调用约定：
 * - 仅在命令真正进入 dispatcher 阶段后调用（`NotMatched` 的不会触发，避免把"非命令文本"塞进审计）
 * - sink 内部应当吞异常 / 不抛——回调链上抛异常会污染命令路径
 *
 * 与现有 `web-console` 审计路径的关系：
 * - Web 命令执行页（`/dashboard/exec`）会先打一条 `source=web type=command.exec` 表达"Web 用户
 *   触发了一次命令"——这是**操作链**视角的审计
 * - 本 sink 触发的审计 type 固定为 `command.dispatch`，表达"底层 dispatcher 实际派发了一次命令"
 *   ——这是**命令系统执行**视角的审计
 * - 两条 type 不同，不重复；审计页可分别用 `command.` 前缀过滤
 */
public fun interface CommandAuditSink {

    /**
     * 上报一条命令审计。
     *
     * @param source `"qq"`（来自 [CommandSourceKind.QQ]）/ `"console"`（来自 [CommandSourceKind.CONSOLE]）
     * @param type 固定为 `command.dispatch`
     * @param target 命令 payload，长 payload 由 sink 自行截断
     * @param ok 业务执行是否成功（true：Executed；false：Cooling / Failed）
     * @param message 人类可读细节；如失败原因 / 冷却剩余时间 / 退出码等
     */
    public fun record(source: String, type: String, target: String, ok: Boolean, message: String)
}

/**
 * 命令源种类的语义枚举，由 `CommandRegistry` 实现根据传入的 `CommandSource` 类型推导。
 *
 * - [QQ]: 来自群消息 / 私聊（`MessageCommandSource`）
 * - [CONSOLE]: 来自控制台 stdin 或 Web 命令执行页（共享 `ConsoleCommandSource`）
 *
 * 注意 Web 命令执行页用的也是 [CONSOLE]，因为底层是同一个命令源类型；区分 Web 和真控制台
 * 的"操作来源"信息由 Web 路由层自己埋的 `source=web type=command.exec` 表达，本 sink 不重复。
 */
public enum class CommandSourceKind {
    QQ, CONSOLE
}
