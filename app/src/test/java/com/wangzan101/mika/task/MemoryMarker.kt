package com.wangzan101.mika.task

/** 内存里的静音记录,单测里代替 SharedPreferences 的 [PrefsMarker]。 */
internal class MemoryMarker : MarkerStore {
    var saved: Map<String, String?>? = null
    override fun load() = saved
    override fun save(values: Map<String, String?>) { saved = values }
    override fun clear() { saved = null }
}
