import { Badge, Icon } from "@xkbot/ui";
import type { PluginStatus } from "./status";

export function StatusBadge({ st }: { st: PluginStatus }) {
  if (st.spin) return <Badge tone={st.tone}><Icon name={st.icon} spin />{st.label}</Badge>;
  return <Badge tone={st.tone} icon={st.icon}>{st.label}</Badge>;
}
