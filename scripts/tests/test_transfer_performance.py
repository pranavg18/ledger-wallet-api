"""Regression tests for benchmark sample validity (NFR-PERF-1)."""

from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import sys
import unittest
from unittest.mock import Mock, patch
from uuid import UUID

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import transfer_performance as benchmark  # noqa: E402


class TransferPerformanceTest(unittest.TestCase):
    def test_each_request_uses_a_fresh_uuid4_key(self):
        connection = Mock()
        connection.getresponse.return_value.status = 201
        connection.getresponse.return_value.getheader.return_value = ""

        for _ in range(2):
            benchmark.post(connection, "/api/v1/transfers", {}, idempotent=True)

        keys = [
            call.kwargs["headers"]["Idempotency-Key"]
            for call in connection.request.call_args_list
        ]
        self.assertEqual(len(set(keys)), 2)
        self.assertTrue(all(UUID(key).version == 4 for key in keys))

    def test_replayed_response_is_not_a_valid_sample(self):
        connection = Mock()
        connection.getresponse.return_value.status = 201
        connection.getresponse.return_value.getheader.return_value = "true"

        with self.assertRaisesRegex(benchmark.BenchmarkError, "replayed"):
            benchmark.post(connection, "/api/v1/transfers", {}, idempotent=True)

    def test_failed_run_reports_no_percentile(self):
        output = StringIO()
        with (
            patch.object(sys, "argv", ["transfer_performance.py"]),
            patch.object(
                benchmark, "run_benchmark", side_effect=benchmark.BenchmarkError("HTTP 503")
            ),
            redirect_stdout(output),
        ):
            self.assertEqual(benchmark.main(), 2)

        self.assertIn("Invalid benchmark run: HTTP 503", output.getvalue())
        self.assertNotIn("Transfer p95:", output.getvalue())

    def test_p95_must_be_strictly_below_the_limit(self):
        samples = [1] * 18 + [benchmark.LIMIT_NS, benchmark.LIMIT_NS + 1]
        output = StringIO()
        with (
            patch.object(sys, "argv", ["transfer_performance.py"]),
            patch.object(benchmark, "run_benchmark", return_value=samples),
            redirect_stdout(output),
        ):
            self.assertEqual(benchmark.main(), 1)

        self.assertIn("Transfer p95: 200.000000 ms", output.getvalue())
        self.assertIn("NFR-PERF-1: FAIL", output.getvalue())
