import { useState } from "react";
import {
  Badge, Button, Callout, Card, Checkbox, Chip, Combobox, Field, Grid, IconButton, Input, Search, Segmented, Select, Switch, Tabs, Textarea, Tooltip,
} from "@xkbot/ui";
import s from "./Design.module.css";

const PLUGIN_OPTS = [
  { value: "signin", label: "每日签到", description: "signin · 2.3.1" },
  { value: "wordbank", label: "词库问答", description: "wordbank · 1.8.0" },
  { value: "groupguard", label: "群管助手", description: "groupguard · 0.9.4" },
  { value: "echo", label: "Echo 示例", description: "echo · 1.0.0" },
];

export function ButtonsCard() {
  const [loading, setLoading] = useState(false);
  return (
    <Card title="按钮 · 徽标 · 标签" icon="zap">
      <div className={s.demo}>
        <div className={s.demoLabel}>Button</div>
        <div className={s.demoRow}>
          <Button variant="primary" icon="refresh">主操作</Button>
          <Button>次要</Button>
          <Button variant="ghost">幽灵</Button>
          <Button variant="danger" icon="trash">危险</Button>
          <Button variant="danger-solid">确认删除</Button>
          <Button isDisabled>禁用</Button>
          <Button loading={loading} onPress={() => { setLoading(true); setTimeout(() => setLoading(false), 1500); }}>{loading ? "处理中…" : "点我加载"}</Button>
        </div>
        <div className={s.demoRow}>
          <Button size="sm" icon="plus">小号</Button>
          <Button size="sm" variant="primary">小号主操作</Button>
          <Tooltip content="重载插件"><IconButton icon="refresh" label="重载插件" variant="default" /></Tooltip>
          <IconButton icon="more" label="更多操作" />
          <IconButton icon="x" label="关闭" size="sm" />
        </div>
        <div className={s.demoLabel}>Badge</div>
        <div className={s.demoRow}>
          <Badge tone="ok" icon="check">在线</Badge>
          <Badge tone="warn" icon="alert">断开</Badge>
          <Badge tone="danger" icon="x">失败</Badge>
          <Badge tone="info">信息</Badge>
          <Badge tone="plugin" icon="plugin">插件</Badge>
          <Badge tone="accent">选中</Badge>
          <Badge outline>outline</Badge>
          <Badge mono>rev 42</Badge>
        </div>
        <div className={s.demoLabel}>Chip</div>
        <ChipDemo />
      </div>
    </Card>
  );
}

function ChipDemo() {
  const [on, setOn] = useState<Set<string>>(new Set(["INFO", "WARN", "ERROR"]));
  const counts: Record<string, number> = { DEBUG: 214, INFO: 1288, WARN: 37, ERROR: 4 };
  return (
    <div className={s.demoRow}>
      {Object.keys(counts).map((lv) => (
        <Chip key={lv} selected={on.has(lv)} count={counts[lv]} onClick={() => setOn((x) => { const n = new Set(x); if (n.has(lv)) n.delete(lv); else n.add(lv); return n; })}>{lv}</Chip>
      ))}
    </div>
  );
}

export function FormsCard() {
  const [q, setQ] = useState("");
  const [sel, setSel] = useState<string>("4");
  const [combo, setCombo] = useState<string | null>("signin");
  const [sw, setSw] = useState(true);
  const [cb, setCb] = useState(false);
  const [seg, setSeg] = useState<"comfortable" | "compact">("comfortable");
  const [qq, setQq] = useState("10001");
  return (
    <Card title="输入 · 选择 · 开关" icon="sliders">
      <div className={s.demo}>
        <Search value={q} onChange={setQ} placeholder="搜索插件、命令、群号" />
        <Grid cols={2}>
          <Field label="QQ 号" help="只接受数字" error={/^\d*$/.test(qq) ? null : "必须是数字"}>
            <Input mono value={qq} onChange={(e) => setQq(e.target.value)} inputMode="numeric" />
          </Field>
          <Select label="每日重置时刻" value={sel} onChange={setSel} options={[{ value: "0", label: "0 点" }, { value: "4", label: "4 点" }, { value: "6", label: "6 点" }]} help="按服务器时区" />
          <Combobox label="插件" value={combo} onChange={setCombo} options={PLUGIN_OPTS} placeholder="输入过滤" />
          <Field label="回复模板"><Textarea defaultValue="签到成功！今日 +{points} 分，已连签 {streak} 天。" rows={2} /></Field>
        </Grid>
        <div className={s.demoRow}>
          <Switch checked={sw} onChange={setSw}>启用自动回复</Switch>
          <Checkbox checked={cb} onChange={setCb}>同时清空持久化</Checkbox>
          <Segmented aria-label="密度" value={seg} onChange={setSeg} options={[{ value: "comfortable", label: "舒适" }, { value: "compact", label: "紧凑" }]} />
        </div>
      </div>
    </Card>
  );
}

export function FeedbackCard() {
  const [tab, setTab] = useState("a");
  return (
    <Card title="提示条 · 标签页" icon="info">
      <div className={s.demo}>
        <Callout tone="warn" title="危险操作">需要二次确认，影响面大的需输入名称确认，并写入审计。</Callout>
        <Callout tone="info" title="提示">命令以控制台身份执行，拥有全部权限。</Callout>
        <Callout tone="danger" title="加载失败" actions={<Button size="sm">重试</Button>}>pools.conf 第 23 行缺少 rarity 字段。</Callout>
        <Callout tone="plugin" title="插件提供">此卡片由插件「每日签到」注册。</Callout>
        <Tabs aria-label="示例标签页" selected={tab} onChange={setTab} items={[
          { id: "a", label: "账号", icon: "users", content: <div className="muted" style={{ fontSize: 13 }}>标签页内容 A：方向键切换，Home / End 跳到首尾。</div> },
          { id: "b", label: "我的会话", icon: "eye", count: 3, content: <div className="muted" style={{ fontSize: 13 }}>标签页内容 B。</div> },
          { id: "c", label: "禁用", disabled: true, content: null },
        ]} />
      </div>
    </Card>
  );
}
