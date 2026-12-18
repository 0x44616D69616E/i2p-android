package org.veil.router.ui

import org.veil.router.config.ConfigStore
import org.veil.router.config.RouterConfig

/** Draft of the advanced configuration, validated as a whole before it is saved. */
class AdvancedEditor(private val store: ConfigStore) {
    val draft = HashMap<String, String>()
    var error: String? = null
    var saved = false

    init {
        reload()
    }

    fun reload() {
        draft.clear()
        draft.putAll(store.custom().values)
        error = null
    }

    val groups: List<String> get() = RouterConfig.FIELDS.map { it.group }.distinct()

    fun set(key: String, value: String) {
        draft[key] = value
        error = null
        saved = false
    }

    val dirty: Boolean get() = draft.toMap() != store.custom().values

    /** Validates and stores the draft. Returns true on success. */
    fun save(): Boolean = try {
        val config = RouterConfig(draft.toMap())
        if (store.saveCustom(config)) {
            saved = true
            error = null
            true
        } else {
            error = "Settings could not be stored"
            false
        }
    } catch (e: IllegalArgumentException) {
        error = e.message
        false
    }

    fun restoreDefaults() {
        draft.clear()
        draft.putAll(RouterConfig.defaults().values)
        error = null
        saved = false
    }

    fun import(text: String): Boolean = try {
        val config = RouterConfig.import(text, draft["i2pcontrol.password"].orEmpty())
        draft.clear()
        draft.putAll(config.values)
        error = null
        true
    } catch (e: IllegalArgumentException) {
        error = e.message
        false
    }

    fun export(): String = try {
        RouterConfig(draft.toMap()).export()
    } catch (e: IllegalArgumentException) {
        store.custom().export()
    }
}
