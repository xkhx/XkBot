import { Button, Icon } from "@xkbot/ui";
import s from "./tier2.module.css";

export interface PluginErrorCardProps {
  pluginId: string;
  version: string;
  title?: string;
  message: string;
  onRetry?: () => void;
  onViewLogs?: () => void;
}

/** 插件页面挂载失败 / 超时：外壳与其他页面不受影响（DESIGN §3.9 错误边界） */
export function PluginErrorCard({ pluginId, version, title = "插件页面渲染失败", message, onRetry, onViewLogs }: PluginErrorCardProps) {
  return (
    <div className={s.errorCard} role="alert">
      <span className={s.errorIc}><Icon name="alert" size="lg" /></span>
      <div className={s.errorBody}>
        <b>{title}</b>
        <span className={s.errorMeta}>{pluginId} v{version}</span>
        <div className={s.errorMsg}>{message}</div>
        <div className={s.errorHint}>控制台其他部分不受影响。</div>
      </div>
      <div className={s.errorActions}>
        {onViewLogs && <Button size="sm" icon="logs" onPress={onViewLogs}>查看插件日志</Button>}
        {onRetry && <Button size="sm" variant="primary" icon="refresh" onPress={onRetry}>重试</Button>}
      </div>
    </div>
  );
}
