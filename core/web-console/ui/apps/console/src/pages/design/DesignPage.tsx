/**
 * 设计规范页（= 组件文档，替代 Ladle）：颜色令牌、字号阶梯、全部组件示例、对话框与通知、快捷键、图标集。
 * 新增组件时在这里加示例。
 */
import { Badge, PageHeader, Segmented, Stack } from "@xkbot/ui";
import { DENSITY_LABEL, THEME_LABEL, type Density, type ThemeMode } from "@xkbot/tokens";
import { setPrefs, usePrefs } from "@/app/prefs";
import { ButtonsCard, FeedbackCard, FormsCard } from "./ControlsSection";
import { LogsCard, StatsCard, TableCard } from "./DataSection";
import { ColorsCard, IconsCard, KeysCard, TypeAndKeysCards } from "./FoundationSection";
import { OverlaysCard } from "./OverlaysSection";
import s from "./Design.module.css";

const TOC: Array<[string, string]> = [["tokens", "令牌"], ["controls", "控件"], ["data", "数据展示"], ["overlays", "浮层"], ["keys", "键盘"], ["icons", "图标"]];

export function DesignPage() {
  const { theme, density } = usePrefs();
  return (
    <>
      <PageHeader
        title="设计规范"
        description="「星图 Starmap」：冷调墨蓝中性色承载信息，唯一的暖色星光金只用于选中与主操作；状态色永远搭配图标或文字，不单靠颜色传达。"
        meta={<><Badge mono outline>@xkbot/ui</Badge><Badge mono outline>@xkbot/tokens</Badge></>}
        actions={<>
          <Segmented aria-label="主题" value={theme} onChange={(v: ThemeMode) => setPrefs({ theme: v })} options={(["dark", "light"] as const).map((v) => ({ value: v, label: THEME_LABEL[v], icon: v === "dark" ? "moon" : "sun" }))} />
          <Segmented aria-label="密度" value={density} onChange={(v: Density) => setPrefs({ density: v })} options={(["comfortable", "compact"] as const).map((v) => ({ value: v, label: DENSITY_LABEL[v] }))} />
        </>}
      />
      <nav className={s.toc} aria-label="本页目录">{TOC.map(([id, l]) => <a key={id} href={`#d-${id}`}>{l}</a>)}</nav>
      <Stack>
        <section id="d-tokens" className={s.section}><Stack><ColorsCard /><TypeAndKeysCards /></Stack></section>
        <section id="d-controls" className={s.section}><Stack><ButtonsCard /><FormsCard /><FeedbackCard /></Stack></section>
        <section id="d-data" className={s.section}><Stack><StatsCard /><TableCard /><LogsCard /></Stack></section>
        <section id="d-overlays" className={s.section}><OverlaysCard /></section>
        <section id="d-keys" className={s.section}><KeysCard /></section>
        <section id="d-icons" className={s.section}><IconsCard /></section>
      </Stack>
    </>
  );
}
