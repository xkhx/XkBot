import type { Key, ReactNode } from "react";
import { Tab as AriaTab, TabList, TabPanel, Tabs as AriaTabs } from "react-aria-components";
import { cx } from "./cx";
import { Icon, type IconName } from "./icons";
import s from "./Tabs.module.css";

export interface TabItem<K extends string = string> {
  id: K;
  label: ReactNode;
  icon?: IconName;
  /** 计数徽标 */
  count?: number;
  /**
   * 设置后该标签是一个链接（路由标签页）。需要在应用根部放 React Aria 的 RouterProvider，
   * 才会走客户端路由而不是整页跳转（console 已在 AppProviders 里接好）。
   */
  href?: string;
  disabled?: boolean;
  /** 面板内容；路由标签页通常不传，内容由路由渲染 */
  content?: ReactNode;
}

export interface TabsProps<K extends string = string> {
  items: TabItem<K>[];
  selected: K;
  onChange?: (id: K) => void;
  "aria-label": string;
  className?: string;
}

/**
 * 标签页（React Aria Tabs：方向键切换、Home/End）。
 * - 普通用法：每项带 content，受控 selected / onChange
 * - 路由用法：每项带 href，selected 由当前路由决定，不传 content
 */
export function Tabs<K extends string = string>({ items, selected, onChange, className, ...aria }: TabsProps<K>) {
  const hasPanels = items.some((i) => i.content !== undefined);
  return (
    <AriaTabs selectedKey={selected} onSelectionChange={(k: Key) => onChange?.(String(k) as K)} className={className}>
      <TabList aria-label={aria["aria-label"]} className={s.tabs}>
        {items.map((t) => (
          <AriaTab key={t.id} id={t.id} href={t.href} isDisabled={t.disabled} className={s.tab}>
            {t.icon && <Icon name={t.icon} />}
            {t.label}
            {t.count != null && <span className={s.n}>{t.count}</span>}
          </AriaTab>
        ))}
      </TabList>
      {hasPanels
        ? items.map((t) => (
            <TabPanel key={t.id} id={t.id} className={s.panel}>
              {t.content}
            </TabPanel>
          ))
        : <TabPanel id={selected} className={cx(s.panel, s.hiddenPanel)}>{null}</TabPanel>}
    </AriaTabs>
  );
}
