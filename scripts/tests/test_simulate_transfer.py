"""Regression tests for the simulate-transfer skill's preconditions and reporting (SK-5, TQ-8)."""

from contextlib import redirect_stderr, redirect_stdout
import importlib.util
from io import StringIO
import os
from pathlib import Path
import socket
import subprocess
import sys
import unittest
from unittest.mock import patch
import uuid

SCRIPT = (
    Path(__file__).resolve().parents[2]
    / ".claude"
    / "skills"
    / "simulate-transfer"
    / "scripts"
    / "simulate_transfer.py"
)


def _load_script():
    spec = importlib.util.spec_from_file_location("simulate_transfer", SCRIPT)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def _closed_port():
    """A local port with nothing listening on it."""
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def _run(env_overrides):
    env = {k: v for k, v in os.environ.items() if k != "ADMIN_TOKEN"}
    env.update(env_overrides)
    return subprocess.run(
        [sys.executable, "-I", str(SCRIPT), "--base-url", f"http://127.0.0.1:{_closed_port()}"],
        capture_output=True,
        text=True,
        env=env,
        timeout=60,
    )


class SimulateTransferTest(unittest.TestCase):
    def test_unreachable_server_is_a_precondition_failure_without_a_traceback(self):
        result = _run({"ADMIN_TOKEN": "test-only-token"})

        self.assertEqual(result.returncode, 2, result.stdout + result.stderr)
        self.assertIn("not reachable", result.stdout)
        self.assertNotIn("Traceback", result.stderr)
        self.assertNotIn("test-only-token", result.stdout + result.stderr)

    def test_missing_admin_token_stops_before_any_request(self):
        result = _run({})

        self.assertEqual(result.returncode, 2, result.stdout + result.stderr)
        self.assertIn("ADMIN_TOKEN is not set", result.stdout)
        self.assertNotIn("not reachable", result.stdout)

    def test_rejected_reconciliation_reports_the_problem_code(self):
        sim = _load_script()

        detail = sim._reconciliation_detail(
            401, {"status": 401, "code": "ADMIN_TOKEN_INVALID", "title": "Admin token is missing or invalid"}
        )

        self.assertEqual(detail, "HTTP 401 code=ADMIN_TOKEN_INVALID")

    def test_server_lost_during_the_concurrent_step_exits_2_without_a_thread_traceback(self):
        sim = _load_script()

        class ServerDiesInStepFour(sim.Client):
            """Answers steps 1 to 3, then the server is gone for the two concurrent transfers."""

            transfers = 0

            def call(self, method, path, body=None, headers=None):
                if path == "/actuator/health":
                    return 200, {"status": "UP"}, {}
                if method == "POST" and path.endswith("/transfers"):
                    ServerDiesInStepFour.transfers += 1
                    if ServerDiesInStepFour.transfers > 2:
                        raise sim.Unreachable("connection refused")
                    return 201, {"id": "t"}, {"idempotent-replayed": "true"}
                if method == "POST":
                    return 201, {"id": str(uuid.uuid4())}, {}
                return 200, {"balanceMinor": 0}, {}

        out, err = StringIO(), StringIO()
        with patch.object(sim, "Client", ServerDiesInStepFour), patch.dict(
            os.environ, {"ADMIN_TOKEN": "test-only-token"}
        ), patch.object(sys, "argv", ["simulate_transfer.py"]), redirect_stdout(out), redirect_stderr(err):
            code = sim.run()

        self.assertEqual(code, 2, out.getvalue())
        self.assertIn("stopped responding", out.getvalue())
        self.assertNotIn("Traceback", err.getvalue())
        self.assertNotIn("simulate-transfer: FAIL", out.getvalue())

    def test_successful_reconciliation_reports_its_status(self):
        sim = _load_script()

        self.assertEqual(sim._reconciliation_detail(200, {"status": "BALANCED"}), "HTTP 200 BALANCED")


if __name__ == "__main__":
    unittest.main()
