/**
 * 常用写操作的 mutationOptions（含失效与通知约定，见 queryClient.ts 的 MutationMeta）。
 * 页面专属的写操作在页面目录里用同样的写法自行定义：
 *
 *   const m = useMutation({ mutationFn: api.cooldowns.resetAll, meta: { invalidates: [qk.cooldowns.all], success: "已清空全部冷却" } });
 */
import { mutationOptions } from "@tanstack/react-query";
import { api } from "./endpoints";
import { qk } from "./queries";

export const m = {
  pluginReload: () => mutationOptions({
    mutationFn: (id: string) => api.plugins.reload(id),
    meta: { invalidates: [qk.plugins.all, qk.overview.all, qk.ui.all], success: "插件已重载", errorTitle: "重载失败" },
  }),
  pluginLoad: () => mutationOptions({
    mutationFn: (id: string) => api.plugins.load(id),
    meta: { invalidates: [qk.plugins.all, qk.overview.all, qk.ui.all], success: "插件已加载", errorTitle: "加载失败" },
  }),
  pluginUnload: () => mutationOptions({
    mutationFn: (id: string) => api.plugins.unload(id),
    meta: { invalidates: [qk.plugins.all, qk.overview.all, qk.ui.all], success: "插件已卸载", errorTitle: "卸载失败" },
  }),
  botReconnect: () => mutationOptions({
    mutationFn: (sessionLabel: string) => api.bots.reconnect(sessionLabel),
    meta: { invalidates: [qk.bots.all, qk.bots.profiles, qk.status.all, qk.overview.all], success: "已发起重连", errorTitle: "重连失败" },
  }),
  botProfileCreate: () => mutationOptions({ mutationFn: api.bots.createProfile, meta: { invalidates: [qk.bots.profiles, qk.bots.all], success: "连接配置已创建", errorTitle: "创建失败" } }),
  botProfileUpdate: () => mutationOptions({ mutationFn: ({ id, body }: { id: string; body: Parameters<typeof api.bots.updateProfile>[1] }) => api.bots.updateProfile(id, body), meta: { invalidates: [qk.bots.profiles, qk.bots.all], success: "连接配置已更新", errorTitle: "保存失败" } }),
  botProfileDelete: () => mutationOptions({ mutationFn: api.bots.deleteProfile, meta: { invalidates: [qk.bots.profiles, qk.bots.all], success: "连接配置已删除", errorTitle: "删除失败" } }),
  changePassword: () => mutationOptions({
    mutationFn: api.auth.changePassword,
    meta: { invalidates: [qk.auth.sessions], success: () => ({ title: "密码已修改", desc: "其他设备上的会话已被吊销" }), errorTitle: "修改失败" },
  }),
};
