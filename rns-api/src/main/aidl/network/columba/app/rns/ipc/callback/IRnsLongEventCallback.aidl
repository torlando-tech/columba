// Observer callback for live epoch-millisecond timestamps emitted by a
// service backend flow (e.g. successful network-change announcements).
package network.columba.app.rns.ipc.callback;

oneway interface IRnsLongEventCallback {
    void onTimestamp(long timestampMs);
}
