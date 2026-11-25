/**
 * Tier 0 插件配置自动表单（API-CONTRACT §7.5）。
 * 归属：治理页 agent 实现；配置页（/config/plugin/$pluginId）与插件自动页（/p/$id/_about）、schema 节点 config-form 共用。
 * Props 是共享契约，修改需同时照顾三处调用方。
 *
 * - 字段：text / textarea / number / switch / select / list（每行一项）/ json
 * - secret 字段不回显，留空提交 "******"（后端视为不修改）
 * - 字段级错误（本地解析 + 后端 errors）就地显示；保存需 admin，user 只读
 * - 有未保存修改时拦截站内跳转与关闭页面
 */
import { useCallback, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { useBlocker } from "@tanstack/react-router";
import { Callout, Empty, Skeleton, Stack, Tabs, confirm } from "@xkbot/ui";
import { q, isApiError } from "@/api";
import { ConfigFileForm } from "./ConfigFileForm";
import s from "./PluginConfigForm.module.css";

export interface PluginConfigFormProps {
  pluginId: string;
  /** 只显示指定配置文件；省略时显示全部 */
  file?: string;
  /** 紧凑模式：嵌入自动页或 schema 卡片时使用，不显示文件切换与页内标题 */
  compact?: boolean;
}

const LEAVE = { title: "放弃未保存的修改？", body: "配置表单里有尚未保存的修改，离开后会丢失。", okText: "放弃修改", danger: true, audit: false } as const;

export function PluginConfigForm({ pluginId, file, compact }: PluginConfigFormProps) {
  const query = useQuery(q.pluginConfig(pluginId));
  const [dirtyMap, setDirtyMap] = useState<Record<string, boolean>>({});
  const [picked, setPicked] = useState<string | null>(null);
  const anyDirty = Object.values(dirtyMap).some(Boolean);

  useBlocker({
    shouldBlockFn: async () => !(await confirm(LEAVE)),
    enableBeforeUnload: () => anyDirty,
    disabled: !anyDirty,
  });

  const dirtyHandlers = useDirtyHandlers(setDirtyMap);

  if (query.isPending) {
    return (
      <Stack gap={14} aria-busy>
        {[0, 1, 2].map((i) => <Skeleton key={i} width="100%" height={52} radius={8} />)}
      </Stack>
    );
  }
  if (query.isError) {
    const nf = isApiError(query.error) && query.error.kind === "not_found";
    return nf
      ? <Empty icon="settings" title="没有可编辑的配置" description="该插件未声明 @Config，或插件未加载。" />
      : <Callout tone="danger" icon="alert" title="配置加载失败">{query.error.message}</Callout>;
  }

  const files = file ? query.data.files.filter((f) => f.file === file) : query.data.files;
  if (files.length === 0) {
    return <Empty icon="settings" title={file ? `没有配置文件 ${file}` : "没有可编辑的配置"} description={file ? undefined : "该插件未声明 @Config 配置。"} />;
  }

  // 紧凑模式：不显示文件切换与标题，多文件依次排列
  if (compact) {
    return (
      <div className={s.files}>
        {files.map((f) => (
          <div key={f.file}>
            {files.length > 1 && <div className={s.fileLabel}>{f.file}</div>}
            <ConfigFileForm pluginId={pluginId} file={f} compact onDirtyChange={dirtyHandlers(f.file)} />
          </div>
        ))}
      </div>
    );
  }

  const current = files.find((f) => f.file === picked) ?? files[0];
  const switchTo = async (next: string) => {
    if (next === current.file) return;
    if (dirtyMap[current.file] && !(await confirm(LEAVE))) return;
    setPicked(next);
  };

  return (
    <div>
      {files.length > 1 && (
        <Tabs
          aria-label="配置文件"
          className={s.tabs}
          selected={current.file}
          onChange={(k) => void switchTo(k)}
          items={files.map((f) => ({ id: f.file, label: <span className="mono">{f.file}{dirtyMap[f.file] && <span className={s.dirtyDot} aria-label="未保存" />}</span>, icon: "code" as const }))}
        />
      )}
      <ConfigFileForm key={current.file} pluginId={pluginId} file={current} onDirtyChange={dirtyHandlers(current.file)} />
    </div>
  );
}

/** 每个文件一个稳定的 onDirtyChange 回调 */
function useDirtyHandlers(setDirtyMap: (fn: (m: Record<string, boolean>) => Record<string, boolean>) => void) {
  const [cache] = useState(() => new Map<string, (d: boolean) => void>());
  return useCallback((fileName: string) => {
    let fn = cache.get(fileName);
    if (!fn) {
      fn = (d: boolean) => setDirtyMap((m) => (!!m[fileName] === d ? m : { ...m, [fileName]: d }));
      cache.set(fileName, fn);
    }
    return fn;
  }, [cache, setDirtyMap]);
}
