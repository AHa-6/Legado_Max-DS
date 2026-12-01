package io.legado.app.ui.config

/**
 * 设置 → 通用。
 *
 * 与 [InterfaceConfigFragment] 同一套做法：[OtherConfigFragment] 的同一份 XML，
 * 只把 [OtherConfigFragment.section] 指到 [OtherConfigSection.GENERAL]，
 * 运行时摘掉「主界面入口」与「增强功能」两个分类，留下语言项与其它设置。
 */
class GeneralConfigFragment : OtherConfigFragment() {

    internal override val section get() = OtherConfigSection.GENERAL
}