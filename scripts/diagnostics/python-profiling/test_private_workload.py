import copy
import json
import os
import socket
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import private_workload as pw


try:
    import RNS  # noqa: F401
    import LXMF  # noqa: F401

    RNS_AVAILABLE = True
except ImportError:
    RNS_AVAILABLE = False


class FixtureAndScheduleTests(unittest.TestCase):
    def test_lab_config_requires_loopback_and_empty_directory(self):
        with tempfile.TemporaryDirectory() as root:
            path = Path(root)
            with self.assertRaises(ValueError):
                pw.write_rns_config(path, "0.0.0.0", 47555)
            (path / "config").write_text("preserve")
            with self.assertRaises(FileExistsError):
                pw.write_rns_config(path, "127.0.0.1", 47555)
            self.assertEqual("preserve", (path / "config").read_text())

    def test_synthetic_fixture_specs_are_deterministic_and_cover_aspects(self):
        specs = pw.peer_specs(20261221, 48)
        again = pw.peer_specs(20261221, 48)
        self.assertEqual(len(specs), 48)
        self.assertEqual(specs, again)
        self.assertEqual(
            pw.fixture_spec_digest(specs), pw.fixture_spec_digest(again)
        )
        self.assertNotEqual(
            pw.fixture_spec_digest(specs), pw.fixture_spec_digest(pw.peer_specs(20261222, 48))
        )
        counts = {
            aspect: sum(1 for spec in specs if spec["aspect"] == aspect)
            for aspect in pw.REQUIRED_ASPECTS
        }
        self.assertTrue(all(count > 0 for count in counts.values()), counts)
        descriptors = pw.public_peer_descriptors(specs)
        self.assertEqual(len(descriptors), len(specs))
        for peer in descriptors:
            self.assertNotIn("material_hex", peer)

    def test_steady_schedule_144_events_over_120s(self):
        peers = pw.peer_specs(20261221, 48)
        schedule = pw.build_schedule("steady", 120.0, peers=peers)
        self.assertEqual(len(schedule), 144)
        offsets = [event["offset_s"] for event in schedule]
        self.assertEqual(offsets, sorted(offsets))
        self.assertTrue(all(0.0 < offset < 120.0 for offset in offsets))
        self.assertLess(abs((offsets[1] - offsets[0]) - (120.0 / 144)), 1e-6)
        counts = pw.schedule_aspect_counts(schedule)
        self.assertTrue(all(count > 0 for count in counts.values()), counts)
        self.assertEqual(pw.schedule_digest(schedule), pw.schedule_digest(copy.deepcopy(schedule)))

    def test_bursty_schedule_12_events_every_10s_at_same_mean(self):
        peers = pw.peer_specs(20261221, 48)
        schedule = pw.build_schedule("bursty", 120.0, peers=peers)
        self.assertEqual(len(schedule), 144)
        self.assertTrue(all(0.0 < event["offset_s"] < 120.0 for event in schedule))
        # 12 bursts of 12 events; consecutive bursts are 10 s apart.
        for burst_index in range(12):
            burst = schedule[burst_index * 12 : (burst_index + 1) * 12]
            self.assertEqual(len(burst), 12)
            starts = [event["offset_s"] for event in burst]
            self.assertAlmostEqual(starts[0], 0.5 + burst_index * 10.0, places=6)
            self.assertLess(starts[-1] - starts[0], 1.0)
        counts = pw.schedule_aspect_counts(schedule)
        self.assertTrue(all(count > 0 for count in counts.values()), counts)

    def test_bursty_schedule_honors_requested_burst_interval(self):
        peers = pw.peer_specs(20261221, 48)
        schedule = pw.build_schedule(
            "bursty", 120.0, burst_interval_s=5.0, peers=peers
        )
        self.assertEqual(len(schedule), 144)
        for burst_index in range(12):
            burst = schedule[burst_index * 12 : (burst_index + 1) * 12]
            self.assertEqual(len(burst), 12)
            self.assertAlmostEqual(
                burst[0]["offset_s"], 0.5 + burst_index * 5.0, places=6
            )

    def test_bursty_interval_must_fit_inside_window(self):
        with self.assertRaisesRegex(ValueError, "final burst"):
            pw.build_schedule("bursty", 120.0, burst_interval_s=20.0)

    def test_quiet_schedule_has_no_in_window_events(self):
        self.assertEqual(pw.build_schedule("quiet", 120.0), [])
        self.assertEqual(pw.schedule_aspect_counts([]), {
            "lxmf.delivery": 0,
            "lxmf.propagation": 0,
            "lxst.telephony": 0,
        })

    def test_invalid_schedule_inputs(self):
        with self.assertRaises(ValueError):
            pw.build_schedule("unknown", 120.0)
        with self.assertRaises(ValueError):
            pw.build_schedule("steady", 0.0)
        with self.assertRaises(ValueError):
            pw.build_schedule("steady", 120.0, rate_per_s=0.0)
        with self.assertRaises(ValueError):
            pw.build_schedule("bursty", 120.0, burst_interval_s=0.0)


class VerificationTests(unittest.TestCase):
    def _minimal_fixture(self):
        specs = pw.peer_specs(20261221, 4)
        peers = [
            {
                "index": spec["index"],
                "aspect": spec["aspect"],
                "display_name": spec["display_name"],
                "identity_hash": f"{spec['index']:02x}" * 8,
                "destination_hash": f"{spec['index']:02x}" * 8,
            }
            for spec in specs
        ]
        schedule = pw.build_schedule("steady", 2.0, 4.0, peers=peers)
        events_sent = [
            {
                **event,
                "actual_offset_s": event["offset_s"],
                "sent": True,
            }
            for event in schedule
        ]
        controls = [
            {"role": "pre", "offset_s": -0.5, "sent": True},
            {"role": "post", "offset_s": 2.0, "sent": True},
        ]
        return peers, schedule, events_sent, controls

    def test_verification_rejects_missing_client_and_no_transmit_traffic(self):
        peers, schedule, events_sent, controls = self._minimal_fixture()
        verification = pw.build_verification(
            arm="steady",
            duration_s=2.0,
            rate_per_s=4.0,
            burst_size=pw.BURST_SIZE,
            burst_interval_s=pw.BURST_INTERVAL_S,
            seed=20261221,
            peer_count=len(peers),
            peers=peers,
            specs=pw.peer_specs(20261221, 4),
            schedule=schedule,
            expected_fixture_digest=pw.fixture_digest(peers),
            expected_schedule_digest=pw.schedule_digest(schedule),
            server_online=True,
            required_clients=1,
            clients_before=0,
            clients_after=0,
            events_sent=events_sent,
            controls=controls,
            tx_bytes_before=0,
            tx_bytes_after=0,
            announce_txc_before=0,
            announce_txc_after=0,
        )
        self.assertFalse(verification["verified"])
        self.assertFalse(verification["clients_connected"])
        self.assertIn("required_private_client_not_connected", verification["issues"])
        self.assertIn("insufficient_clients_before_window", verification["issues"])
        self.assertIn("insufficient_clients_after_window", verification["issues"])
        self.assertIn("no_interface_transmit_bytes_observed", verification["issues"])

    def test_verification_accepts_connected_client_and_transmit_bytes(self):
        peers, schedule, events_sent, controls = self._minimal_fixture()
        verification = pw.build_verification(
            arm="steady",
            duration_s=2.0,
            rate_per_s=4.0,
            burst_size=pw.BURST_SIZE,
            burst_interval_s=pw.BURST_INTERVAL_S,
            seed=20261221,
            peer_count=len(peers),
            peers=peers,
            specs=pw.peer_specs(20261221, 4),
            schedule=schedule,
            expected_fixture_digest=pw.fixture_digest(peers),
            expected_schedule_digest=pw.schedule_digest(schedule),
            server_online=True,
            required_clients=1,
            clients_before=1,
            clients_after=1,
            events_sent=events_sent,
            controls=controls,
            tx_bytes_before=0,
            tx_bytes_after=512,
            announce_txc_before=0,
            announce_txc_after=20,
        )
        self.assertTrue(verification["verified"], verification["issues"])
        self.assertTrue(verification["clients_connected"])
        self.assertTrue(verification["events_all_sent"])
        self.assertTrue(verification["control_events_outside_window"])
        self.assertEqual(verification["sent_packet_count"], verification["expected_packet_count"])


@unittest.skipUnless(RNS_AVAILABLE, "pinned RNS/LXMF venv required")
class GeneratorIntegrationTests(unittest.TestCase):
    def test_app_data_formats_for_all_required_aspects(self):
        import LXMF
        import RNS

        peers = [
            {
                "index": index,
                "aspect": aspect,
                "display_name": f"fixture-{index}",
            }
            for index, aspect in enumerate(pw.REQUIRED_ASPECTS)
        ]
        lxmf_mod = LXMF.LXMF
        delivery = pw.app_data_for_peer(peers[0], 1760000000, RNS, LXMF)
        self.assertEqual(lxmf_mod.display_name_from_app_data(delivery), "fixture-0")
        propagation = pw.app_data_for_peer(peers[1], 1760000000, RNS, LXMF)
        self.assertTrue(lxmf_mod.pn_announce_data_is_valid(propagation))
        self.assertEqual(lxmf_mod.pn_name_from_app_data(propagation), "fixture-1")
        telephony = pw.app_data_for_peer(peers[2], 1760000000, RNS, LXMF)
        self.assertEqual(telephony.decode("utf-8"), "fixture-2")

    def test_loopback_receiver_receives_every_fixture_announce(self):
        port = _free_loopback_port()
        with tempfile.TemporaryDirectory(prefix="columba-workload-test-") as tmp:
            tmp_path = Path(tmp)
            receiver_script = tmp_path / "receiver.py"
            receiver_script.write_text(_RECEIVER_SCRIPT, encoding="utf-8")
            receiver_out = tmp_path / "receiver.json"
            receiver_config = tmp_path / "receiver-config"
            generator_out = tmp_path / "generator.json"
            generator_config = tmp_path / "generator-config"
            expected_total = 10  # 8 steady events at 4/s for 2s + 2 controls

            generator = subprocess.Popen(
                [
                    sys.executable,
                    str(Path(pw.__file__).resolve()),
                    "--seed",
                    "20261221",
                    "--arm",
                    "steady",
                    "--duration",
                    "2",
                    "--rate",
                    "4",
                    "--peers",
                    "10",
                    "--listen-ip",
                    "127.0.0.1",
                    "--listen-port",
                    str(port),
                    "--config-dir",
                    str(generator_config),
                    "--client-wait-s",
                    "15",
                    "--require-clients",
                    "1",
                    "--pre-control-lead",
                    "1.2",
                    "--out",
                    str(generator_out),
                ],
                cwd=str(Path(pw.__file__).resolve().parents[3]),
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
            )
            # Receiver starts after the private TCP server has had time to bind.
            time.sleep(1.0)
            receiver = subprocess.Popen(
                [
                    sys.executable,
                    str(receiver_script),
                    str(port),
                    str(expected_total),
                    str(receiver_out),
                    str(receiver_config),
                    "1.0",
                ],
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
            )
            try:
                receiver_stdout, receiver_stderr = receiver.communicate(timeout=30)
                generator_stdout, generator_stderr = generator.communicate(timeout=30)
            finally:
                if receiver.poll() is None:
                    receiver.kill()
                if generator.poll() is None:
                    generator.kill()

            self.assertEqual(
                generator.returncode,
                0,
                f"generator failed:\n{generator_stdout}\n{generator_stderr}",
            )
            self.assertEqual(
                receiver.returncode,
                0,
                f"receiver failed:\n{receiver_stdout}\n{receiver_stderr}",
            )
            manifest = json.loads(generator_out.read_text(encoding="utf-8"))
            receiver_data = json.loads(receiver_out.read_text(encoding="utf-8"))
            verification = manifest["verification"]
            self.assertTrue(verification["verified"], verification["issues"])
            self.assertTrue(verification["fixture_verified"])
            self.assertTrue(verification["schedule_verified"])
            self.assertTrue(verification["aspect_mix_verified"])
            self.assertTrue(verification["clients_connected"])
            self.assertEqual(verification["events_expected"], 8)
            self.assertEqual(verification["events_sent"], 8)
            self.assertEqual(verification["control_events_sent"], 2)
            self.assertTrue(verification["control_events_outside_window"])
            self.assertGreater(verification["tx_bytes_delta"], 0)
            self.assertEqual(manifest["meta"]["seed"], 20261221)
            self.assertEqual(receiver_data["expected"], expected_total)
            self.assertEqual(receiver_data["received"], expected_total)
            # Every emitted event and control should arrive; fixture peers not
            # selected by the short schedule are intentionally not sent.
            expected_destinations = {
                event["destination_hash"]
                for event in manifest["events_sent"]
                if event["sent"]
            } | {
                control["destination_hash"]
                for control in manifest["controls"]
                if control["sent"]
            }
            received_destinations = {
                record["destination_hash"] for record in receiver_data["records"]
            }
            self.assertEqual(received_destinations, expected_destinations)
            received_aspect_counts = {
                aspect: sum(
                    1 for record in receiver_data["records"]
                    if record["aspect"] == aspect
                )
                for aspect in pw.REQUIRED_ASPECTS
            }
            self.assertTrue(
                all(count > 0 for count in received_aspect_counts.values()),
                received_aspect_counts,
            )
            propagation_records = [
                record for record in receiver_data["records"]
                if record["aspect"] == "lxmf.propagation"
            ]
            self.assertTrue(propagation_records)
            self.assertTrue(
                all(record["pn_data_valid"] for record in propagation_records),
                propagation_records,
            )
            fixture_names = {
                peer["destination_hash"]: peer["display_name"]
                for peer in manifest["fixture"]["peers"]
            }
            for record in receiver_data["records"]:
                self.assertEqual(
                    record["display_name"],
                    fixture_names[record["destination_hash"]],
                )


def _free_loopback_port():
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


_RECEIVER_SCRIPT = r'''
import json
import sys
import threading
import time
from pathlib import Path

import RNS
from LXMF import LXMF as lxmf_mod

port = int(sys.argv[1])
expected = int(sys.argv[2])
out_path = Path(sys.argv[3])
config_dir = Path(sys.argv[4])
linger_s = float(sys.argv[5])
aspects = ("lxmf.delivery", "lxmf.propagation", "lxst.telephony")

config_dir.mkdir(parents=True, exist_ok=True)
(config_dir / "config").write_text(
    "[reticulum]\n"
    "enable_transport = No\n"
    "share_instance = No\n"
    "ingress_control = No\n"
    "\n[logging]\n"
    "loglevel = 2\n"
    "\n[interfaces]\n"
    "[[workload-client]]\n"
    "type = TCPClientInterface\n"
    "enabled = Yes\n"
    "target_host = 127.0.0.1\n"
    "target_port = " + str(port) + "\n",
    encoding="utf-8",
)
RNS.Reticulum(configdir=str(config_dir), loglevel=2)

records = []
lock = threading.Lock()


class Handler:
    def __init__(self, aspect):
        self.aspect_filter = aspect
        self.receive_path_responses = False

    def received_announce(
        self, destination_hash, announced_identity, app_data,
        announce_packet_hash=None, is_path_response=False,
    ):
        if is_path_response:
            return
        data = app_data if app_data is not None else b""
        if self.aspect_filter == "lxmf.propagation":
            display_name = lxmf_mod.pn_name_from_app_data(data)
            pn_valid = lxmf_mod.pn_announce_data_is_valid(data)
        elif self.aspect_filter == "lxst.telephony":
            display_name = data.decode("utf-8")
            pn_valid = None
        else:
            display_name = lxmf_mod.display_name_from_app_data(data)
            pn_valid = None
        identity_hash = announced_identity.hash.hex() if announced_identity else None
        record = {
            "aspect": self.aspect_filter,
            "destination_hash": destination_hash.hex(),
            "identity_hash": identity_hash,
            "display_name": display_name,
            "pn_data_valid": pn_valid,
            "app_data_sha256": __import__("hashlib").sha256(data).hexdigest(),
            "packet_hash": announce_packet_hash.hex() if announce_packet_hash else None,
            "received_monotonic_s": time.monotonic(),
        }
        with lock:
            records.append(record)


for aspect in aspects:
    RNS.Transport.register_announce_handler(Handler(aspect))

deadline = time.monotonic() + 20.0
while time.monotonic() < deadline:
    with lock:
        if len(records) >= expected:
            break
    time.sleep(0.05)

time.sleep(linger_s)
with lock:
    snapshot = list(records)
result = {"expected": expected, "received": len(snapshot), "records": snapshot}
out_path.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
RNS.Reticulum.exit_handler()
sys.exit(0 if len(snapshot) >= expected else 1)
'''


if __name__ == "__main__":
    unittest.main()
