package io.legado.app.ui.config

/**
 * 设置 → 界面布局。
 *
 * 不另写一份 preference XML：「主界面入口」与「增强功能」本来就在
 * [R.xml.pref_config_other] 里，这里只把 [OtherConfigFragment.section] 指到
 * [OtherConfigSection.INTERFACE]，由基类在运行时摘掉语言项与「其它设置」分类。
 *
 * 这样上游往 pref_config_other.xml 加项时，两页同时生效，不会出现「通用页有、
 * 界面布局页漏」的漂移。
 */
class InterfaceConfigFragment : OtherConfigFragment() {

    internal override val section get() = OtherConfigSection.INTERFACE
}
