package network.columba.app.rns.backend.py

import com.chaquo.python.PyObject
import network.columba.app.rns.api.annotation.ReflectivelyKept

/**
 * Single-method event sink that `event_bridge.py` invokes for each flattened
 * RNS/LXMF event.
 *
 * `event_bridge.py`'s `register_callbacks(...)` takes five of these (announce /
 * packet / link / lxmf-delivery / lxmf-failure). Python calls `onEvent(payload)`
 * where `payload` is a Python `dict`. Private binary callback fields are
 * Python bytes converted directly by Chaquopy; text-required identifiers,
 * JSON and log-oriented fields remain strings.
 *
 * Implemented by `PythonEventBridge` (Kotlin side), which translates the dict
 * into the `:rns-api` model types and publishes onto the same
 * `MutableSharedFlow`s the kotlin backend exposes.
 */
@ReflectivelyKept // event_bridge.py calls onEvent(payload) by name via Chaquopy
fun interface PyEventCallback {
    /**
     * @param payload a Python `dict` (str -> primitive) built by
     *   `event_bridge.py`. Read entries with the `dict*` helpers in
     *   `PythonExt.kt`.
     */
    fun onEvent(payload: PyObject)
}
