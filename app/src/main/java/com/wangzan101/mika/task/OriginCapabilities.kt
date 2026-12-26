package com.wangzan101.mika.task

import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunProvenance

/**
 * 任务来源 → 能拿到哪些能力,只在这一处定义。[RunToolStage] 装工具时查这张表,
 * 再叠加和来源无关的本次条件(条件检查、只读、功能开关、用户原话)。
 * 机主自己的任务([RunProvenance.ownerTask]:手机上、定时计划起的)能力和手机上一样,
 * 只有看/操作 Mika 自己的界面留给手机上的任务;子任务等照旧收着。
 *
 * | 来源     | 不管自主照问 | 子代理 | 自身端口 | 设备文件 | 建定时 | 管定时 | 只读日历 |
 * |----------|------------|-------|---------|---------|-------|-------|---------|
 * | Ui       |            | ✓     | ✓       | ✓       | ✓     | ✓     | ✓       |
 * | Trigger  |            | ✓     |         | ✓       |       |       | ✓       |
 * | 其他     |            |       |         |         |       |       |         |
 */
data class OriginCapabilities(
    /** 不管「自主模式」开没开,付款、打电话、卸载清空照样先问。 */
    val alwaysAsk: Boolean = false,
    /** spawn_agent 子代理。 */
    val childAgents: Boolean = false,
    /** 看/操作 Mika 自己的界面。 */
    val selfPort: Boolean = false,
    /** 读设备文件、从设备文件和授权文件夹导入工作区(相册导入不看来源)。 */
    val deviceImports: Boolean = false,
    /** 建定时计划。 */
    val schedule: Boolean = false,
    /** 列出、暂停、删除定时计划。 */
    val scheduleAdmin: Boolean = false,
    /**
     * 只读日历(calendar_read):只给机主自己的任务。子任务、隐私对话一律不给,
     * 提醒到点也不弹权限框——没授权时工具如实报 permission_missing,由用户自己去权限页或「今天」卡片上开。
     */
    val calendar: Boolean = false,
) {
    companion object {
        fun of(run: RunProvenance): OriginCapabilities = when {
            run.ownerTask -> OriginCapabilities(childAgents = true, selfPort = run.origin == RunOrigin.Ui, deviceImports = true,
                schedule = run.origin != RunOrigin.Trigger, scheduleAdmin = run.origin != RunOrigin.Trigger,
                calendar = true)
            else -> OriginCapabilities()
        }
    }
}
