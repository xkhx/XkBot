import { compact, str, type RawSearch } from "@/lib/search";

export interface TerminalSearch {
  /** 预填（不自动执行）的命令，例如命令面板带过来的 /plugin list */
  cmd?: string;
}

export function validateSearch(s: RawSearch): TerminalSearch {
  return compact({ cmd: str(s.cmd) });
}
