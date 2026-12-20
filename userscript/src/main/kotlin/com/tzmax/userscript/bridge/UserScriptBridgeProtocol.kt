package com.tzmax.userscript.bridge

/**
 * Wire protocol constants shared between the injected JS runtime and [UserScriptBridgeDispatcher].
 */
object UserScriptBridgeProtocol {
    const val DEFAULT_BINDING_NAME = "__usBridge"
    const val DEFAULT_DISPATCH_FUNCTION = "__usDispatch"
    const val DEFAULT_RUNTIME_PROPERTY = "__usRuntime"

    // Page -> Host message types
    const val TYPE_REPORT = "report"
    const val TYPE_STORAGE_SET = "storage.set"
    const val TYPE_STORAGE_DELETE = "storage.delete"
    const val TYPE_XHR_REQUEST = "xhr.request"
    const val TYPE_XHR_ABORT = "xhr.abort"
    const val TYPE_CLIPBOARD_SET = "clipboard.set"
    const val TYPE_TAB_OPEN = "tab.open"
    const val TYPE_NOTIFY = "notify"
    const val TYPE_LOG = "log"
    const val TYPE_MENU_REGISTER = "menu.register"
    const val TYPE_MENU_UNREGISTER = "menu.unregister"

    // Host -> Page message types
    const val EVENT_XHR_RESPONSE = "xhr.response"
    const val EVENT_STORAGE_REMOTE = "storage.remote"
    const val EVENT_MENU_INVOKE = "menu.invoke"
}
