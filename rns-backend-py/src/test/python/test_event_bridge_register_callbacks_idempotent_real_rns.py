"""Real-RNS pin for register_callbacks idempotency (F1 regression).

Against the real pinned RNS (run via ``run_python_tests.py``), re-wiring a
running stack must leave exactly one handler per known aspect in
``RNS.Transport.announce_handlers`` and reuse the existing tracked instances
rather than replacing live handlers (which would open an empty-bucket window
where RNS dispatch drops announces). That invariant violation produced 2x
announce receipts per launch on the python flavor
(docs/battery-plans/18-diagnostics-results.md finding F1). The stub sibling
(``test_event_bridge_register_callbacks_idempotent.py``) mirrors the pinned
fork's instance-identity dedupe; this file proves the mirror is faithful
against the real wheels. Skips cleanly when the pinned RNS is not
importable (e.g. a system interpreter).
"""
import sys
import unittest
from pathlib import Path

MAIN_PY = Path(__file__).resolve().parents[2] / "main" / "python"
if str(MAIN_PY) not in sys.path:
    sys.path.insert(0, str(MAIN_PY))

try:
    import RNS

    _HAVE_RNS = True
except Exception:  # noqa: BLE001 — system interpreters without the pinned wheels
    _HAVE_RNS = False


class _FakeRouter:
    """Stands in for LXMRouter: register_callbacks only calls
    register_delivery_callback (single-slot assignment upstream) and the
    incoming-size mirror, which no-ops until the host pushes a cap."""

    def __init__(self):
        self.delivery_callback = None

    def register_delivery_callback(self, callback):
        self.delivery_callback = callback


def _noop(*args, **kwargs):
    """Callbacks are only stored into module globals here, never invoked."""


@unittest.skipUnless(
    _HAVE_RNS,
    "pinned RNS not importable — run via rns-backend-py/run_python_tests.py",
)
class RegisterCallbacksIdempotentRealRnsTests(unittest.TestCase):
    def test_double_register_leaves_one_handler_per_aspect(self):
        import event_bridge

        transport = RNS.Transport
        router = _FakeRouter()

        event_bridge.register_callbacks(
            transport, router, _noop, _noop, _noop, _noop, _noop
        )
        first_batch = list(event_bridge._announce_handlers)
        self.assertEqual(len(event_bridge._KNOWN_ASPECTS), len(first_batch))

        # The second initialize() against the running stack re-wires.
        event_bridge.register_callbacks(
            transport, router, _noop, _noop, _noop, _noop, _noop
        )

        try:
            table = getattr(transport, "announce_handlers", {})
            for aspect in event_bridge._KNOWN_ASPECTS:
                key = RNS.Destination.name_hash(aspect)
                handlers = table.get(key, [])
                self.assertEqual(
                    1,
                    len(handlers),
                    f"aspect {aspect!r}: {len(handlers)} handlers registered "
                    "after two register_callbacks calls — re-wire accumulates "
                    "handlers and every announce is dispatched once per "
                    "registration (F1)",
                )
                self.assertIn(handlers[0], event_bridge._announce_handlers)
            # Re-wiring reuses the tracked instances; no replacement handler
            # was stacked alongside them.
            live = {id(h) for handlers in table.values() for h in handlers}
            for handler in first_batch:
                self.assertIn(id(handler), live)
            self.assertEqual(
                [id(h) for h in first_batch],
                [id(h) for h in event_bridge._announce_handlers],
            )
        finally:
            event_bridge.deregister_callbacks()


if __name__ == "__main__":
    unittest.main()
