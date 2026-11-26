import { Badge, Callout, Drawer, Stack, Table, type Column, type Tone } from "@xkbot/ui";
import type { OverviewCheck } from "@/api/types";
import type { Attention } from "./attention";

/** 检查规则抽屉：11 条规则、阈值（后端常量）、当前值、是否触发。只读 */
export function ChecksDrawer({ isOpen, onClose, checks, attention }: { isOpen: boolean; onClose: () => void; checks: OverviewCheck[]; attention: Attention[] }) {
  const sevOf = (c: OverviewCheck): Tone => {
    const a = attention.find((x) => x.rule === c.id);
    return a?.severity === "danger" ? "danger" : a?.severity === "info" ? "info" : "warn";
  };
  const columns: Column<OverviewCheck>[] = [
    { key: "rule", header: "检查项", nowrap: true, cell: (c) => <span style={{ fontWeight: 500 }}>{c.rule}</span> },
    { key: "threshold", header: "触发条件", cell: (c) => <span className="muted">{c.threshold}</span> },
    { key: "value", header: "当前", cell: (c) => <span className="mono">{c.value}</span> },
    { key: "triggered", header: "状态", nowrap: true, cell: (c) => c.triggered ? <Badge tone={sevOf(c)} icon="alert">已触发</Badge> : <Badge tone="ok" icon="check">正常</Badge> },
  ];
  const n = checks.filter((c) => c.triggered).length;
  return (
    <Drawer isOpen={isOpen} onClose={onClose} title="总览检查规则" sub={`${checks.length} 条 · ${n} 条已触发`} wide>
      <Stack gap={14}>
        <Callout tone="info">
          规则和阈值是<b>后端内置的默认值</b>：<code>GET /api/overview</code> 计算后直接返回待处理项，前端不做判断。以后要调整阈值，只需在后端加配置项，前端不用改。
        </Callout>
        <Table aria-label="检查规则" rows={checks} columns={columns} rowKey={(c) => c.id} virtual={false} maxHeight={2000} />
      </Stack>
    </Drawer>
  );
}
