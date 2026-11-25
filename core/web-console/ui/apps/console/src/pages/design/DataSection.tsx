import { useMemo, useState } from "react";
import {
  BarChart, Badge, Button, Card, Drawer, Empty, Grid, HBar, KV, LogLine, LogView, Progress, Segmented, Skeleton, Sparkline, Stat, Table, Timeline, format, type Column,
} from "@xkbot/ui";

interface Row { id: number; name: string; qq: number; streak: number; points: number; last: number }
const NAMES = ["夜航星", "阿柚", "Mio", "一只咸鱼", "北极星", "Kai", "小满", "落雪", "Akira", "月下独酌", "柠檬茶", "Rin", "白桃乌龙", "无名氏", "雨宫"];

function makeRows(n: number): Row[] {
  const t = Date.now();
  return Array.from({ length: n }, (_, i) => ({ id: i + 1, name: `${NAMES[i % NAMES.length]}${i >= NAMES.length ? ` #${Math.floor(i / NAMES.length)}` : ""}`, qq: 10001 + i * 37, streak: Math.max(1, 46 - (i % 46)), points: 2400 - ((i * 131) % 2300), last: t - ((i * 7919) % 600) * 60e3 }));
}

export function StatsCard() {
  const hist = [262, 275, 248, 290, 301, 288, 279, 295, 310, 284, 298, 305, 288, 312];
  return (
    <>
      <Grid cols={4}>
        <Stat icon="bot" label="Bot 连接" value="1" unit="/ 2 在线" tone="warn" foot={<><Badge tone="warn" icon="alert">1 个断开</Badge></>} />
        <Stat icon="message" label="今日消息" value={format.number(12840)} unit="收" foot={<>发 3,962 · 失败 7</>} />
        <Stat icon="plugin" label="插件" value="4" unit="/ 5 启用" foot={<Sparkline values={hist} width={120} aria-label="近 14 天" />} />
        <Stat icon="lock" label="24 小时安全事件" value="7" loading />
      </Grid>
      <Grid cols={2} style={{ marginTop: "var(--gap)" }}>
        <Card title="柱图 · 横条 · 进度" icon="chart">
          <BarChart aria-label="近 14 天签到人数" data={hist.map((v, i) => ({ label: `${i + 1} 日`, value: v }))} />
          <div style={{ marginTop: 14 }}>
            <HBar label="签到" value={9120} max={9120} />
            <HBar label="抽卡" value={4210} max={9120} />
            <HBar label="help" value={1904} max={9120} />
          </div>
          <div style={{ display: "grid", gap: 10, marginTop: 12 }}>
            <Progress value={0.4} label="JVM 堆" />
            <Progress value={0.92} tone="danger" label="群成员容量" />
          </div>
        </Card>
        <Card title="键值 · 时间线 · 骨架" icon="list" flush>
          <div style={{ padding: "0 var(--pad-card)" }}>
            <KV items={[{ k: "JDK", v: "Eclipse Temurin 21.0.5" }, { k: "数据库", v: "H2 2.3（file）· 连接池 2 / 10" }, { k: "监听", v: <code>127.0.0.1:8090</code> }]} />
          </div>
          <Timeline items={[
            { key: 1, tone: "ok", title: <><code>plugin.reload</code> · 已重载插件 signin v2.3.1</>, sub: "xingkong · plugin=signin", time: "8 秒前" },
            { key: 2, tone: "danger", title: <><code>auth.fail</code> · Token 鉴权失败</>, sub: "203.0.113.77", time: "2 分钟前" },
          ]} />
          <div style={{ padding: "4px var(--pad-card) 12px", display: "flex", gap: 10 }}><Skeleton width={140} /><Skeleton width={80} /></div>
        </Card>
      </Grid>
    </>
  );
}

export function TableCard() {
  const [size, setSize] = useState<"8" | "400">("8");
  const rows = useMemo(() => makeRows(Number(size)), [size]);
  const [open, setOpen] = useState<Row | null>(null);
  const cols: Column<Row>[] = [
    { key: "id", header: "#", sortValue: (r) => r.id, width: 56, mono: true },
    { key: "name", header: "昵称", sortValue: (r) => r.name, cell: (r) => <span style={{ fontWeight: 500 }}>{r.name}</span> },
    { key: "qq", header: "QQ", mono: true, hideOnMobile: true, cell: (r) => r.qq },
    { key: "streak", header: "连签", sortValue: (r) => r.streak, align: "right", cell: (r) => `${r.streak} 天` },
    { key: "points", header: "积分", sortValue: (r) => r.points, align: "right", cell: (r) => format.number(r.points) },
    { key: "last", header: "最近", sortValue: (r) => r.last, nowrap: true, hideOnMobile: true, cell: (r) => <span className="faint">{format.relative(r.last)}</span> },
  ];
  return (
    <Card title="表格" icon="rows" sub="表头可排序（升序 → 降序 → 取消）；行点击打开检查抽屉；行内动作不触发行点击；> 150 行自动虚拟化" flush
      actions={<Segmented aria-label="数据量" value={size} onChange={setSize} options={[{ value: "8", label: "8 行" }, { value: "400", label: "400 行（虚拟化）" }]} />}>
      <Table aria-label="积分排行示例" rows={rows} columns={cols} rowKey={(r) => r.id} defaultSort={{ key: "points", dir: "desc" }} onRowPress={setOpen} selectedKey={open?.id}
        rowActions={() => <Button size="sm" variant="ghost">清零</Button>} maxHeight={420} />
      <Drawer isOpen={!!open} onClose={() => setOpen(null)} title={open?.name ?? ""} sub={open ? `QQ ${open.qq}` : ""} foot={<><Button variant="ghost" onPress={() => setOpen(null)}>关闭</Button><Button variant="danger">清零积分</Button></>}>
        {open && <KV items={[{ k: "连签", v: `${open.streak} 天` }, { k: "积分", v: format.number(open.points) }, { k: "最近签到", v: format.datetime(open.last) }]} />}
      </Drawer>
    </Card>
  );
}

export function LogsCard() {
  return (
    <Grid cols="main">
      <Card title="日志行" icon="logs" flush>
        <LogView maxHeight={220}>
          <LogLine time="17:32:08.118" level="INFO" logger="Command" message="用户 10013 在群 700100001 执行 /签到（6 ms）" />
          <LogLine time="17:32:09.402" level="DEBUG" logger="OneBot" message="← heartbeat interval=5000 status.online=true" />
          <LogLine time="17:32:11.010" level="WARN" logger="OneBot" message="正向连接 forward:ws://10.0.0.12:3001 断开：Connection refused，30 秒后重试" />
          <LogLine time="17:32:12.733" level="ERROR" logger="OneBot" message="发送群消息失败：retcode=1200，群 700100006 消息被风控拦截" fresh />
          <LogLine time="17:32:13.001" level="INFO" logger="Plugin.signin" message="用户 10021 签到成功，连签 12 天，+18 分" onPress={() => {}} />
        </LogView>
      </Card>
      <Card title="空状态">
        <Empty icon="check" title="一切正常" description="没有需要处理的问题。" />
      </Card>
    </Grid>
  );
}
