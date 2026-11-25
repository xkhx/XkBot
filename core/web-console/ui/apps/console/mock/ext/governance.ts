/** Mock 扩展：插件、权限、冷却、配置、账号与安全（见 ./types.ts） */
import { db, type MockAccount } from "../data";
import type { Role } from "../../src/api/types";
import type { MockExt } from "./types";

const RANK: Record<Role, number> = { user: 0, admin: 1, superadmin: 2 };
/** 与后端 AccountRoutes.canCreateRole 一致：严格低于自己；superadmin 可赋予 superadmin */
const canAssign = (me: Role, r: Role) => RANK[me] > RANK[r] || (me === "superadmin" && r === "superadmin");
const isRole = (r: unknown): r is Role => r === "user" || r === "admin" || r === "superadmin";

/** id 未知的加载失败（描述文件解析失败），只出现在 /api/plugins/failures */
const ORPHAN_FAILURE = { id: null, file: "legacy-tools-0.1.jar", reason: "缺少 xkbot-plugin.json，无法识别插件 id", at: Date.now() - 3 * 3600e3 };

/** 声明了 @Config 配置的示例插件（groupguard 无配置） */
const WITH_CONFIG = new Set(["signin", "wordbank", "echo", "gacha"]);

export const governanceExt: MockExt = ({ req, me, write, body: b, seg, json, needAdmin, audit }) => {
  /* 权限：用户概要（主组）。模拟 LuckPerms parents-by-weight：无条件直接父组中权重最高者，没有父组时为 default。
     qq 以 4 结尾时返回 null，用来演示前端的本地推算回退。 */
  if (seg[0] === "permissions" && seg[1] === "users" && seg.length === 3 && !write) {
    const qq = Number(seg[2]);
    if (!Number.isFinite(qq)) return json({ error: "qq 必须是数字" }, 400);
    if (String(qq).endsWith("4")) return json({ qq, primaryGroup: null });
    const weight = new Map(db.lpGroups.map((g) => [g.name, g.weight]));
    const direct = (db.lpUserParents[qq] ?? []).filter((r) => r.value && Object.keys(r.contexts).length === 0).map((r) => r.groupName);
    const primary = direct.length ? [...direct].sort((x, y) => (weight.get(y) ?? 0) - (weight.get(x) ?? 0))[0] : "default";
    return json({ qq, primaryGroup: primary });
  }
  /* 冷却：带规则元信息，字段与后端 CooldownRuleDto 一致 */
  if (req.path === "/api/cooldowns" && !write) {
    const t = Date.now();
    return json(db.cooldownRules.map((r) => ({
      name: r.name,
      activeEntries: (db.buckets[r.name] ?? []).filter((x) => x.expireAt > t).map((x) => ({ keyEncoded: x.key, remainMillis: x.expireAt - t })),
      scope: r.scope, strategy: r.strategy, window: r.window, windowMs: (db.buckets[r.name]?.[0]?.windowMs) ?? 0,
      capacity: r.capacity, persistent: r.persistent, plugin: r.plugin,
    })));
  }

  /* 插件列表：已加载且声明了 @Config 的插件 hasConfig = true（与后端 configBindings 非空一致） */
  if (req.path === "/api/plugins" && !write) {
    return json(db.plugins.map((p) => ({ ...p, hasConfig: p.state === "enabled" && WITH_CONFIG.has(p.id) })));
  }

  /* 插件：加载失败列表附带一条 id 未知的 JAR */
  if (req.path === "/api/plugins/failures" && !write) return json([...db.failures, ORPHAN_FAILURE]);

  /* 账号：创建 / 改角色按后端规则校验（内建 mock 不允许 superadmin 创建 superadmin，也不检查新角色） */
  if (seg[0] === "accounts" && write) {
    const deny = needAdmin(); if (deny) return deny;
    const pub = (a: MockAccount) => ({ id: a.id, username: a.username, role: a.role, createdAt: a.createdAt, lastLoginAt: a.lastLoginAt });
    if (seg.length === 1 && req.method === "POST") {
      const role = b.role ?? "user";
      const username = String(b.username ?? ""), password = String(b.password ?? "");
      if (!isRole(role)) return json({ ok: false, message: `角色非法：${String(role)}`, account: null });
      if (!canAssign(me.role, role)) {
        audit("account.create", `operator=${me.username} target=${username} role=${role}`, false, "越级创建");
        return json({ ok: false, message: `无权创建 ${role} 角色账号；当前权限 ${me.role} 只能创建权限更低的角色`, account: null }, 403);
      }
      if (!/^[a-zA-Z0-9_-]{3,30}$/.test(username)) return json({ ok: false, message: "用户名需为 3–30 位字母、数字、_ 或 -", account: null });
      if (password.length < 10) return json({ ok: false, message: "密码长度至少 10 位", account: null });
      if (db.accounts.some((a) => a.username === username)) return json({ ok: false, message: "用户名已存在", account: null });
      const a: MockAccount = { id: db.accountSeq++, username, role, createdAt: Date.now(), lastLoginAt: null, password };
      db.accounts.push(a);
      audit("account.create", `operator=${me.username} target=${username} role=${role}`, true, "已创建");
      return json({ ok: true, message: "账号已创建", account: pub(a) });
    }
    if (seg[2] === "role") {
      const target = db.accounts.find((a) => a.id === Number(seg[1]));
      if (!target) return json({ ok: false, message: "账号不存在" });
      if (RANK[target.role] >= RANK[me.role]) return json({ ok: false, message: `无权修改该账号的角色：${me.role} 不能操作 ${target.role}` }, 403);
      if (!isRole(b.role)) return json({ ok: false, message: "角色非法" });
      if (!canAssign(me.role, b.role)) return json({ ok: false, message: `无权设置 ${b.role} 角色：${me.role} 只能赋予权限更低的角色` }, 403);
      const from = target.role;
      target.role = b.role;
      audit("account.role", `operator=${me.username} target=${target.username} from=${from} to=${b.role}`, true, "角色已更新");
      return json({ ok: true, message: "角色已更新" });
    }
  }
  return null;
};
