import { useState } from "react";
import { Button as AriaButton } from "react-aria-components";
import { Button, Card, Dialog, Drawer, Field, Input, KV, Menu, MenuItem, MenuSeparator, buttonClass, confirm, toast } from "@xkbot/ui";
import { shell } from "@/shell/shellStore";
import s from "./Design.module.css";

export function OverlaysCard() {
  const [drawer, setDrawer] = useState(false);
  const [dialog, setDialog] = useState(false);
  return (
    <Card title="对话框 · 抽屉 · 通知 · 菜单" icon="layers" sub="所有浮层：焦点进入并困在浮层内，Esc 关闭后焦点回到触发按钮">
      <div className={s.demo}>
        <div className={s.demoRow}>
          <Button icon="alert" onPress={() => void confirm({ title: "重置冷却桶", body: <>将清空规则 <code>gacha.draw</code> 下的 2 个活跃桶。</>, okText: "重置" }).then((v) => v && toast("已重置 2 个冷却桶", "rule=gacha.draw", "ok"))}>确认对话框</Button>
          <Button variant="danger" icon="trash" onPress={() => void confirm({ title: "卸载插件「词库问答」", body: "卸载会注销它的命令、监听器与页面。", danger: true, okText: "卸载", typeToConfirm: "wordbank" }).then((v) => v && toast("卸载被拒绝", "群管助手 硬依赖 wordbank", "danger"))}>输入名称确认</Button>
          <Button onPress={() => setDialog(true)}>普通对话框</Button>
          <Button icon="sidebar" onPress={() => setDrawer(true)}>检查抽屉</Button>
          <Button icon="search" onPress={shell.openPalette}>命令面板</Button>
        </div>
        <div className={s.demoRow}>
          <Button size="sm" onPress={() => toast("插件已重载", "signin v2.3.1 · 412 ms", "ok")}>成功通知</Button>
          <Button size="sm" onPress={() => toast("已切换为紧凑密度", "表格行高与卡片内边距随之变化", "info")}>信息</Button>
          <Button size="sm" onPress={() => toast("命令冷却中", "剩余 41 秒", "warn")}>警告</Button>
          <Button size="sm" onPress={() => toast("权限不足", "当前账号没有执行该操作的权限", "danger")}>错误</Button>
          <Menu aria-label="示例菜单" trigger={<AriaButton className={buttonClass({ size: "sm" })}>菜单 ▾</AriaButton>} header={<span className="faint" style={{ fontSize: 12 }}>signin · 2.3.1</span>}>
            <MenuItem icon="refresh" onAction={() => toast("已重载", undefined, "ok")}>重载</MenuItem>
            <MenuItem icon="sliders" shortcut="C">配置</MenuItem>
            <MenuItem icon="external" isDisabled>打开插件页（未注册）</MenuItem>
            <MenuSeparator />
            <MenuItem icon="power" danger>卸载</MenuItem>
          </Menu>
        </div>
      </div>
      <Dialog isOpen={dialog} onClose={() => setDialog(false)} title="发送测试消息" foot={<><Button variant="ghost" onPress={() => setDialog(false)}>取消</Button><Button variant="primary" icon="send" onPress={() => { setDialog(false); toast("已发送", "群 700100001", "ok"); }}>发送</Button></>}>
        <div style={{ marginTop: 14 }}><Field label="内容" help="纯文本，最多 4500 字"><Input defaultValue="这是一条测试消息" autoFocus /></Field></div>
      </Dialog>
      <Drawer isOpen={drawer} onClose={() => setDrawer(false)} title="每日签到" sub="signin · 2.3.1 · 已启用" foot={<><Button variant="ghost" onPress={() => setDrawer(false)}>关闭</Button><Button variant="primary" icon="refresh">重载</Button></>}>
        <KV items={[{ k: "作者", v: "xingkong" }, { k: "命令", v: "签到 · 积分 · 排行" }, { k: "资源作用域", v: "命令 3 · 监听器 2 · 任务 1 · 服务 1 · Web 6" }, { k: "软依赖", v: "wordbank" }]} />
      </Drawer>
    </Card>
  );
}
