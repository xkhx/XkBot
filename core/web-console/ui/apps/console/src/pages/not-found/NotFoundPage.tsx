import { Link } from "@tanstack/react-router";
import { Empty, buttonClass } from "@xkbot/ui";

export function NotFoundPage() {
  return (
    <Empty
      framed
      icon="search"
      title="页面不存在"
      description="地址可能拼错了，或该页面已被移除。"
      action={<Link to="/overview" className={buttonClass()}>回到总览</Link>}
    />
  );
}
