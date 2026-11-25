import type { ReactNode } from "react";
import { Card, Grid, Icon, KV, Kbd, iconNames } from "@xkbot/ui";
import { THEME_LABEL } from "@xkbot/tokens";
import { usePrefs } from "@/app/prefs";
import s from "./Design.module.css";

const SWATCHES: Array<[string, string]> = [
  ["--accent", "星光金 · 主操作 / 选中（唯一强调色）"], ["--ok", "成功 / 在线"], ["--warn", "警告 / 断开"], ["--danger", "危险 / 失败"],
  ["--info", "信息 / 链接"], ["--plugin", "插件归属标识"], ["--bg", "页面底"], ["--bg-sunken", "下沉面 / 侧栏 / 日志"],
  ["--surface-1", "卡片"], ["--surface-2", "浮层"], ["--surface-3", "控件底"], ["--border-strong", "强边框"],
  ["--text-1", "主文"], ["--text-2", "次要文字"], ["--text-3", "辅助文字（≥ 4.5:1）"],
];

const TYPE: Array<[string, ReactNode]> = [
  ["26 / 700", <span style={{ fontSize: 26, fontWeight: 700, lineHeight: 1.25 }}>页面标题 XkBot</span>],
  ["20 / 600", <span style={{ fontSize: 20, fontWeight: 600 }}>分区标题</span>],
  ["16 / 600", <span style={{ fontSize: 16, fontWeight: 600 }}>卡片标题 · 抽屉标题</span>],
  ["14 / 400", <span>正文：插件以 JAR 形式热加载，页面随插件生命周期出现与回收。</span>],
  ["13 / 400", <span style={{ fontSize: 13, color: "var(--text-2)" }}>表格、按钮、表单文字（紧凑密度下的正文）</span>],
  ["12 / 400", <span className="faint" style={{ fontSize: 12 }}>辅助说明 · 时间戳 · 3 分钟前</span>],
  ["Mono 12.5", <span className="mono" style={{ fontSize: 12.5 }}>signin.daily u:10001 · 3000100001 · 4.8 ms</span>],
];

export function ColorsCard() {
  const { theme } = usePrefs();
  return (
    <Card title="颜色令牌" icon="palette" sub={`当前：${THEME_LABEL[theme]}。右上角切换主题可对比两套取值；状态色永远搭配图标或文字`}>
      <div className={s.swatches}>
        {SWATCHES.map(([v, n]) => (
          <div className={s.swatch} key={v}>
            <div className={s.c} style={{ background: `var(${v})` }} />
            <div className={s.m}>{n}<code>{v}</code></div>
          </div>
        ))}
      </div>
    </Card>
  );
}

export function TypeAndKeysCards() {
  return (
    <Grid cols={2}>
      <Card title="字体与字号" icon="book" sub="系统中文栈 + 等宽栈，不加载网络字体；数字 tabular-nums">
        {TYPE.map(([a, b]) => <div className={s.typeRow} key={a}><span className="mono faint" style={{ fontSize: 12 }}>{a}</span><span style={{ minWidth: 0 }}>{b}</span></div>)}
      </Card>
      <Card title="形状 · 动效 · 密度" icon="layers">
        <KV items={[
          { k: "圆角", v: "6 控件 / 10 浮层 / 14 卡片" },
          { k: "层级", v: "1px 边框 + 表面明度；阴影只用于浮层" },
          { k: "动效", v: <><code>120 / 200 / 320 ms</code> · cubic-bezier(.2,.7,.2,1)；尊重减少动态效果</> },
          { k: "舒适", v: "控件 34 · 表格行 44 · 卡片内边距 18" },
          { k: "紧凑", v: "控件 28 · 表格行 34 · 卡片内边距 14 · 正文 13" },
          { k: "图标", v: `24 网格 · 1.6 描边 · 圆角端点，共 ${iconNames.length} 个` },
        ]} />
      </Card>
    </Grid>
  );
}

export function KeysCard() {
  return (
    <Card title="键盘" icon="terminal">
      <KV keyWidth="minmax(120px, 30%)" items={[
        { k: <span className={s.kbdRow}><Kbd>Ctrl</Kbd><Kbd>K</Kbd></span>, v: "命令面板：跳转页面 / 插件页；以 / 开头执行命令（管理员）" },
        { k: <span className={s.kbdRow}><Kbd>[</Kbd></span>, v: "收起 / 展开侧栏（图标轨道）" },
        { k: <span className={s.kbdRow}><Kbd>Esc</Kbd></span>, v: "关闭抽屉、对话框、面板、菜单" },
        { k: <span className={s.kbdRow}><Kbd>↑</Kbd><Kbd>↓</Kbd></span>, v: "命令面板 / 菜单 / 下拉选择；终端历史" },
        { k: <span className={s.kbdRow}><Kbd>←</Kbd><Kbd>→</Kbd></span>, v: "标签页、分段控件切换" },
        { k: <span className={s.kbdRow}><Kbd>Tab</Kbd></span>, v: "所有控件可达，焦点环为金色描边" },
      ]} />
    </Card>
  );
}

export function IconsCard() {
  return (
    <Card title="图标集" icon="star" sub={<>按名称取用：<code>{'<Icon name="bot" />'}</code>；插件 schema 的 icon 字段同名，未知名称显示 box</>}>
      <div className={s.icons}>
        {iconNames.map((n) => <div className={s.iconCell} key={n} title={n}><Icon name={n} />{n}</div>)}
      </div>
    </Card>
  );
}
